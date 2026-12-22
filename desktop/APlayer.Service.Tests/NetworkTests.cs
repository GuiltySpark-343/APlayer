using APlayer.Service;
using System.Net;

namespace APlayer.Service.Tests;

public sealed class NetworkTests
{
    [Fact]
    public void AmbiguousBindingsRequireAnotherLocalAddress()
    {
        var first = new NetworkBinding(IPAddress.Parse("192.168.1.5"), IPAddress.Parse("255.255.255.0"), 9, "wifi");
        var other = first with { InterfaceIndex = 10, Name = "ethernet" };
        Assert.Equal(first, NetworkBinding.Select([first], first.Address));
        Assert.Throws<ArgumentException>(() => NetworkBinding.Select([first, other], first.Address));
        Assert.Throws<ArgumentException>(() => NetworkBinding.Select([first], IPAddress.Any));
    }

    [Fact]
    public void BindingOnlyAdmitsSelectedSubnet()
    {
        var loopback = NetworkBinding.Available().Single(b => b.InterfaceIndex == 0);
        Assert.True(loopback.Accepts(IPAddress.Loopback));
        Assert.False(loopback.Accepts(IPAddress.Parse("192.168.0.12")));
        Assert.False(loopback.Accepts(null));
        var binding = new NetworkBinding(IPAddress.Parse("192.168.11.5"), IPAddress.Parse("255.255.255.0"), 12, "wifi");
        Assert.True(binding.Accepts(IPAddress.Parse("192.168.11.6")));
        Assert.False(binding.Accepts(IPAddress.Parse("192.168.1.6")));
        Assert.False(binding.Accepts(IPAddress.Parse("198.51.100.99")));
    }

    [Fact]
    public void ExpiringWhileCheckingFilesDoesNotAuthorizeABatch()
    {
        var root = Directory.CreateTempSubdirectory("aplayer-expiry-");
        try
        {
            var options = new SyncOptions(root.FullName, "", IPAddress.Loopback, AllowInitialImport: true);
            var clock = new ManualClock();
            using var gate = new MergeGate(options, "library", clock);
            gate.Arm("phone");
            var window = gate.CheckAccess("phone");
            var proposal = new MergeRequest("library", "v1", true, [new("new.wav", 1024, new string('A', 64))]);
            var snapshot = new APlayer.Library.LibraryManifest("v1", clock.Now, true, [], []);
            clock.Step = TimeSpan.FromMinutes(11);
            var denial = Assert.Throws<SyncFault>(() => gate.Approve("phone", window, proposal, snapshot));
            Assert.Equal(403, denial.Status);
            Assert.Null(gate.Status);
            Assert.Empty(root.EnumerateFileSystemInfos());
        }
        finally { root.Delete(); }
    }

    [Fact]
    public void NoAnnouncementOnLoopbackAndServiceUsesDnsSdLabel()
    {
        var local = NetworkBinding.Available().Single(b => b.InterfaceIndex == 0);
        Assert.Null(Discovery.Advertise(local, "test.local", 47321, _ => Assert.Fail()));
        Assert.Equal("APlayer-ab1234._aplayer-sync._tcp.local", Discovery.InstanceName("aplayer-ab1234.local"));
    }

    [Fact]
    public void PairingCodesExpireAndDoNotSurviveRestarts()
    {
        var temp = Path.Combine(Path.GetTempPath(), "aplayer-id-" + Guid.NewGuid().ToString("N"));
        try
        {
            var root = Directory.CreateDirectory(Path.Combine(temp, "library")).FullName;
            var options = new SyncOptions(root, Path.Combine(temp, "state"), IPAddress.Loopback);
            var clock = new ManualClock();
            PairChallenge old;
            using (var identity = new Identity(options, clock))
            {
                var expired = identity.BeginPairing();
                clock.Now = clock.Now.AddMinutes(4);
                Assert.Throws<SyncFault>(() => identity.Pair(new("Phone", expired.Code)));
                old = identity.BeginPairing();
            }
            using var reopened = new Identity(options, clock);
            Assert.Throws<SyncFault>(() => reopened.Pair(new("Phone", old.Code)));
            Assert.Empty(reopened.Devices);
            var code = reopened.BeginPairing().Code;
            var valid = reopened.Pair(new("Phone", code));
            using var other = new Identity(options with { LibraryPath = Directory.CreateDirectory(Path.Combine(temp, "other")).FullName }, clock);
            Assert.NotEqual(reopened.LibraryId, other.LibraryId);
            Assert.Throws<SyncFault>(() => other.Authenticate("Bearer " + valid.Token));
        }
        finally { Directory.Delete(temp, true); }
    }

    private sealed class ManualClock : TimeProvider
    {
        public DateTimeOffset Now { get; set; } = DateTimeOffset.UtcNow;
        public TimeSpan Step { get; set; }
        public override DateTimeOffset GetUtcNow()
        {
            var current = Now;
            Now += Step;
            return current;
        }
    }
}
