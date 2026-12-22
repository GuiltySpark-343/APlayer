using System.Net;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using APlayer.Service;

namespace APlayer.Sync;

internal sealed partial class MainWindow
{
    private sealed record DeviceLine(PairedDevice Device)
    {
        public string Display => $"{Device.Id[..8]}  ·  {Device.Name}";
    }

    private IReadOnlyList<PairedDevice> _devices = [];
    private bool? _importActive;
    private DateTimeOffset _copyReset;

    private void ConnectionDetails()
    {
        var local = Adapter.SelectedItem is not NetworkBinding binding || IPAddress.IsLoopback(binding.Address);
        AdapterLabel.Text = local ? "仅本机" : "局域网";
        ConnectHelp.Text = local ? "当前仅供本机检查。要连接手机，请在启动前选择与手机同一局域网的网卡。" :
            "请让手机和电脑连入同一可信网络。配对后，手机才能查看和下载歌曲。";
        Endpoint.Text = _server?.Address.GetLeftPart(UriPartial.Authority) ?? "启动后显示连接地址";
        Endpoint.ToolTip = _server == null ? null : Endpoint.Text;
        CopyGlyph.Text = "\uE8C8";
    }

    private void CopyClick(object sender, RoutedEventArgs e)
    {
        if (_server == null) return;
        try
        {
            Clipboard.SetText(Endpoint.Text);
            CopyGlyph.Text = "\uE73E";
            _copyReset = DateTimeOffset.UtcNow.AddSeconds(2);
        }
        catch (System.Runtime.InteropServices.ExternalException)
        {
            ShowError(new InvalidOperationException("剪贴板暂时不可用，请稍后重试。"));
        }
    }

    private void PairClick(object sender, RoutedEventArgs e)
    {
        try { ShowPairing(); }
        catch (Exception error) { HidePairing(); ShowError(error); }
    }

    internal void ShowPairing()
    {
        if (_server is null) return;
        var challenge = _server.BeginPairing();
        Qr.Source = PairingQr.Image(_server, challenge);
        PairCode.Text = challenge.Code.Insert(4, " ");
        PairHelp.Text = IPAddress.IsLoopback(IPAddress.Parse(_server.Address.Host))
            ? "此配对码仅供本机测试。连接手机时，请先停止服务，选择局域网网卡后再启动。"
            : $"用 APlayer 扫码，或手动输入 {Endpoint.Text} 和下方主机名，核对指纹后再输入配对码。";
        TlsName.Text = _server.HostName;
        var hash = _server.Fingerprint;
        Pin.Text = string.Join("\n", hash.Chunk(32).Select(line => string.Join(" ",
            line.Chunk(8).Select(value => new string(value)))));
        Page.IsEnabled = false;
        PairLayer.Visibility = Visibility.Visible;
        EndPair.Focus();
        UpdatePairing();
    }

    private static string Countdown(DateTimeOffset until)
    {
        var seconds = (int)Math.Max(0, Math.Ceiling((until - DateTimeOffset.UtcNow).TotalSeconds));
        return $"{seconds / 60:D2}:{seconds % 60:D2}";
    }

    private void UpdatePairing()
    {
        if (_copyReset != default && DateTimeOffset.UtcNow >= _copyReset)
        {
            _copyReset = default;
            CopyGlyph.Text = "\uE8C8";
        }
        if (PairLayer.Visibility != Visibility.Visible) return;
        if (_server?.ActivePairing is not { } challenge) HidePairing();
        else Remaining.Text = $"仅限一次配对   ·   {Countdown(challenge.ExpiresAt)} 后失效";
    }

    private void OnKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Escape && PairLayer.Visibility == Visibility.Visible)
        {
            e.Handled = true;
            HidePairing();
        }
    }

    private void ClosePairClick(object sender, RoutedEventArgs e) => HidePairing();

    internal void HidePairing()
    {
        _server?.StopPairing();
        PairLayer.Visibility = Visibility.Collapsed;
        Page.IsEnabled = true;
        Qr.Source = null;
        Pin.Text = TlsName.Text = PairCode.Text = Remaining.Text = "";
    }

    private void UpdateDevices()
    {
        var paired = _server?.Devices ?? [];
        if (!_devices.SequenceEqual(paired))
        {
            var old = Phones.SelectedItem as DeviceLine;
            var latest = paired.LastOrDefault(d => !_devices.Contains(d));
            _devices = paired;
            var lines = paired.Select(d => new DeviceLine(d)).ToArray();
            Phones.ItemsSource = lines;
            Phones.SelectedItem = lines.FirstOrDefault(line => line.Device.Id == (latest?.Id ?? old?.Device.Id))
                ?? lines.FirstOrDefault();
        }
        DeviceCount.Text = $"{paired.Count} 台";
        NoDevices.Visibility = Visible(paired.Count == 0);
        DeviceControls.Visibility = Visible(paired.Count > 0);
        DeviceHint.Text = _server == null ? "启动服务后查看配对设备" : "配对后可在这里管理手机";
    }

    private void PhoneChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_ready) return;
        PairedAt.Text = Phones.SelectedItem is DeviceLine line ?
            $"配对于 {line.Device.PairedAt.ToLocalTime():yyyy-MM-dd HH:mm}" : "";
        UpdateImport();
    }

    private void RevokeClick(object sender, RoutedEventArgs e)
    {
        if (_server == null || Phones.SelectedItem is not DeviceLine selected) return;
        if (MessageBox.Show(this, $"撤销「{selected.Display}」的访问权限？正在进行的传输将中止，已收到的文件会保留。",
                "撤销配对", MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
        try { _server.Revoke(selected.Device.Id); }
        catch (Exception error) { ShowError(error); }
        RefreshPanel();
    }

    private void ReceiveChanged(object sender, RoutedEventArgs e)
    {
        if (_ready) UpdateImport();
    }

    private void UpdateImport()
    {
        var import = _server?.Import;
        bool authorized = import != null;
        bool enabled = _server?.CanArmImport ?? (!_launch.Locked && AllowReceive.IsChecked == true);
        if (_importActive != authorized)
        {
            _importActive = authorized;
            ModeText.Text = authorized ? "接收中" : "只读";
            ModeBadge.Background = BrushOf(authorized ? "#FFF1DA" : "#E6F6F2");
            ModeIcon.Text = authorized ? "\uE896" : "\uE72E";
            ModeIcon.Foreground = ModeText.Foreground = BrushOf(authorized ? "#914F00" : "#18705E");
        }
        Arm.Visibility = Visible(_server != null && enabled);
        Arm.Content = authorized ? "关闭接收" : "授权所选手机";
        Arm.IsEnabled = authorized || (Phones.SelectedItem != null && _snapshot?.Complete == true);
        AllowReceive.Visibility = Visible(!_launch.Locked && _server == null);
        if (import != null)
        {
            var device = _devices.SingleOrDefault(d => d.Id == import.DeviceId);
            var progress = import.Total == 0 ? "等待手机确认清单" : $"已收到 {import.Completed} / {import.Total} 个文件";
            ImportHint.Text = $"{import.DeviceId[..8]} · {device?.Name} · {progress}\n{Countdown(import.ExpiresAt)} 后关闭授权";
        }
        else if (_launch.Locked) ImportHint.Text = "本次启动已锁定只读。可检查和下载歌曲，手机不能向此目录添加文件。";
        else if (enabled) ImportHint.Text = _server == null
            ? "启动后还需选择并授权手机。仅能添加缺少的歌曲和歌词，已有文件会保留。"
            : "请先配对手机，再为该设备授权。手机确认清单后仅可添加缺失的文件。";
        else ImportHint.Text = _server == null
            ? "平时只从电脑向手机传歌。首次合并两个目录时，可临时允许手机传回歌曲。"
            : "手机只能查看和下载。要接收手机独有的歌曲，请先停止服务并开启首次补齐。";
    }

    private void ArmClick(object sender, RoutedEventArgs e)
    {
        if (_server == null) return;
        try
        {
            if (_server.Import != null) _server.StopImport();
            else if (Phones.SelectedItem is DeviceLine selected)
            {
                var prompt = $"允许「{selected.Display}」向以下目录补齐歌曲和歌词？\n\n{RootPath.Text}\n\n" +
                    "请在手机上核对差异并在 10 分钟内确认。只会新建缺少的文件，已有文件保持原样。本批完成后自动关闭接收。";
                if (MessageBox.Show(this, prompt, "首次补齐", MessageBoxButton.YesNo,
                        MessageBoxImage.Question, MessageBoxResult.No) == MessageBoxResult.Yes)
                    _server.ArmImport(selected.Device.Id);
            }
        }
        catch (Exception error) { ShowError(error); }
        RefreshPanel();
    }
}
