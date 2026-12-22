using System.Runtime.InteropServices;

namespace APlayer.Service;

/// <summary>DNS-SD on the selected Windows interface only. HTTPS still works if discovery is unavailable.</summary>
internal sealed class Discovery : IDisposable
{
    [StructLayout(LayoutKind.Sequential)]
    private struct Request
    {
        public uint Version, InterfaceIndex;
        public nint Instance, Callback, Context, Credentials;
        public int UnicastEnabled;
    }

    [UnmanagedFunctionPointer(CallingConvention.Winapi)]
    private delegate void Completed(uint status, nint context, nint instance);

    private static readonly Completed Callback = OnCompleted;
    private const int Pending = 9506;
    private readonly object _gate = new();
    private readonly Action<string> _log;
    private nint _request, _instance;
    private GCHandle _self;
    private bool _registered, _removing, _disposed;

    private Discovery(Action<string> log) => _log = log;

    internal static string InstanceName(string host) =>
        "APlayer-" + host["aplayer-".Length..host.IndexOf('.')] + "._aplayer-sync._tcp.local";

    public static Discovery? Advertise(NetworkBinding network, string host, int port, Action<string> log)
    {
        if (network.InterfaceIndex == 0) return null;
        var service = new Discovery(log);
        try
        {
            var ip = BitConverter.ToUInt32(network.Address.GetAddressBytes());
            service._instance = DnsServiceConstructInstance(InstanceName(host), host, ref ip, 0, (ushort)port,
                0, 0, 0, 0, 0);
            if (service._instance != 0)
            {
                service._self = GCHandle.Alloc(service);
                service._request = Marshal.AllocHGlobal(Marshal.SizeOf<Request>());
                Marshal.StructureToPtr(new Request
                {
                    Version = 1,
                    InterfaceIndex = (uint)network.InterfaceIndex,
                    Instance = service._instance,
                    Callback = Marshal.GetFunctionPointerForDelegate(Callback),
                    Context = GCHandle.ToIntPtr(service._self)
                }, service._request, false);
                if (DnsServiceRegister(service._request, 0) == Pending) return service;
            }
        }
        catch (Exception e) when (e is DllNotFoundException or EntryPointNotFoundException) { }
        service.Release();
        log("自动发现不可用，请在手机上输入地址");
        return null;
    }

    // The DNS API supplies a separately allocated copy in both completion callbacks.
    private static void OnCompleted(uint status, nint context, nint instance)
    {
        if (instance != 0) DnsServiceFreeInstance(instance);
        var service = (Discovery)GCHandle.FromIntPtr(context).Target!;
        lock (service._gate)
        {
            if (service._removing || status != 0)
            {
                if (!service._removing) service._log("自动发现未启用，仍可用地址连接");
                service.Release();
                return;
            }
            service._registered = true;
            if (service._disposed) service.Remove();
            else service._log("已开启局域网自动发现");
        }
    }

    private void Remove()
    {
        _removing = true;
        if (DnsServiceDeRegister(_request, 0) != Pending) Release();
    }

    private void Release()
    {
        if (_request != 0) Marshal.FreeHGlobal(_request);
        if (_instance != 0) DnsServiceFreeInstance(_instance);
        _request = _instance = 0;
        if (_self.IsAllocated) _self.Free();
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed) return;
            _disposed = true;
            if (_registered && _request != 0) Remove();
        }
    }

    [DllImport("dnsapi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
    private static extern nint DnsServiceConstructInstance(string name, string hostName, ref uint ip4, nint ip6,
        ushort port, ushort priority, ushort weight, uint properties, nint keys, nint values);

    [DllImport("dnsapi.dll")] private static extern uint DnsServiceRegister(nint request, nint cancel);
    [DllImport("dnsapi.dll")] private static extern uint DnsServiceDeRegister(nint request, nint cancel);
    [DllImport("dnsapi.dll")] private static extern void DnsServiceFreeInstance(nint instance);
}
