using System.Text.Json;
using System.Windows;
using APlayer.Service;

namespace APlayer.Sync;

internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        bool cli = args.Contains("--headless");
        if (args is ["--help"])
        {
            if (Console.IsOutputRedirected) Console.WriteLine(Launch.Usage);
            else MessageBox.Show(Launch.Usage, "APlayer");
            return 0;
        }
        try
        {
            var launch = Launch.Parse(args);
            if (launch.Headless) return RunScripted(launch).GetAwaiter().GetResult();
            var app = new Application();
            return app.Run(new MainWindow(launch));
        }
        catch (Exception e)
        {
            if (cli)
            {
                Console.Error.WriteLine(JsonSerializer.Serialize(new { error = e.GetType().Name, message = e.Message }));
                return 1;
            }
            MessageBox.Show(e.Message + (e is ArgumentException ? "\n\n" + Launch.Usage : ""),
                "无法启动 APlayer 曲库同步", MessageBoxButton.OK, MessageBoxImage.Error);
            return 1;
        }
    }

    private static async Task<int> RunScripted(Launch launch)
    {
        if (!Console.IsInputRedirected || !Console.IsOutputRedirected)
            throw new ArgumentException("无界面模式需要重定向标准输入和输出。");

        await using var server = await SyncServer.StartAsync(launch.Options());
        var pair = launch.PairViaOutput ? server.BeginPairing() : null;
        var snapshot = server.Manifest;
        await Console.Out.WriteLineAsync(JsonSerializer.Serialize(new
        {
            address = server.Address,
            sha256 = server.Fingerprint,
            server.HostName,
            pairing = pair,
            snapshot.Complete,
            snapshot.Version,
            audioCount = snapshot.Files.Count(f => f.Kind == "audio"),
            issueCount = snapshot.Issues.Count
        }, JsonSerializerOptions.Web));
        await Console.Out.FlushAsync();
        while (await Console.In.ReadLineAsync() is { } line)
            if (line.Trim().Equals("stop", StringComparison.OrdinalIgnoreCase)) break;
        return 0;
    }
}
