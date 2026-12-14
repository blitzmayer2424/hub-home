# Builds build\sim.html: the current src\assets\index.html running on a fake radio (radio-stub.js),
# with Cold boot / Car woke up / Reload page buttons and a health check (SIM.check()).
# Open the printed file in a browser. Also warns if the bridge gained methods the stub doesn't fake.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$page = [IO.File]::ReadAllText("$root\src\assets\index.html")
$stub = [IO.File]::ReadAllText("$PSScriptRoot\radio-stub.js")
$harness = [IO.File]::ReadAllText("$PSScriptRoot\sim-harness.html")
$man = [IO.File]::ReadAllText("$root\src\AndroidManifest.xml")
$ver = ([regex]::Match($man, 'versionName="([^"]+)"').Groups[1].Value) + ' (' + ([regex]::Match($man, 'versionCode="(\d+)"').Groups[1].Value) + ')'

# bridge methods vs stub
$bridge = [regex]::Matches([IO.File]::ReadAllText("$root\src\java\com\three\launcher\MainActivity.java"), '@JavascriptInterface\s+public\s+\w+\s+(\w+)\(') | ForEach-Object { $_.Groups[1].Value }
$missing = $bridge | Where-Object { $stub -notmatch ("\b" + $_ + ":") }
if ($missing) { Write-Warning ("radio-stub.js does not fake: " + ($missing -join ', ')) }

$base = 'file:///' + ("$root\src\assets\" -replace '\\', '/')
if (-not $page.Contains('<head>')) { throw 'index.html has no <head>' }
$page = $page.Replace('<head>', "<head>`n<base href=`"$base`">`n<script>`n$stub`n</script>")

function ConvertTo-JsString([string]$s) {
  $s = $s.Replace('\', '\\').Replace('"', '\"').Replace("`r", '\r').Replace("`n", '\n').Replace("`t", '\t')
  $u = [string][char]92 + 'u'   # backslash-u, built from char codes
  $s = $s.Replace([string][char]60, $u + '003c').Replace([string][char]0x2028, $u + '2028').Replace([string][char]0x2029, $u + '2029')
  '"' + $s + '"'
}
$out = $harness.Replace('/*PAGE*/', (ConvertTo-JsString $page)).Replace('/*VERSION*/', (ConvertTo-JsString $ver))
New-Item -ItemType Directory -Force "$root\build" | Out-Null
$dest = "$root\build\sim.html"
[IO.File]::WriteAllText($dest, $out, (New-Object Text.UTF8Encoding($false)))
"Radio sim for v$ver -> $dest"
