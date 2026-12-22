using System.ComponentModel;
using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using APlayer.Library;
using APlayer.Service;
using Microsoft.Win32;

namespace APlayer.Sync;

internal sealed partial class MainWindow : Window
{
    private readonly Launch _launch;
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromMilliseconds(500) };
    private SyncServer? _server;
    private LibraryManifest? _snapshot;
    private ServiceActivity? _lastEvent;
    private CancellationTokenSource? _starting;
    private bool _stopping, _closing, _ready;
    private DateTimeOffset? _lastComplete;

    public MainWindow(Launch launch)
    {
        _launch = launch;
        InitializeComponent();
        RootPath.Text = launch.Directory ?? "";
        Port.Text = launch.Port.ToString(CultureInfo.InvariantCulture);
        FillNetworks();
        _timer.Tick += (_, _) => RefreshPanel();
        _ready = true;
        ApplyState();
        PopulateList();
    }

    private async void OnLoaded(object sender, RoutedEventArgs e)
    {
        if (_launch.Directory is not null && _server == null) await Run(StartServiceAsync);
    }

    private void FillNetworks()
    {
        var selected = (Adapter.SelectedItem as NetworkBinding)?.Address;
        var choices = NetworkBinding.Available();
        Adapter.ItemsSource = choices;
        Adapter.SelectedItem = choices.FirstOrDefault(i => i.Address.Equals(selected)) ?? choices[0];
    }

    private void AdapterOpened(object? sender, EventArgs e)
    {
        if (_ready && _server == null) FillNetworks();
    }

    private void NetworkChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_ready) ConnectionDetails();
    }

    private void BrowseClick(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFolderDialog { Title = "选择音乐文件夹", Multiselect = false };
        if (Directory.Exists(RootPath.Text)) dialog.InitialDirectory = RootPath.Text;
        if (dialog.ShowDialog(this) == true) RootPath.Text = dialog.FolderName;
    }

    private void PathChanged(object sender, TextChangedEventArgs e)
    {
        if (FolderPlaceholder is null) return;
        FolderPlaceholder.Visibility = Visible(string.IsNullOrWhiteSpace(RootPath.Text));
        if (_ready && _server == null) PopulateList();
    }

    private async void PowerClick(object sender, RoutedEventArgs e)
    {
        if (_starting != null) _starting.Cancel();
        else if (_server != null) await Run(StopServiceAsync);
        else
        {
            if (string.IsNullOrWhiteSpace(RootPath.Text)) BrowseClick(sender, e);
            if (!string.IsNullOrWhiteSpace(RootPath.Text)) await Run(StartServiceAsync);
        }
    }

    internal async Task StartServiceAsync()
    {
        if (_server != null || _starting != null || _stopping) return;
        var root = RootPath.Text.Trim().Trim('"');
        if (root.Length == 0) throw new ArgumentException("请选择音乐文件夹。");
        if (!int.TryParse(Port.Text, NumberStyles.None, CultureInfo.InvariantCulture, out var port) || port > 65535)
            throw new ArgumentException("端口必须为 0 到 65535 之间的数字。");
        if (Adapter.SelectedItem is not NetworkBinding network) throw new ArgumentException("请选择连接方式。");
        var settings = new SyncOptions(root, _launch.State, network.Address, port,
            AllowInitialImport: !_launch.Locked && AllowReceive.IsChecked == true);
        RootPath.Text = Path.TrimEndingDirectorySeparator(Path.GetFullPath(root));
        using var starter = new CancellationTokenSource();
        _starting = starter;
        ApplyState();
        PopulateList();
        try
        {
            var server = await Task.Run(() => SyncServer.StartAsync(settings, starter.Token));
            if (starter.IsCancellationRequested) await server.DisposeAsync();
            else
            {
                _server = server;
                _timer.Start();
            }
        }
        finally
        {
            _starting = null;
            ApplyState();
            RefreshPanel();
            PopulateList();
            if (_closing) Close();
        }
    }

    internal async Task StopServiceAsync()
    {
        if (_server is null || _stopping) return;
        _stopping = true;
        _timer.Stop();
        HidePairing();
        var server = _server;
        _server = null;
        _snapshot = null;
        _lastEvent = null;
        _lastComplete = null;
        AllowReceive.IsChecked = false;
        ApplyState();
        PopulateList();
        try { await server.DisposeAsync(); }
        finally
        {
            _stopping = false;
            ApplyState();
            if (_closing) Close();
        }
    }

    private async void OnClosing(object? sender, CancelEventArgs args)
    {
        if (_server is null && _starting == null && !_stopping) return;
        args.Cancel = true;
        if (_closing) return;
        _closing = true;
        _starting?.Cancel();
        if (_server != null)
            await Dispatcher.InvokeAsync(async () => await Run(StopServiceAsync)).Task.Unwrap();
    }

    private async Task Run(Func<Task> operation)
    {
        Alert.Visibility = Visibility.Collapsed;
        try { await operation(); }
        catch (OperationCanceledException) { }
        catch (Exception error) { ShowError(error); }
    }

    private void ShowError(Exception error)
    {
        if (_closing) return;
        AlertText.Text = error switch
        {
            DirectoryNotFoundException => "找不到音乐文件夹，请检查路径或移动硬盘。",
            UnauthorizedAccessException => "无法访问文件夹，请检查读取权限和目录类型。",
            IOException e when e.InnerException is Microsoft.AspNetCore.Connections.AddressInUseException ||
                               e.GetBaseException() is System.Net.Sockets.SocketException =>
                "端口无法使用，试试其他端口或填 0 自动分配。",
            IOException e when (e.HResult & 0xffff) == 32 => "该曲库正在使用中，请先关闭另一个服务或占用文件的程序。",
            IOException => "目录或文件暂时不可用，请检查磁盘和文件权限。",
            System.Security.Cryptography.CryptographicException =>
                "无法读取本机配对凭据，请使用保存凭据的 Windows 用户启动。",
            _ => error.Message
        };
        AlertText.ToolTip = error.Message;
        Alert.Visibility = Visibility.Visible;
    }

    private void DismissAlert(object sender, RoutedEventArgs e) => Alert.Visibility = Visibility.Collapsed;
    private static Visibility Visible(bool show) => show ? Visibility.Visible : Visibility.Collapsed;
    private static Brush BrushOf(string value) => (Brush)new BrushConverter().ConvertFromString(value)!;

    private void ApplyState()
    {
        bool active = _server != null, starting = _starting != null;
        bool idle = !active && !starting && !_stopping;
        Power.IsEnabled = !_stopping;
        PowerLabel.Text = starting ? "正在检查曲库" : active ? "服务运行中" : _stopping ? "正在停止" : "未启动";
        PowerLight.Fill = BrushOf(active ? "#1DAB85" : starting ? "#E59743" : "#98A1B2");
        PowerText.Text = starting ? "取消启动" : active || _stopping ? "停止服务" : "启动服务";
        PowerIcon.Text = idle ? "\uE768" : "\uE71A";
        Power.Background = idle ? (Brush)FindResource("Accent") : Brushes.White;
        Power.Foreground = idle ? Brushes.White : BrushOf("#AA343C");
        Power.BorderBrush = idle ? Power.Background : BrushOf("#ECD6DB");
        Adapter.IsEnabled = Browse.IsEnabled = Port.IsEnabled = idle;
        RootPath.IsReadOnly = !idle;
        AllowReceive.IsEnabled = idle && !_launch.Locked;
        Pair.IsEnabled = Copy.IsEnabled = active;
        Search.IsEnabled = active;
        if (!active)
        {
            Search.Clear();
            SongsTab.IsChecked = true;
            SongCount.Text = LyricCount.Text = MusicSize.Text = NoticeCount.Text = "—";
            SizeUnit.Text = "";
            ScanInfo.Text = starting ? "正在读取音频并核对文件内容，首次扫描可能需要一点时间…" : "启动后自动扫描所有子文件夹";
            ScanInfo.Foreground = (Brush)FindResource("Muted");
        }
        FolderPlaceholder.Visibility = Visible(string.IsNullOrWhiteSpace(RootPath.Text));
        ConnectionDetails();
        UpdateDevices();
        UpdateImport();
        ScanState();
    }

    private void RefreshPanel()
    {
        var server = _server;
        if (server is null) return;
        var snapshot = server.Manifest;
        if (_snapshot != snapshot)
        {
            var changed = _snapshot?.Version != snapshot.Version;
            _snapshot = snapshot;
            if (snapshot.Complete) _lastComplete = snapshot.ScannedAt.ToLocalTime();
            ScanInfo.Foreground = snapshot.Complete ? (Brush)FindResource("Muted") : BrushOf("#AA5315");
            ScanInfo.Text = snapshot.Complete ? $"上次完整扫描  {_lastComplete:MM-dd  HH:mm:ss}" :
                "扫描不完整，请检查目录" + (_lastComplete == null ? "" : $"  ·  上次完整扫描 {_lastComplete:HH:mm:ss}");
            if (changed)
            {
                var songs = snapshot.Files.Where(f => f.Kind == "audio").ToArray();
                SongCount.Text = songs.Length.ToString("N0");
                LyricCount.Text = (snapshot.Files.Count - songs.Length).ToString("N0");
                (MusicSize.Text, SizeUnit.Text) = PreviewRow.Capacity(songs.Sum(f => f.Size));
                NoticeCount.Text = snapshot.Issues.Count.ToString("N0");
                PopulateList();
            }
        }
        var recent = server.Activities.FirstOrDefault();
        if (recent != _lastEvent)
        {
            _lastEvent = recent;
            if (ActivityTab.IsChecked == true) PopulateList();
        }
        ScanState();
        UpdateDevices();
        UpdateImport();
        UpdatePairing();
    }

    private void ScanState()
    {
        bool scanning = _server?.IsScanning == true || _starting != null;
        Busy.Visibility = Visible(scanning);
        RescanText.Text = scanning ? "正在扫描" : "重新扫描";
        Rescan.IsEnabled = !scanning && _server != null;
    }

    internal async Task RescanAsync()
    {
        if (_server is null) return;
        var check = _server.RefreshAsync();
        ScanState();
        try { await check; }
        finally { RefreshPanel(); }
    }

    private async void RefreshClick(object sender, RoutedEventArgs e) => await Run(RescanAsync);
    private void ChangeTab(object sender, RoutedEventArgs e)
    {
        if (!_ready) return;
        Search.Clear();
        PopulateList();
    }
    private void SearchChanged(object sender, TextChangedEventArgs e)
    {
        if (_ready) PopulateList();
    }
    private void ClearSearchClick(object sender, RoutedEventArgs e) => Search.Clear();

    private void PopulateList()
    {
        var query = Search.Text.Trim();
        SearchHint.Visibility = Visible(query == "");
        ClearSearch.Visibility = Visible(query != "");
        var warnings = WarningsTab.IsChecked == true;
        var activity = ActivityTab.IsChecked == true;
        SearchHint.Text = warnings ? "搜索文件或提示" : activity ? "搜索活动" : "搜索歌曲、歌手或目录";
        IEnumerable<PreviewRow> entries = _server == null ? [] :
            warnings ? _server.Manifest.Issues.Select(PreviewRow.Warning) :
            activity ? _server.Activities.Select(PreviewRow.Event) :
            _server.Manifest.Files.Where(f => f.Kind == "audio").Select(PreviewRow.Song);
        var rows = entries.Where(item => item.Matches(query)).ToArray();
        Rows.ItemsSource = rows;
        Empty.Visibility = Visible(rows.Length == 0);
        if (rows.Length > 0) return;
        (EmptyTitle.Text, EmptyHelp.Text, EmptySymbol.Text) =
            _starting != null ? ("正在扫描曲库", "正在读取歌曲、歌词和音频标签…", "\uE895") :
            _server == null ? (RootPath.Text == "" ? "选择你的音乐文件夹" : "准备好检查曲库了",
                "点击「启动服务」，即可查看歌曲和配套歌词。", "\uE8D6") :
            query != "" ? ("没有找到匹配项", "试试其他关键词或清空搜索。", "\uE721") :
            warnings ? ("没有需要留意的文件", "扫描时未发现格式或目录问题。", "\uE73E") :
            activity ? ("还没有活动", "服务和传输记录会显示在这里。", "\uE823") :
            ("没有可同步的歌曲", "请检查目录或查看「需留意」。", "\uE8D6");
    }
}
