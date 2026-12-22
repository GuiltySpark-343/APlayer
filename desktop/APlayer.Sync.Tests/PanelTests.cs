using System.Net.Http;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace APlayer.Sync.Tests;

public sealed class PanelTests
{
    [Fact]
    public async Task DesktopPanelShowsRealCountsAndCanRefreshAndStop()
    {
        var completion = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var thread = new Thread(() =>
        {
            var dispatcher = Dispatcher.CurrentDispatcher;
            dispatcher.InvokeAsync(async () =>
            {
                try
                {
                    await ExercisePanel();
                    completion.SetResult();
                }
                catch (Exception error) { completion.SetException(error); }
                finally { dispatcher.BeginInvokeShutdown(DispatcherPriority.Normal); }
            });
            Dispatcher.Run();
        })
        { IsBackground = true };
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        await completion.Task.WaitAsync(TimeSpan.FromSeconds(30));
    }

    private static async Task ExercisePanel()
    {
        var temp = Directory.CreateTempSubdirectory("aplayer-panel-");
        var music = temp.CreateSubdirectory("音乐收藏");
        var year = music.CreateSubdirectory("2019加油");
        var fixtures = Path.Combine(AppContext.BaseDirectory, "Fixtures");
        void Add(string source, string target) =>
            File.Copy(Path.Combine(fixtures, "tone." + source), Path.Combine(year.FullName, target));
        Add("mp3", "夏夜来信.mp3");
        Add("wav", "海边散步.wav");
        Add("flac", "深蓝色的风.mp3");
        Add("ogg", "午后光线.ogg");
        File.WriteAllText(Path.Combine(year.FullName, "夏夜来信.lrc"), "[00:00.01]夏夜来信");
        File.WriteAllText(Path.Combine(year.FullName, "秋日.lrc"), "[00:00.01]秋日");
        var options = Launch.Parse(["--read-only", "--port", "0", "--state", Path.Combine(temp.FullName, "state")]);
        var window = new MainWindow(options);
        try
        {
            Assert.False(window.AllowReceive.IsEnabled);
            Assert.False(window.AllowReceive.IsChecked);
            Assert.Equal(0, window.Adapter.SelectedIndex);
            Render(window, "default");
            Assert.Contains(VisibleText(window.Adapter), text => text.StartsWith("仅本机"));
            window.RootPath.Text = music.FullName;
            await window.StartServiceAsync();
            Assert.Equal("4", window.SongCount.Text);
            Assert.Equal("1", window.LyricCount.Text);
            Assert.Equal("2", window.NoticeCount.Text);
            Assert.Equal(4, window.Rows.Items.Count);
            Assert.False(window.AllowReceive.IsEnabled);
            Render(window, "running");
            window.Search.Text = "夏夜来信";
            Assert.Single(window.Rows.Items.Cast<object>());
            window.Search.Text = "";
            window.WarningsTab.IsChecked = true;
            Assert.Equal(2, window.Rows.Items.Count);
            Render(window, "narrow", 946, 632);
            window.SongsTab.IsChecked = true;
            window.ShowPairing();
            Assert.NotNull(window.Qr.Source);
            Assert.Equal(Visibility.Visible, window.PairLayer.Visibility);
            // Only render with temporary credentials for this local fixture. Never capture a live user session.
            Render(window, "pair");
            var fingerprint = window.Pin.Text.Replace(" ", "").Replace("\n", "");
            var hostname = window.TlsName.Text;
            Assert.Matches("^aplayer-[a-f0-9]{12}\\.local$", hostname);
            using var client = new HttpClient(new HttpClientHandler
            {
                UseProxy = false,
                ServerCertificateCustomValidationCallback = (_, cert, _, _) =>
                    cert?.GetCertHashString(HashAlgorithmName.SHA256) == fingerprint &&
                    cert.GetNameInfo(X509NameType.DnsName, false) == hostname
            })
            { BaseAddress = new Uri(window.Endpoint.Text) };
            var code = window.PairCode.Text.Replace(" ", "");
            var response = await client.PostAsJsonAsync("/v1/pair", new { name = "测试手机", code });
            response.EnsureSuccessStatusCode();
            var result = await response.Content.ReadFromJsonAsync<JsonElement>();
            var shortId = result.GetProperty("deviceId").GetString()![..8];
            await window.RescanAsync();
            Assert.Equal(Visibility.Collapsed, window.PairLayer.Visibility);
            Assert.Equal("1 台", window.DeviceCount.Text);
            Render(window, "paired");
            Assert.Contains(VisibleText(window.Phones), text => text.Contains("测试手机") && text.Contains(shortId));
            Assert.Equal(Visibility.Collapsed, window.Arm.Visibility);
            window.HidePairing();
            Assert.Null(window.Qr.Source);
            Add("m4a", "新的歌.m4a");
            await window.RescanAsync();
            Assert.Equal("5", window.SongCount.Text);
            await window.StopServiceAsync();
            Assert.True(window.Adapter.IsEnabled);
            Assert.False(window.AllowReceive.IsEnabled);
            Assert.True(window.Rows.Items.IsEmpty);
            var allowed = new MainWindow(options with { Locked = false });
            try
            {
                allowed.RootPath.Text = music.FullName;
                Assert.True(allowed.AllowReceive.IsEnabled);
                Assert.False(allowed.AllowReceive.IsChecked);
                allowed.AllowReceive.IsChecked = true;
                await allowed.StartServiceAsync();
                Assert.Equal(Visibility.Visible, allowed.Arm.Visibility);
                Assert.True(allowed.Arm.IsEnabled);
                Assert.Equal("只读", allowed.ModeText.Text);
                Render(allowed, "allow", 946, 632);
                var closed = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
                allowed.Closed += (_, _) => closed.TrySetResult();
                allowed.Close();
                await closed.Task.WaitAsync(TimeSpan.FromSeconds(6));
                Assert.Empty(allowed.Rows.Items);
            }
            finally
            {
                await allowed.StopServiceAsync();
                if (allowed.IsLoaded) allowed.Close();
            }
        }
        finally
        {
            await window.StopServiceAsync();
            window.Close();
            temp.Delete(true);
        }
    }

    private static IEnumerable<string> VisibleText(DependencyObject parent)
    {
        if (parent is TextBlock label) yield return label.Text;
        for (int i = 0; i < VisualTreeHelper.GetChildrenCount(parent); ++i)
            foreach (var text in VisibleText(VisualTreeHelper.GetChild(parent, i))) yield return text;
    }

    private static void Render(MainWindow window, string name, int width = 1120, int height = 740)
    {
        var content = (FrameworkElement)window.Content;
        content.Measure(new Size(width, height));
        content.Arrange(new Rect(0, 0, width, height));
        content.UpdateLayout();
        Assert.True(content.DesiredSize.Width <= width);
        Assert.True(content.DesiredSize.Height <= height);
        var target = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
        target.Render(content);
        if (Environment.GetEnvironmentVariable("APLAYER_TEST_RENDER") != "1") return;
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(target));
        using var file = File.Create(Path.Combine(Path.GetTempPath(), $"aplayer-test-{name}.png"));
        encoder.Save(file);
    }
}
