using System.Globalization;
using System.Net;
using APlayer.Service;

namespace APlayer.Sync;

internal sealed record Launch(string? Directory, string State, int Port, bool Locked, bool Headless, bool PairViaOutput)
{
    public const string Usage = """
        APlayer 曲库同步
          APlayer.Sync.exe [--library <音乐目录>] [--read-only] [--port <端口>] [--state <状态目录>]
          APlayer.Sync.exe --headless --library <音乐目录> [--port 0] [--state <状态目录>] [--pair-stdout]

        使用 --library 自动启动本机服务。--read-only 锁定只读模式。
        --headless 仅供本机程序通过标准输入输出测试。输入 stop 或关闭输入流后退出。
        --pair-stdout 在启动信息中包含一次性配对码，请勿记录到日志。
        """;

    public static Launch Parse(string[] args)
    {
        string? root = null;
        var state = SyncOptions.DefaultState;
        var port = 47321;
        var flags = new HashSet<string>(StringComparer.Ordinal);
        for (var i = 0; i < args.Length; i++)
        {
            var key = args[i];
            if (!flags.Add(key)) throw new ArgumentException("不能重复指定启动参数。");
            string Value()
            {
                if (++i == args.Length || string.IsNullOrWhiteSpace(args[i]) || args[i].StartsWith("--", StringComparison.Ordinal))
                    throw new ArgumentException($"缺少 {key} 的值。");
                return args[i];
            }
            switch (key)
            {
                case "--library": root = Value(); break;
                case "--state": state = Value(); break;
                case "--port":
                    if (!int.TryParse(Value(), NumberStyles.None, CultureInfo.InvariantCulture, out port) || port is < 0 or > 65535)
                        throw new ArgumentException("端口必须为 0 到 65535 之间的数字。");
                    break;
                case "--read-only": case "--headless": case "--pair-stdout": break;
                default: throw new ArgumentException("无法识别的启动参数。");
            }
        }
        bool cli = flags.Contains("--headless"), pair = flags.Contains("--pair-stdout");
        if (cli && root is null) throw new ArgumentException("无界面模式必须指定 --library。");
        if (pair && !cli) throw new ArgumentException("只有无界面模式支持 --pair-stdout。");
        return new(root, state, port, cli || flags.Contains("--read-only"), cli, pair);
    }

    public SyncOptions Options() => new(Directory ?? throw new ArgumentException("请先选择音乐文件夹。"),
        State, IPAddress.Loopback, Port, Announce: !Headless);
}
