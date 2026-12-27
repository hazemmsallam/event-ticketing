# Local test releases only. Run under the same Windows user for subsequent releases.
param([switch]$Initialize)
$ErrorActionPreference='Stop'
$folder=Join-Path $env:LOCALAPPDATA 'TicketingViewerSigning'
$keyPath=Join-Path $folder 'test-key.dpapi'
$publicPath=Join-Path $folder 'public.json'
if ($Initialize) {
    if (Test-Path -LiteralPath $keyPath) {throw 'Key exists. Run without -Initialize.'}
    New-Item -ItemType Directory -Path $folder -Force | Out-Null
    $generated = & node -e "const pair=require('node:crypto').generateKeyPairSync('ed25519');process.stdout.write(pair.privateKey.export({type:'pkcs8',format:'der'}).toString('base64'))"
    if ($LASTEXITCODE -or !$generated) {throw 'Key generation failed'}
    try {
        $protected=ConvertTo-SecureString $generated -AsPlainText -Force | ConvertFrom-SecureString
        Set-Content -LiteralPath $keyPath -Value $protected -Encoding ascii -NoNewline
    } finally { $generated=$null }
}
if (!(Test-Path -LiteralPath $keyPath)) {throw 'Initialize the test signer first.'}
$secret=ConvertTo-SecureString (Get-Content -LiteralPath $keyPath -Raw)
try {
    $version=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $public=[System.Net.NetworkCredential]::new('', $secret).Password | & node (Join-Path $PSScriptRoot 'sign-mobile.cjs') $version
    if ($LASTEXITCODE -or !$public) {throw 'Signing failed'}
    [IO.File]::WriteAllText($publicPath,$public)
    Write-Output "Signed viewer $version. Flutter public settings in $publicPath"
} finally { $secret.Dispose() }
