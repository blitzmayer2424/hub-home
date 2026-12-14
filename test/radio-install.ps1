# Installs the published Hub Home update on the radio through Hub's OWN updater (Settings >
# Updates > Check > Install now), so the real signed update path is what gets tested.
# Buttons are found by their text with uiautomator (no screenshots, no fixed tap spots) and the
# result is confirmed by reading Hub's "Installed: ..." line. Read-only apart from the taps.
#   .\test\radio-install.ps1            install whatever update Hub finds
#   .\test\radio-install.ps1 -Shot      also save a screenshot to build\radio.png at the end
param([switch]$Shot, [string]$Ip)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$adb  = Join-Path (Split-Path (Split-Path (Split-Path $root))) 'platform-tools\adb.exe'
$ipFile = Join-Path $root 'build\radio-ip.txt'          # build\ is git-ignored: the IP never goes public

function Test-Port($h) { $c = New-Object Net.Sockets.TcpClient; try { $c.ConnectAsync($h, 5555).Wait(800) } finally { $c.Close() } }

# 1. find the radio: given IP, last known IP, then any LAN host with ADB open
$cands = @()
if ($Ip) { $cands += $Ip }
if (Test-Path $ipFile) { $cands += (Get-Content $ipFile -Raw).Trim() }
$cands += (arp -a | Select-String '^\s+(10\.|192\.168\.)(\S+)\s+([0-9a-f-]{17})\s+dynamic' |
           % { ($_.Line.Trim() -split '\s+')[0] })
$dev = $null
foreach ($h in ($cands | Select-Object -Unique)) {
    if (-not (Test-Port $h)) { continue }
    & $adb connect "${h}:5555" | Out-Null
    $model = (& $adb -s "${h}:5555" shell getprop ro.product.model 2>$null | Out-String).Trim()
    if ($model -match 'A6') { $dev = "${h}:5555"; Set-Content $ipFile $h; break }
}
if (-not $dev) { throw 'Radio not found (is ADB Switch on and the radio on Wi-Fi?)' }
Write-Host "Radio: $dev"
function Sh([string]$c) { (& $adb -s $dev shell $c 2>$null | Out-String) }

# 2. uiautomator helpers: every node with text, as {text,id,x,y}
function Get-Ui {
    $x = Sh 'uiautomator dump /sdcard/hubui.xml >/dev/null 2>&1; cat /sdcard/hubui.xml; rm /sdcard/hubui.xml'
    foreach ($n in ($x -split '<node')) {
        if ($n -match 'text="([^"]*)"' ) { $t = $matches[1] } else { continue }
        $id = if ($n -match 'resource-id="([^"]*)"') { $matches[1] } else { '' }
        if ($n -match 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"') {
            [pscustomobject]@{ text = $t; id = $id
                x = [int](([int]$matches[1] + [int]$matches[3]) / 2); y = [int](([int]$matches[2] + [int]$matches[4]) / 2) }
        }
    }
}
function Find-Node($pattern, [int]$secs = 10) {
    $end = (Get-Date).AddSeconds($secs)
    do { $n = Get-Ui | ? { $_.text -match $pattern -or $_.id -match $pattern } | Select -First 1
         if ($n) { return $n }; Start-Sleep -Milliseconds 700 } while ((Get-Date) -lt $end)
    $null
}
function Tap($n) { Sh "input tap $($n.x) $($n.y)" | Out-Null }
function Open-Updates {
    Sh 'input keyevent 3' | Out-Null; Start-Sleep 2
    if (-not (Find-Node '^updVer$' 2)) {
        $g = Find-Node '^gear$' 4                           # the settings gear (found by its page id)
        if ($g) { Tap $g } else { Sh 'input tap 962 58' | Out-Null }
        $u = Find-Node '^Updates$' 8; if (-not $u) { throw 'Settings did not open' }
        Tap $u
    }
    Find-Node '^updVer$' 8
}

# 3. check, install, confirm
$before = Open-Updates; if (-not $before) { throw 'Updates tab not found' }
Write-Host "Before: $($before.text)"
Tap (Find-Node '^Check for updates$' 5)
$inst = Find-Node '^Install now$' 25
if (-not $inst) { Write-Host 'No update offered (already current?)'; Sh 'input keyevent 3' | Out-Null; exit 0 }
Tap $inst
Write-Host 'Installing...'
$deadline = (Get-Date).AddSeconds(120); $after = $null
do {
    Start-Sleep 4
    try { $a = Open-Updates; if ($a -and $a.text -ne $before.text) { $after = $a } } catch {}
} while (-not $after -and (Get-Date) -lt $deadline)
Sh 'input keyevent 3' | Out-Null
if ($Shot) {
    Sh 'screencap -p /sdcard/hubshot.png' | Out-Null
    & $adb -s $dev pull /sdcard/hubshot.png (Join-Path $root 'build\radio.png') 2>$null | Out-Null
    Sh 'rm /sdcard/hubshot.png' | Out-Null
}
if ($after) { Write-Host "OK  After: $($after.text)"; exit 0 }
Write-Host 'FAIL: version text did not change within 2 minutes'; exit 1
