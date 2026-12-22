using System.Net;
using System.Net.Http.Json;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace APlayer.Service.Tests;

public sealed partial class ServerTests
{
    // Wait for Kestrel to actually request the body. The client's next action can then
    // reproduce disruption during a transfer without machine-dependent sleep intervals.
    private async Task<SslStream> Paused(string method, string path, int length)
    {
        var endpoint = _server.Address;
        var socket = new Socket(SocketType.Stream, ProtocolType.Tcp);
        await socket.ConnectAsync(endpoint.Host, endpoint.Port);
        var pin = _server.Fingerprint;
        var tls = new SslStream(new NetworkStream(socket, ownsSocket: true), false,
            (_, cert, _, _) => cert?.GetCertHashString(HashAlgorithmName.SHA256) == pin);
        try
        {
            await tls.AuthenticateAsClientAsync("localhost");
            var header = _http.DefaultRequestHeaders.Authorization;
            var request = $"{method} {path} HTTP/1.1\r\nHost: {endpoint.Authority}\r\n" +
                          $"Authorization: {header}\r\nContent-Length: {length}\r\n" +
                          "Content-Type: application/json\r\nExpect: 100-continue\r\nConnection: close\r\n\r\n";
            await tls.WriteAsync(Encoding.ASCII.GetBytes(request));
            Assert.StartsWith("HTTP/1.1 100", await Headers(tls));
            return tls;
        }
        catch { tls.Dispose(); throw; }
    }

    private static async Task<string> Headers(Stream connection)
    {
        using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(8));
        byte[] data = new byte[4096];
        for (var i = 1; i <= data.Length; i++)
        {
            if (await connection.ReadAsync(data.AsMemory(i - 1, 1), limit.Token) == 0) break;
            if (i >= 4 && data.AsSpan(i - 4, 4).SequenceEqual("\r\n\r\n"u8))
                return Encoding.ASCII.GetString(data, 0, i);
        }
        throw new IOException("Missing response headers.");
    }

    [Fact]
    public async Task PartialBodyLeavesSlotAvailableForRetry()
    {
        await Restart();
        var (id, _) = await Pair();
        var bytes = Tone("wav");
        var endpoint = await PrepareBatch(id, ("2026/新.wav", bytes));
        await using (var connection = await Paused("PUT", endpoint + "/0", bytes.Length))
            await connection.WriteAsync(bytes.AsMemory(0, bytes.Length / 2));
        for (int i = 0; i < 200 && _server.Import?.IsReceiving == true; i++)
            await Task.Delay(10);
        Assert.False(_server.Import?.IsReceiving);
        Assert.Empty(Directory.EnumerateFiles(Root, "*.part", SearchOption.AllDirectories));
        Assert.Equal(0, _server.Import?.Completed);
        Assert.False(File.Exists(Path.Combine(Root, "2026", "新.wav")));
        (await _http.PutAsync(endpoint + "/0", new ByteArrayContent(bytes))).EnsureSuccessStatusCode();
        Assert.Null(_server.Import);
    }

    [Fact]
    public async Task PendingProposalCannotConsumeNewConsent()
    {
        await Restart();
        var (id, _) = await Pair();
        _server.ArmImport(id);
        var data = JsonSerializer.SerializeToUtf8Bytes(Proposal("new.wav", Tone("wav")));
        await using var tls = await Paused("POST", "/v1/merge", data.Length);
        _server.StopImport();
        _server.ArmImport(id);
        await tls.WriteAsync(data);
        Assert.StartsWith("HTTP/1.1 403", await Headers(tls));
        Assert.Equal(0, _server.Import?.Total);
        (await _http.PostAsJsonAsync("/v1/merge", Proposal("new.wav", Tone("wav")))).EnsureSuccessStatusCode();
    }

    [Fact]
    public async Task PendingPairingIsNotCommittedDuringShutdown()
    {
        var code = _server.BeginPairing().Code;
        var data = JsonSerializer.SerializeToUtf8Bytes(new { code, name = "Late device" });
        await using var tls = await Paused("POST", "/v1/pair", data.Length);
        var stopping = _server.DisposeAsync().AsTask();
        try { await tls.WriteAsync(data); }
        catch (IOException) { } // Aborting the request is also a safe outcome.
        await stopping;
        await Restart(false);
        Assert.Empty(_server.Devices);
    }
}
