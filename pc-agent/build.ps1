$ErrorActionPreference = "Stop"

$csc = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
if (-not (Test-Path $csc)) {
    throw "C# compiler not found at $csc"
}

$srcDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $srcDir
$outExe = Join-Path $rootDir "dist\RemoteLockerPC.exe"

New-Item -ItemType Directory -Force -Path (Split-Path -Parent $outExe) | Out-Null

$sources = @(
    "Models.cs",
    "Security.cs",
    "QrEncoder.cs",
    "InputBlocker.cs",
    "PinVerifyDialog.cs",
    "LockOverlayForm.cs",
    "DeskControlService.cs",
    "ClipboardAndDropService.cs",
    "ScreenService.cs",
    "NetworkService.cs",
    "DashboardForm.cs",
    "Program.cs"
) | ForEach-Object { Join-Path $srcDir $_ }

& $csc `
    /nologo `
    /target:winexe `
    /optimize+ `
    /platform:anycpu `
    /out:$outExe `
    /reference:System.dll `
    /reference:System.Core.dll `
    /reference:System.Drawing.dll `
    /reference:System.Windows.Forms.dll `
    /reference:System.Web.Extensions.dll `
    $sources

if ($LASTEXITCODE -ne 0) {
    throw "Compilation failed with exit code $LASTEXITCODE"
}

Write-Host "Built successfully: $outExe"
Get-Item $outExe | Select-Object Name, Length, LastWriteTime
