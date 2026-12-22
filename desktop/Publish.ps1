#Requires -Version 7.0
[CmdletBinding()]
param(
    [string] $PreviewFolder
)
$ErrorActionPreference = 'Stop'
if (-not $IsWindows) { throw '请在 Windows 上用 PowerShell 7 运行。' }

$project = Join-Path $PSScriptRoot 'APlayer.Sync/APlayer.Sync.csproj'
$dist = Join-Path $PSScriptRoot 'dist'
$output = Join-Path $dist 'win-x64'
$exe = Join-Path $output 'APlayer.Sync.exe'
$archive = Join-Path $dist 'APlayer.Sync-win-x64.zip'

dotnet publish $project -c Release -r win-x64 --self-contained true -o $output --nologo `
    -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true `
    -p:EnableCompressionInSingleFile=true -p:DebugType=None
if ($LASTEXITCODE -ne 0) { throw '发布失败。' }

# Use the exact package versions resolved by the SDK on this machine.
$assets = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'APlayer.Sync/obj/project.assets.json') -Raw | ConvertFrom-Json -AsHashtable
$packages = @{}
foreach ($entry in $assets.project.frameworks.Values.downloadDependencies) {
    if ($entry.version -match '^\[([^,\]]+)') { $packages[$entry.name] = "$($entry.name)/$($Matches[1])" }
}
foreach ($entry in $assets.libraries.Keys) {
    if ($entry -like 'QRCoder/*') { $packages.QRCoder = $entry }
}
function Find-PackageNotice([string] $Name, [string] $File) {
    foreach ($root in $assets.packageFolders.Keys) {
        $path = Join-Path $root $packages[$Name] $File
        if (Test-Path -LiteralPath $path -PathType Leaf) { return $path }
    }
    throw "缺少发布依赖的授权文件 $Name/$File"
}

$copies = @{
    'README.md' = Join-Path $PSScriptRoot 'README.md'
    'PROTOCOL.md' = Join-Path $PSScriptRoot 'PROTOCOL.md'
    'licenses/TagLibSharp-LICENSE.txt' = Join-Path $PSScriptRoot 'licenses/TagLibSharp-LICENSE.txt'
    'licenses/QRCoder-LICENSE.txt' = Find-PackageNotice QRCoder LICENSE.txt
    'licenses/NET-LICENSE.txt' = Find-PackageNotice Microsoft.NETCore.App.Runtime.win-x64 LICENSE.TXT
    'licenses/NET-NOTICES.txt' = Find-PackageNotice Microsoft.NETCore.App.Runtime.win-x64 THIRD-PARTY-NOTICES.TXT
    'licenses/Desktop-LICENSE.txt' = Find-PackageNotice Microsoft.WindowsDesktop.App.Runtime.win-x64 LICENSE
    'licenses/AspNetCore-LICENSE.txt' = Find-PackageNotice Microsoft.AspNetCore.App.Runtime.win-x64 LICENSE.txt
    'licenses/AspNetCore-NOTICES.txt' = Find-PackageNotice Microsoft.AspNetCore.App.Runtime.win-x64 THIRD-PARTY-NOTICES.TXT
}
New-Item -ItemType Directory -Path (Join-Path $output 'licenses') -Force | Out-Null
foreach ($entry in $copies.GetEnumerator()) {
    Copy-Item -LiteralPath $entry.Value -Destination (Join-Path $output $entry.Key)
}

# Never include local shortcuts, credentials, extra files or build caches.
$files = @('APlayer.Sync.exe', 'TagLibSharp.dll') + @($copies.Keys | Sort-Object)
$pending = Join-Path $dist "APlayer.Sync-$([guid]::NewGuid().ToString('N')).zip"
$zip = [IO.Compression.ZipFile]::Open($pending, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($name in $files) {
        $path = Join-Path $output $name
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $path, $name, [IO.Compression.CompressionLevel]::Fastest) | Out-Null
    }
} finally { $zip.Dispose() }
[IO.File]::Move($pending, $archive, $true)
Get-FileHash -LiteralPath $archive -Algorithm SHA256

# The optional shortcut stays beside the package on this PC, never in the music directory.
if ($PreviewFolder) {
    $root = Get-Item -LiteralPath $PreviewFolder
    if (-not $root.PSIsContainer) { throw '预览目录必须是文件夹。' }
    $shell = New-Object -ComObject WScript.Shell
    $shortcut = $shell.CreateShortcut((Join-Path $dist '只读查看音乐备份.lnk'))
    $shortcut.TargetPath = $exe
    $shortcut.Arguments = '--library "' + $root.FullName + '" --read-only --port 0'
    $shortcut.WorkingDirectory = $output
    $shortcut.IconLocation = "$exe,0"
    $shortcut.Description = 'APlayer 曲库同步 · 本机只读预览'
    $shortcut.Save()
}
