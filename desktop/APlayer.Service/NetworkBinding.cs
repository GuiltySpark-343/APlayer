using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace APlayer.Service;

public sealed record NetworkBinding(IPAddress Address, IPAddress Mask, int InterfaceIndex, string Name)
{
    public string Display => InterfaceIndex == 0 ? "仅本机  ·  127.0.0.1" : $"{Name}  ·  {Address}";

    internal static NetworkBinding Select(IEnumerable<NetworkBinding> choices, IPAddress address)
    {
        var matches = choices.Where(b => b.Address.Equals(address)).Take(2).ToArray();
        return matches.Length switch
        {
            1 => matches[0],
            0 => throw new ArgumentException("请选择本机或一个可用的局域网地址。"),
            _ => throw new ArgumentException("多张网卡正在使用同一地址，请选择其他地址。")
        };
    }

    public static IReadOnlyList<NetworkBinding> Available()
    {
        List<NetworkBinding> result = [new(IPAddress.Loopback, IPAddress.Parse("255.0.0.0"), 0, "仅本机")];
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up ||
                adapter.NetworkInterfaceType is not (NetworkInterfaceType.Ethernet or
                    NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.GigabitEthernet)) continue;
            var info = adapter.GetIPProperties();
            foreach (var ip in info.UnicastAddresses)
            {
                if (!IsPrivate(ip.Address) || ip.PrefixLength is < 8 or > 30) continue;
                result.Add(new(ip.Address, ip.IPv4Mask, info.GetIPv4Properties().Index, adapter.Name));
            }
        }
        return result;
    }

    private static bool IsPrivate(IPAddress ip)
    {
        if (ip.AddressFamily != AddressFamily.InterNetwork) return false;
        var bytes = ip.GetAddressBytes();
        return bytes[0] == 10 || (bytes[0] == 192 && bytes[1] == 168) ||
            (bytes[0] == 172 && bytes[1] is >= 16 and <= 31);
    }

    internal bool Accepts(IPAddress? remote)
    {
        if (remote is null) return false;
        if (remote.IsIPv4MappedToIPv6) remote = remote.MapToIPv4();
        if (InterfaceIndex == 0) return IPAddress.IsLoopback(remote);
        if (!IsPrivate(remote)) return false;
        var mask = Mask.GetAddressBytes();
        var here = Address.GetAddressBytes();
        var peer = remote.GetAddressBytes();
        for (int i = 0; i < mask.Length; i++)
            if ((here[i] & mask[i]) != (peer[i] & mask[i])) return false;
        return true;
    }
}
