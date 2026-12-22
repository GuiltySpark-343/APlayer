using APlayer.Library;

namespace APlayer.Service;

/// <summary>Only the local control panel can arm one device. A grant never survives a restart.</summary>
internal sealed class MergeGate : IDisposable
{
    private readonly object _gate = new();
    private readonly SyncOptions _options;
    private readonly string _libraryId;
    private readonly TimeProvider _clock;
    private Grant? _grant;

    private sealed class Grant(string deviceId, DateTimeOffset expiresAt, TimeProvider clock) : IDisposable
    {
        public string DeviceId { get; } = deviceId;
        public DateTimeOffset ExpiresAt { get; } = expiresAt;
        public CancellationTokenSource Lifetime { get; } = new(expiresAt - clock.GetUtcNow(), clock);
        public string Id { get; } = Guid.NewGuid().ToString("N");
        public IncomingFile[]? Files { get; set; }
        public HashSet<int> Completed { get; } = [];
        public HashSet<string> AvailableSongs { get; } = new(StringComparer.OrdinalIgnoreCase);
        public bool Writing { get; set; }
        public ImportReceipt Receipt => new(Id, ExpiresAt, Completed.Order().ToArray(), Files!.Length);

        public void Dispose()
        {
            Lifetime.Cancel();
            Lifetime.Dispose();
        }
    }

    public MergeGate(SyncOptions options, string libraryId, TimeProvider clock)
    {
        _options = options;
        _libraryId = libraryId;
        _clock = clock;
    }

    private Grant? Current
    {
        get
        {
            if (_grant is not null && (_grant.Lifetime.IsCancellationRequested || _grant.ExpiresAt <= _clock.GetUtcNow()))
            {
                _grant.Dispose();
                _grant = null;
            }
            return _grant;
        }
    }

    public ImportStatus? Status
    {
        get
        {
            lock (_gate)
            {
                var g = Current;
                return g == null ? null : new(g.DeviceId, g.ExpiresAt, g.Completed.Count, g.Files?.Length ?? 0, g.Writing);
            }
        }
    }

    public void Arm(string deviceId)
    {
        lock (_gate)
        {
            if (!_options.AllowInitialImport) throw new InvalidOperationException("本次服务以只读模式启动。");
            if (Current != null) throw new InvalidOperationException("请先关闭正在使用的接收授权。");
            _grant = new Grant(deviceId, _clock.GetUtcNow().AddMinutes(10), _clock);
        }
    }

    public void Stop(string? onlyFor = null)
    {
        lock (_gate)
        {
            if (_grant == null || (onlyFor != null && _grant.DeviceId != onlyFor)) return;
            _grant.Dispose();
            _grant = null;
        }
    }

    private Grant Require(string deviceId, string? id = null)
    {
        var g = Current;
        if (g is null || g.DeviceId != deviceId ||
            (id != null && (g.Files is null || id != g.Id)))
            throw new SyncFault(403, "receive_not_authorized");
        return g;
    }

    public string CheckAccess(string deviceId)
    {
        lock (_gate) return Require(deviceId).Id;
    }

    public ImportReceipt Approve(string deviceId, string window, MergeRequest request, LibraryManifest library)
    {
        lock (_gate)
        {
            var original = Require(deviceId);
            if (original.Id != window) throw new SyncFault(403, "receive_not_authorized");
            if (original.Files != null) throw new SyncFault(409, "merge_already_active");
            if (!request.Confirmed || request.Files is not { Length: > 0 and <= 4096 })
                throw new SyncFault(400, "confirmation_required");
            if (!library.Complete || request.LibraryId != _libraryId || request.Version != library.Version)
                throw new SyncFault(409, "check_library_again");

            ValidateBatch(request.Files, library);
            // Validation may traverse thousands of paths. Check the original deadline again.
            if (Current != original) throw new SyncFault(403, "receive_not_authorized");
            // Once the phone confirms a fixed list, allow time for the first full library transfer.
            _grant = new Grant(deviceId, _clock.GetUtcNow().AddHours(2), _clock) { Files = request.Files };
            foreach (var song in library.Files.Where(f => f.Kind == "audio"))
                _grant.AvailableSongs.Add(Stem(song.RelativePath));
            original.Dispose();
            return _grant.Receipt;
        }
    }

    private void ValidateBatch(IncomingFile[] files, LibraryManifest library)
    {
        var store = new IncomingStore(_options.LibraryPath);
        var paths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var audio = library.Files.Where(f => f.Kind == "audio").ToArray();
        var content = audio.Select(f => f.Sha256).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var stems = audio.Select(f => Stem(f.RelativePath)).ToHashSet(StringComparer.OrdinalIgnoreCase);

        long size = 0;
        foreach (var file in files)
        {
            if (file is null || string.IsNullOrWhiteSpace(file.RelativePath) || string.IsNullOrEmpty(file.Sha256))
                throw new SyncFault(400, "invalid_file");
            store.Validate(file);
            if (!paths.Add(file.RelativePath)) throw new SyncFault(409, "duplicate_destination");
            if (!Lyric(file))
            {
                if (!content.Add(file.Sha256)) throw new SyncFault(409, "already_in_library");
                stems.Add(Stem(file.RelativePath));
            }
            size = checked(size + file.Size);
        }
        foreach (var file in files)
        {
            if (Lyric(file) && !stems.Contains(Stem(file.RelativePath)))
                throw new SyncFault(400, "unmatched_lyrics");
            var slash = file.RelativePath.IndexOf('/');
            while (slash >= 0)
            {
                if (paths.Contains(file.RelativePath[..slash])) throw new SyncFault(409, "path_collision");
                slash = file.RelativePath.IndexOf('/', slash + 1);
            }
        }
        if (FreeBytes < size + 16 * 1024 * 1024) throw new SyncFault(507, "not_enough_space");
    }

    public long FreeBytes => new DriveInfo(Path.GetPathRoot(_options.LibraryPath)!).AvailableFreeSpace;
    private static bool Lyric(IncomingFile item) => item.RelativePath.EndsWith(".lrc", StringComparison.OrdinalIgnoreCase);
    private static string Stem(string path) => path[..path.LastIndexOf('.')];

    public ImportReceipt? Receipt(string deviceId)
    {
        lock (_gate)
        {
            var g = Current;
            return g?.DeviceId == deviceId && g.Files != null ? g.Receipt : null;
        }
    }

    public void Cancel(string deviceId, string id)
    {
        lock (_gate)
        {
            Require(deviceId, id);
            Stop();
        }
    }

    public async Task<ImportReceipt> ReceiveAsync(string deviceId, string id, int index, long? length,
        Stream body, CancellationToken cancellationToken)
    {
        Grant g;
        IncomingFile target;
        CancellationTokenSource pending;
        lock (_gate)
        {
            g = Require(deviceId, id);
            if (index < 0 || index >= g.Files!.Length) throw new SyncFault(404, "invalid_slot");
            if (g.Writing) throw new SyncFault(409, "another_file_in_progress");
            if (g.Completed.Contains(index)) throw new SyncFault(409, "already_received");
            target = g.Files[index];
            if (!length.HasValue || length.Value != target.Size) throw new SyncFault(400, "length_mismatch");
            if (Lyric(target) && !g.AvailableSongs.Contains(Stem(target.RelativePath)))
                throw new SyncFault(409, "send_audio_first");
            pending = CancellationTokenSource.CreateLinkedTokenSource(g.Lifetime.Token, cancellationToken);
            g.Writing = true;
        }

        try
        {
            var store = new IncomingStore(_options.LibraryPath);
            await store.ReceiveAsync(target, body, pending.Token);
            lock (_gate)
            {
                g.Completed.Add(index);
                if (!Lyric(target)) g.AvailableSongs.Add(Stem(target.RelativePath));
                var receipt = g.Receipt;
                if (_grant == g && receipt.Completed.Length == receipt.Total) Stop();
                return receipt;
            }
        }
        finally
        {
            pending.Dispose();
            lock (_gate) g.Writing = false;
        }
    }

    public void Dispose() => Stop();
}
