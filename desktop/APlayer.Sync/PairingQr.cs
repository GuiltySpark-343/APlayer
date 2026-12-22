using System.Text.Json;
using System.Windows.Media.Imaging;
using APlayer.Service;
using QRCoder;

namespace APlayer.Sync;

internal static class PairingQr
{
    public static string Payload(Uri endpoint, string host, string fingerprint, PairChallenge challenge) =>
        JsonSerializer.Serialize(new
        {
            service = "APlayer",
            v = 1,
            address = endpoint.Host,
            endpoint.Port,
            host,
            sha256 = fingerprint,
            challenge.Code,
            challenge.ExpiresAt
        }, JsonSerializerOptions.Web);

    public static byte[] Png(string payload)
    {
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M);
        using var qr = new PngByteQRCode(data);
        return qr.GetGraphic(6);
    }

    public static BitmapImage Image(SyncServer server, PairChallenge challenge)
    {
        var data = Payload(server.Address, server.HostName, server.Fingerprint, challenge);
        using var stream = new MemoryStream(Png(data));
        var image = new BitmapImage();
        image.BeginInit();
        image.CacheOption = BitmapCacheOption.OnLoad;
        image.StreamSource = stream;
        image.EndInit();
        image.Freeze();
        return image;
    }
}
