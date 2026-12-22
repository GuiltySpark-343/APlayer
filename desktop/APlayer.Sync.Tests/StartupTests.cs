using System.Net;
using System.Text.Json;
using APlayer.Service;

namespace APlayer.Sync.Tests;

public sealed class StartupTests
{
    [Fact]
    public void LaunchIsLocalAndReadOnlyByDefault()
    {
        var ui = Launch.Parse([]);
        Assert.Null(ui.Directory);
        Assert.False(ui.Headless);
        Assert.False(ui.PairViaOutput);
        Assert.Equal(SyncOptions.DefaultState, ui.State);
        var args = Launch.Parse(["--library", @"C:\收藏 (1)", "--read-only"]);
        var options = args.Options();
        Assert.Equal(@"C:\收藏 (1)", options.LibraryPath);
        Assert.Equal(IPAddress.Loopback, options.Address);
        Assert.Equal(47321, options.Port);
        Assert.False(options.AllowInitialImport);
        Assert.True(args.Locked);
    }

    [Fact]
    public void ScriptedServerIsReadOnlyAndDoesNotAnnounce()
    {
        var cli = Launch.Parse(["--headless", "--library", "Test", "--pair-stdout", "--port", "0", "--state", "Data"]);
        Assert.True(cli.PairViaOutput);
        Assert.True(cli.Locked);
        var options = cli.Options();
        Assert.Equal(0, options.Port);
        Assert.Equal("Data", options.StateDirectory);
        Assert.False(options.Announce);
        Assert.False(options.AllowInitialImport);
        Assert.Equal(IPAddress.Loopback, options.Address);
    }

    [Theory]
    [InlineData("--headless")]
    [InlineData("--library")]
    [InlineData("--library|--read-only")]
    [InlineData("--pair-stdout|--library|Test")]
    [InlineData("--library|Test|--library|Test")]
    [InlineData("--port|-1")]
    [InlineData("--port|65536")]
    [InlineData("--port|random")]
    [InlineData("--writable")]
    [InlineData("--bind|0.0.0.0")]
    public void RejectConfusingOrUnsafeArguments(string parameters) =>
        Assert.Throws<ArgumentException>(() => Launch.Parse(parameters.Split('|')));

    [Fact]
    public void PairingQrIncludesTheCertificateAndNoLibraryOrDeviceSecrets()
    {
        var time = DateTimeOffset.UtcNow.AddMinutes(2);
        var uri = new Uri("https://192.168.1.28:47321");
        var json = PairingQr.Payload(uri, "aplayer-0000.local", new string('A', 64), new("00312930", time));
        var data = JsonSerializer.Deserialize<JsonElement>(json);
        Assert.Equal("00312930", data.GetProperty("code").GetString());
        Assert.Equal(47321, data.GetProperty("port").GetInt32());
        Assert.Equal(uri.Host, data.GetProperty("address").GetString());
        Assert.Equal("aplayer-0000.local", data.GetProperty("host").GetString());
        Assert.Equal(64, data.GetProperty("sha256").GetString()!.Length);
        Assert.Equal(time, data.GetProperty("expiresAt").GetDateTimeOffset());
        Assert.False(data.TryGetProperty("token", out _));
        Assert.False(data.TryGetProperty("libraryId", out _));
        Assert.True(PairingQr.Png(json).AsSpan().StartsWith(new byte[] { 137, 80, 78, 71 }));
    }
}
