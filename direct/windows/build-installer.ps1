param(
    [string]$Version = "0.4.3",
    [string]$Runtime = "win-x64"
)

$ErrorActionPreference = "Stop"
$ProjectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = Resolve-Path (Join-Path $ProjectDir "..\..")

Push-Location $RepoRoot
try {
    dotnet publish direct/windows -c Release -r $Runtime --self-contained true -p:BundleVbCable=true -p:Version=$Version
    if ($LASTEXITCODE -ne 0) { throw "dotnet publish failed." }

    $Iscc = Get-Command iscc -ErrorAction SilentlyContinue
    if (-not $Iscc) {
        $Candidates = @(
            "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
            "${env:ProgramFiles}\Inno Setup 6\ISCC.exe",
            "${env:LocalAppData}\Programs\Inno Setup 6\ISCC.exe"
        )
        $Found = $Candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
        if (-not $Found) {
            throw "Inno Setup 6 (ISCC.exe) not found. Install Inno Setup 6 to build the Windows installer."
        }
        $IsccPath = $Found
    } else {
        $IsccPath = $Iscc.Source
    }

    $PublishDir = Resolve-Path (Join-Path $ProjectDir "bin\Release\net10.0-windows10.0.20348.0\$Runtime\publish")
    $IssScript = Join-Path $ProjectDir "installer\MoonToneDirect.iss"
    & $IsccPath "/DAppVersion=$Version" "/DPublishDir=$PublishDir" $IssScript
    if ($LASTEXITCODE -ne 0) { throw "ISCC failed." }

    Write-Host "Installer created in $(Join-Path $ProjectDir 'bin\installer')"
} finally {
    Pop-Location
}
