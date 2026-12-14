# Hub Home OTA publish.
#   .\publish.ps1 -Notes "What changed"            build + sign into ota\ (local only)
#   .\publish.ps1 -Notes "What changed" -Push      ...then push to GitHub + create the release
#   -Full   force a full APK update even if only the UI changed
#
# Picks the update type automatically:
#   only src\assets\index.html changed since the last APK publish  -> UI-only update (~65 KB, no reinstall)
#   anything else changed                                          -> full APK update (bump versionCode first)
param(
    [Parameter(Mandatory=$true)][string]$Notes,
    [switch]$Push,
    [switch]$Full
)
$ErrorActionPreference = 'Stop'
$root  = $PSScriptRoot
$jdk   = 'C:\Program Files\OpenLogic\jre-17.0.7.7-hotspot\bin'
$keys  = (Resolve-Path "$PSScriptRoot\..\..").Path + '\tools\updatekey'
$ota   = Join-Path $root 'ota'
$state = Join-Path $ota 'state.json'
$utf8  = New-Object Text.UTF8Encoding $false
if (-not (Test-Path $ota)) { New-Item -ItemType Directory $ota | Out-Null }

function Get-Sha([string]$path) { (Get-FileHash $path -Algorithm SHA256).Hash.ToLower() }

# Fingerprint of everything that ends up in the APK except the UI page.
$srcRoot = Join-Path $root 'src'
$uiSrc   = Join-Path $srcRoot 'assets\index.html'
$parts = Get-ChildItem $srcRoot -Recurse -File | Where-Object { $_.FullName -ne $uiSrc } |
    Sort-Object FullName | ForEach-Object { $_.FullName.Substring($srcRoot.Length) + ':' + (Get-Sha $_.FullName) }
$parts += 'build.ps1:' + (Get-Sha (Join-Path $root 'build.ps1'))
$sha = [Security.Cryptography.SHA256]::Create()
$nativeHash = -join ($sha.ComputeHash($utf8.GetBytes(($parts -join "`n"))) | ForEach-Object { $_.ToString('x2') })

[xml]$m = Get-Content (Join-Path $srcRoot 'AndroidManifest.xml')
$code = [int]$m.manifest.versionCode
$name = [string]$m.manifest.versionName
$st = $null
if (Test-Path $state) { $st = Get-Content $state -Raw | ConvertFrom-Json }

$mode = 'apk'
if ($st -and -not $Full -and $st.nativeHash -eq $nativeHash -and [int]$st.versionCode -eq $code) { $mode = 'ui' }
if ($mode -eq 'apk' -and $st -and $code -le [int]$st.versionCode) {
    throw "App code changed: bump versionCode/versionName in src\AndroidManifest.xml (last published: $($st.versionCode))"
}

if ($mode -eq 'apk') {
    & (Join-Path $root 'build.ps1') | Out-Host
    $apkName = "HubHome-$code.apk"
    Get-ChildItem $ota -File | Where-Object { $_.Name -like 'HubHome-*.apk' -or $_.Name -like 'ui-*.html' } | Remove-Item
    Copy-Item (Join-Path $root 'build\HubHome.apk') (Join-Path $ota $apkName)
    $apk = Get-Item (Join-Path $ota $apkName)
    $st = [pscustomobject]@{ versionCode=$code; versionName=$name; nativeHash=$nativeHash; apk=$apkName
        sha256=(Get-Sha $apk.FullName); size=$apk.Length; notes=$Notes; uiRev=0 }
    $ui = $null
    $tag = "v$name"
} else {
    $rev = [int]$st.uiRev + 1
    $uiName = "ui-$code-r$rev.html"
    Get-ChildItem $ota -File | Where-Object { $_.Name -like 'ui-*.html' } | Remove-Item
    Copy-Item $uiSrc (Join-Path $ota $uiName)
    $uf = Get-Item (Join-Path $ota $uiName)
    $ui = [ordered]@{ forApk=$code; rev=$rev; file=$uiName; sha256=(Get-Sha $uf.FullName); size=$uf.Length; notes=$Notes }
    $st.uiRev = $rev
    $tag = "v$name-ui$rev"
}

# Same top-level shape as v1.6/1.7 used, so older installs can still read it.
$man = [ordered]@{ package='com.three.launcher'; versionCode=$st.versionCode; versionName=$st.versionName
    apk=$st.apk; sha256=$st.sha256; size=$st.size; notes=$st.notes }
if ($ui) { $man.ui = $ui }
$manifest = Join-Path $ota 'update.json'
[IO.File]::WriteAllText($manifest, ($man | ConvertTo-Json -Compress -Depth 5), $utf8)
[IO.File]::WriteAllText($state, ($st | ConvertTo-Json -Depth 5), $utf8)

& "$jdk\java.exe" "$keys\UpdSign.java" sign $keys $manifest
if ($LASTEXITCODE -ne 0) { throw 'signing failed' }
& "$jdk\java.exe" "$keys\UpdSign.java" verify $keys $manifest
if ($LASTEXITCODE -ne 0) { throw 'verify failed' }
if ($mode -eq 'apk') { Write-Host "Published FULL update v$name ($code): $($st.apk)" }
else { Write-Host "Published UI update r$($ui.rev) for v$name ($code): $($ui.file)" }

if (-not $Push) { Write-Host 'Local only (add -Push to send to GitHub).'; return }

# ---------------- GitHub ----------------
$env:Path = [Environment]::GetEnvironmentVariable('Path','Machine') + ';' + [Environment]::GetEnvironmentVariable('Path','User')
Push-Location $root
# git/gh print harmless warnings on stderr; PowerShell 5.1 would treat those as fatal under 'Stop'.
# Exit codes are checked explicitly below instead.
$ErrorActionPreference = 'Continue'
try {
    # Store every file byte-for-byte: a line-ending change would break update.json's signature.
    [IO.File]::WriteAllText((Join-Path $root '.gitattributes'), "* -text`n", $utf8)
    if (-not (Test-Path (Join-Path $root '.gitignore'))) {
        [IO.File]::WriteAllText((Join-Path $root '.gitignore'), "build/`n*.pk8`n*.jks`n*.keystore`n*.p12`n", $utf8)
    }
    if (-not (Test-Path (Join-Path $root '.git'))) {
        git init -b main | Out-Host
        git remote add origin https://github.com/blitzmayer2424/hub-home.git
    }
    git add -A 2>$null
    if ($LASTEXITCODE -ne 0) { throw 'git add failed' }
    # HARD GUARD: never let a private key leave this laptop.
    $privB64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $keys 'update_private.pk8')))
    foreach ($f in (git diff --cached --name-only)) {
        if ($f -match '\.(pk8|jks|keystore|p12)$' -or $f -match 'private') { git reset | Out-Null; throw "BLOCKED: $f looks like a key" }
        $fpath = Join-Path $root $f
        if (Test-Path $fpath) {
            $txt = [IO.File]::ReadAllText($fpath)
            if ($txt -match ('PRIVATE' + ' KEY-') -or $txt.Contains($privB64)) { git reset | Out-Null; throw "BLOCKED: $f contains key material" }
        }
    }
    # HARD GUARD 2: no private data in the public repo. The patterns live OUTSIDE the repo
    # (devtools\tools\private-patterns.txt) so the list itself never goes public. Missing list = blocked.
    $patFile = (Resolve-Path "$PSScriptRoot\..\..").Path + '\tools\private-patterns.txt'
    if (-not (Test-Path $patFile)) { git reset | Out-Null; throw "BLOCKED: $patFile is missing" }
    $pats = Get-Content $patFile | % { $_.Trim() } | ? { $_ -and -not $_.StartsWith('#') }
    $added = git diff --cached -U0 --no-color -- . ':(exclude)ota/*'   # ota/ = hashes, signatures and a copy of index.html (scanned via src/) | ? { $_.StartsWith('+') -and -not $_.StartsWith('+++') }
    foreach ($line in $added) {
        foreach ($p in $pats) {
            if ($line.IndexOf($p, [StringComparison]::OrdinalIgnoreCase) -ge 0) {
                git reset | Out-Null; throw "BLOCKED: private text '$p' in: $($line.Substring(0, [Math]::Min(120, $line.Length)))"
            }
        }
    }
    git commit -m "Release $tag" -m $Notes | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'git commit failed' }
    git push -u origin main
    if ($LASTEXITCODE -ne 0) { throw 'git push failed' }
    $assets = @((Join-Path $ota 'update.json'), (Join-Path $ota 'update.json.sig'), (Join-Path $ota $st.apk))
    if ($ui) { $assets += (Join-Path $ota $ui.file) }
    gh release create $tag @assets --title $tag --notes $Notes --latest
    if ($LASTEXITCODE -ne 0) { throw 'gh release failed' }
    Write-Host "Pushed $tag to GitHub."
} finally { Pop-Location }
