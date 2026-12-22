using APlayer.Library;
using System.Net;
using System.Net.Http.Json;
using System.Text.Json;

namespace APlayer.Service.Tests;

public sealed partial class ServerTests
{
    private sealed record Snapshot(string LibraryId, string Version, bool Complete, LibraryItem[] Files);

    [Fact]
    public async Task EqualCountsCanNeedTwoWayMergeThenDesktopAddsMusicInOldAndNewFolders()
    {
        // This directory stands in for the phone. No real device or music directory is used.
        string phone = Directory.CreateDirectory(Path.Combine(_sandbox, "phone")).FullName;
        var phoneYear = Directory.CreateDirectory(Path.Combine(phone, "2020")).FullName;
        File.WriteAllBytes(Path.Combine(phoneYear, "独有.flac"), Tone("flac"));
        File.WriteAllText(Path.Combine(phoneYear, "独有.lrc"), "[00:00.00]测试");
        var phoneLibrary = new MusicCatalog(phone);
        var phoneStore = new IncomingStore(phone);
        await Restart();
        var (id, token) = await Pair();
        var before = await _http.GetFromJsonAsync<Snapshot>("/v1/manifest");
        Assert.True(before!.Complete);
        var onPhone = await phoneLibrary.ScanAsync();
        Assert.Equal(before.Files.Length, onPhone.Files.Count);
        Assert.Empty(before.Files.Select(x => x.Sha256).Intersect(onPhone.Files.Select(x => x.Sha256)));

        async Task Download(Snapshot snapshot, IEnumerable<LibraryItem> wanted)
        {
            foreach (var item in wanted)
            {
                using var audio = await _http.GetStreamAsync($"/v1/files/{item.Id}?version={snapshot.Version}");
                await phoneStore.ReceiveAsync(new(item.TargetPath, item.Size, item.Sha256), audio);
            }
        }

        // A cancelled preview has created nothing on either side.
        Assert.Null(_server.Import);
        Assert.False(Directory.Exists(Path.Combine(Root, "2020")));
        Assert.False(Directory.Exists(Path.Combine(phone, "2019加油")));
        await Download(before, before.Files);

        var phoneOnly = onPhone.Files.OrderBy(f => f.Kind).ToArray();
        var endpoint = await PrepareBatch(id, phoneOnly.Select(f =>
            (f.RelativePath, File.ReadAllBytes(Path.Combine(phone, f.RelativePath)))).ToArray());
        for (int i = 0; i < phoneOnly.Length; ++i)
        {
            await using var file = await phoneLibrary.OpenReadAsync(phoneOnly[i]);
            using var response = await _http.PutAsync($"{endpoint}/{i}", new StreamContent(file));
            response.EnsureSuccessStatusCode();
        }
        Assert.Null(_server.Import);
        var merged = await _http.GetFromJsonAsync<Snapshot>("/v1/manifest");
        Assert.Equal(4, merged!.Files.Length);
        var refreshed = await phoneLibrary.ScanAsync();
        Assert.Equal(merged.Files.Select(x => (x.RelativePath, x.Sha256)),
            refreshed.Files.Select(x => (x.RelativePath, x.Sha256)));
        var baseline = merged.Files.Select(f => f.Sha256).ToHashSet();

        // Restart without import privileges. A new phone-only song stays on the phone.
        await Restart(false);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        File.WriteAllBytes(Path.Combine(phoneYear, "手机后来新增.wav"), Tone("wav"));
        File.WriteAllBytes(Path.Combine(Root, "2019加油", "补收.ogg"), Tone("ogg"));
        var newYear = Directory.CreateDirectory(Path.Combine(Root, "2027")).FullName;
        File.WriteAllBytes(Path.Combine(newYear, "新增.m4a"), Tone("m4a"));
        File.WriteAllBytes(Path.Combine(newYear, "同内容不同名字.mp3"), Tone("mp3"));
        var daily = await _http.GetFromJsonAsync<Snapshot>("/v1/manifest");
        var changes = daily!.Files.Where(f => f.Kind == "audio" && !baseline.Contains(f.Sha256)).ToArray();
        Assert.Equal(2, changes.Length);
        await Download(daily, changes);
        Assert.Equal(Tone("m4a"), File.ReadAllBytes(Path.Combine(phone, "2027", "新增.m4a")));
        Assert.Equal(Tone("ogg"), File.ReadAllBytes(Path.Combine(phone, "2019加油", "补收.ogg")));
        Assert.False(File.Exists(Path.Combine(phone, "2027", "同内容不同名字.mp3")));
        Assert.True(File.Exists(Path.Combine(phoneYear, "手机后来新增.wav")));
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PostAsJsonAsync("/v1/merge",
            Proposal("2020/手机后来新增.wav", Tone("wav")))).StatusCode);
        Assert.False(File.Exists(Path.Combine(Root, "2020", "手机后来新增.wav")));
        var check = await _http.GetFromJsonAsync<JsonElement>("/v1/status");
        Assert.Equal(5, check.GetProperty("audioCount").GetInt32());
        Assert.Equal(4, check.GetProperty("distinctCount").GetInt32());
        Assert.False(check.GetProperty("receiveEnabled").GetBoolean());
        var final = await phoneLibrary.ScanAsync();
        Assert.Empty(daily.Files.Select(f => f.Sha256).Except(final.Files.Select(f => f.Sha256)));
    }
}
