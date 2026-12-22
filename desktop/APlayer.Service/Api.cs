using System.Net;
using System.Text.Json;
using APlayer.Library;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Http.Features;
using Microsoft.Net.Http.Headers;

namespace APlayer.Service;

public sealed partial class SyncServer
{
    private static readonly object DeviceKey = new();
    private static readonly string[] ReadMethods = [HttpMethods.Get, HttpMethods.Head];
    private static PairedDevice Device(HttpContext context) => (PairedDevice)context.Items[DeviceKey]!;

    private void MapApi(WebApplication app)
    {
        app.Use(async (context, next) =>
        {
            var req = context.Request;
            context.Response.Headers.CacheControl = "private, no-store";
            context.Response.Headers.XContentTypeOptions = "nosniff";
            CancellationTokenSource? session = null;
            try
            {
                if (!_binding.Accepts(context.Connection.RemoteIpAddress))
                    throw new SyncFault(403, "local_network_only");
                if (req.Headers.ContainsKey(HeaderNames.Origin))
                    throw new SyncFault(403, "native_clients_only");
                if (req.Path != "/v1/info" && req.Path != "/v1/pair")
                {
                    var access = _identity.Authenticate(req.Headers.Authorization.ToString());
                    context.Items[DeviceKey] = access.Device;
                    session = CancellationTokenSource.CreateLinkedTokenSource(
                        context.RequestAborted, access.Revocation, _lifetime.Token);
                    context.RequestAborted = session.Token;
                }
                await next(context);
            }
            catch (Exception e)
            {
                if (context.Response.HasStarted || context.RequestAborted.IsCancellationRequested)
                {
                    context.Abort();
                    return;
                }
                var fault = e switch
                {
                    SyncFault known => known,
                    BadHttpRequestException bad => new SyncFault(bad.StatusCode, "bad_request"),
                    JsonException => new SyncFault(400, "invalid_json"),
                    InvalidDataException => new SyncFault(422, "content_mismatch"),
                    ArgumentException or PathTooLongException or NotSupportedException => new SyncFault(400, "invalid_file"),
                    UnauthorizedAccessException => new SyncFault(403, "access_denied"),
                    FileNotFoundException or DirectoryNotFoundException => new SyncFault(409, "check_library_again"),
                    IOException => new SyncFault(409, "file_unavailable_or_changed"),
                    OperationCanceledException => new SyncFault(409, "cancelled"),
                    _ => new SyncFault(500, "service_error")
                };
                context.Response.StatusCode = fault.Status;
                await context.Response.WriteAsJsonAsync(new { error = fault.Code });
            }
            finally { session?.Dispose(); }
        });

        app.MapGet("/v1/info", () => Results.Ok(new { service = "APlayer", apiVersion = 1 }));
        app.MapPost("/v1/pair", async (HttpContext context) =>
        {
            LimitBody(context, 2048);
            var response = FinishPairing(await ReadJson<PairRequest>(context));
            Log("新设备已配对");
            return Results.Ok(response);
        });

        app.MapGet("/v1/status", async (HttpContext context) =>
        {
            var manifest = await RefreshAsync(context.RequestAborted);
            var id = Device(context).Id;
            var import = _gate.Status;
            var songs = manifest.Files.Where(f => f.Kind == "audio").ToArray();
            return Results.Ok(new
            {
                LibraryId, manifest.Version, manifest.ScannedAt, manifest.Complete,
                audioCount = songs.Length, distinctCount = songs.Select(x => x.Sha256).Distinct().Count(),
                lyricsCount = manifest.Files.Count - songs.Length,
                musicBytes = songs.Sum(f => f.Size), issueCount = manifest.Issues.Count,
                freeBytes = _gate.FreeBytes, receiveEnabled = import?.DeviceId == id,
                receiving = import?.DeviceId == id && import.IsReceiving,
                merge = _gate.Receipt(id)
            });
        });
        app.MapGet("/v1/manifest", async (HttpContext context) =>
        {
            var snapshot = await RefreshAsync(context.RequestAborted);
            CheckVersion(context, snapshot);
            var tag = Tag(snapshot.Version);
            context.Response.GetTypedHeaders().ETag = tag;
            if (snapshot.Complete && context.Request.GetTypedHeaders().IfNoneMatch?.Any(v => v.Compare(tag, false)) == true)
                return Results.StatusCode(304);
            return Results.Ok(new
            {
                LibraryId, snapshot.Version, snapshot.ScannedAt,
                snapshot.Complete, snapshot.Files, snapshot.Issues
            });
        });
        app.MapMethods("/v1/files/{id}", ReadMethods, Download);
        app.MapPost("/v1/merge", async (HttpContext context) =>
        {
            var deviceId = Device(context).Id;
            var window = _gate.CheckAccess(deviceId);
            var request = await ReadJson<MergeRequest>(context);
            var snapshot = await RefreshAsync(context.RequestAborted);
            var receipt = _gate.Approve(deviceId, window, request, snapshot);
            Log($"已确认首次补齐 · 等待 {receipt.Total} 个文件");
            return Results.Ok(receipt);
        });
        app.MapPut("/v1/merge/{id}/{slot:int}", Receive);
        app.MapDelete("/v1/merge/{id}", (HttpContext context, string id) =>
        {
            _gate.Cancel(Device(context).Id, id);
            Log("已取消本批补齐，已接收的文件保留");
            return Results.NoContent();
        });
    }

    private static EntityTagHeaderValue Tag(string digest) => new('"' + digest + '"');

    private static void LimitBody(HttpContext context, long bytes)
    {
        var feature = context.Features.Get<IHttpMaxRequestBodySizeFeature>();
        if (feature is { IsReadOnly: false }) feature.MaxRequestBodySize = bytes;
    }

    private static async Task<T> ReadJson<T>(HttpContext context) where T : class
    {
        if (!context.Request.HasJsonContentType()) throw new SyncFault(415, "json_required");
        return await context.Request.ReadFromJsonAsync<T>(context.RequestAborted) ??
               throw new SyncFault(400, "invalid_json");
    }

    private static void CheckVersion(HttpContext context, LibraryManifest manifest)
    {
        if (context.Request.Query.TryGetValue("version", out var version) && version != manifest.Version)
            throw new SyncFault(409, "check_library_again");
    }

    private async Task<IResult> Download(HttpContext context, string id)
    {
        var manifest = Manifest;
        CheckVersion(context, manifest);
        var file = manifest.Files.FirstOrDefault(f => f.Id == id);
        if (file == null) return Results.NotFound();
        var stream = await _catalog.OpenReadAsync(file, context.RequestAborted);
        if (HttpMethods.IsGet(context.Request.Method))
        {
            context.Response.OnCompleted(() =>
            {
                if (context.Response.StatusCode is 200 or 206)
                    Log($"已发送 · {Path.GetFileName(file.TargetPath)}");
                return Task.CompletedTask;
            });
        }
        return Results.File(stream, file.ContentType, enableRangeProcessing: true,
            lastModified: file.LastWriteUtc, entityTag: Tag(file.Sha256));
    }

    private async Task<IResult> Receive(HttpContext context, string id, int slot)
    {
        _gate.CheckAccess(Device(context).Id);
        LimitBody(context, 4L * 1024 * 1024 * 1024);
        var receipt = await _gate.ReceiveAsync(Device(context).Id, id, slot,
            context.Request.ContentLength, context.Request.Body, context.RequestAborted);
        Log($"首次补齐 · 已收到 {receipt.Completed.Length} / {receipt.Total} 个文件");
        if (receipt.Total == receipt.Completed.Length)
        {
            Log("本批接收已结束，恢复只读");
            await RefreshAfterImport();
        }
        return Results.Ok(receipt);
    }
}
