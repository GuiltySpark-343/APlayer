using System.Diagnostics;
using System.Net;
using System.Net.Http;
using System.Net.Http.Json;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text.Json;

namespace APlayer.Sync.Tests;

public sealed class ScriptedHostTests
{
    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task ScriptedHostListensOnlyLocallyAndReleasesItsPort(bool allowPairing)
    {
        var sandbox = Directory.CreateTempSubdirectory("aplayer-process-");
        var library = sandbox.CreateSubdirectory("临时曲库 (1)");
        var fixture = Path.Combine(AppContext.BaseDirectory, "Fixtures", "tone.flac");
        File.Copy(fixture, Path.Combine(library.FullName, "测试.flac"));
        var start = new ProcessStartInfo(Path.Combine(AppContext.BaseDirectory, "APlayer.Sync.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            WindowStyle = ProcessWindowStyle.Hidden,
            WorkingDirectory = sandbox.FullName,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            ArgumentList = { "--headless", "--library", library.FullName, "--state",
                Path.Combine(sandbox.FullName, "state"), "--port", "0" }
        };
        if (allowPairing) start.ArgumentList.Add("--pair-stdout");
        using var process = new Process { StartInfo = start };
        using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(30));
        var started = false;
        try
        {
            started = process.Start();
            Assert.True(started);
            string? line = await process.StandardOutput.ReadLineAsync(limit.Token);
            Assert.False(string.IsNullOrEmpty(line));
            var info = JsonSerializer.Deserialize<JsonElement>(line);
            var uri = new Uri(info.GetProperty("address").GetString()!);
            Assert.Equal("https", uri.Scheme);
            Assert.Equal("127.0.0.1", uri.Host);
            Assert.True(info.GetProperty("complete").GetBoolean());
            Assert.Equal(1, info.GetProperty("audioCount").GetInt32());
            var fingerprint = info.GetProperty("sha256").GetString();
            using (var client = new HttpClient(new HttpClientHandler
            {
                UseProxy = false,
                ServerCertificateCustomValidationCallback = (_, cert, _, _) =>
                    cert?.GetCertHashString(HashAlgorithmName.SHA256) == fingerprint
            })
            { BaseAddress = uri, Timeout = TimeSpan.FromSeconds(8) })
            {
                Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/v1/status")).StatusCode);
                if (allowPairing)
                {
                    var code = info.GetProperty("pairing").GetProperty("code").GetString();
                    using var pair = await client.PostAsJsonAsync("/v1/pair", new { code, name = "Temporary test" });
                    pair.EnsureSuccessStatusCode();
                    var reply = await pair.Content.ReadFromJsonAsync<JsonElement>();
                    client.DefaultRequestHeaders.Authorization = new("Bearer", reply.GetProperty("token").GetString());
                    var status = await client.GetFromJsonAsync<JsonElement>("/v1/status");
                    Assert.False(status.GetProperty("receiveEnabled").GetBoolean());
                    Assert.Equal(HttpStatusCode.Forbidden, (await client.PostAsJsonAsync("/v1/merge", new { })).StatusCode);
                }
                else Assert.Equal(JsonValueKind.Null, info.GetProperty("pairing").ValueKind);
            }
            if (allowPairing) await process.StandardInput.WriteLineAsync("stop");
            else process.StandardInput.Close();
            await process.WaitForExitAsync(limit.Token);
            Assert.Equal(0, process.ExitCode);
            Assert.Empty(await process.StandardError.ReadToEndAsync(limit.Token));
            Assert.Empty(await process.StandardOutput.ReadToEndAsync(limit.Token));
            Assert.Single(library.EnumerateFileSystemInfos());
            Assert.Equal(await File.ReadAllBytesAsync(fixture), await File.ReadAllBytesAsync(Path.Combine(library.FullName, "测试.flac")));
            using var probe = new TcpListener(IPAddress.Loopback, uri.Port);
            probe.Start();
        }
        finally
        {
            if (started && !process.HasExited)
            {
                process.Kill();
                await process.WaitForExitAsync();
            }
            sandbox.Delete(true);
        }
    }
}
