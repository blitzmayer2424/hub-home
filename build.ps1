# Hub Home manual build: aapt2 -> javac -> d8 -> zipalign -> apksigner (AOSP platform test key)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$src  = Join-Path $root 'src'
$out  = Join-Path $root 'build'
$sdk  = (Resolve-Path "$PSScriptRoot\..\..").Path + '\android-sdk'
$bt   = Join-Path $sdk 'build-tools\34.0.0'
$jar  = Join-Path $sdk 'platforms\android-23\android.jar'
$jdk  = 'C:\Program Files\OpenLogic\jre-17.0.7.7-hotspot\bin'
$key  = (Resolve-Path "$PSScriptRoot\..\..").Path + '\tools\platformkey'

function Invoke-Tool { param($exe) $a = $args; & $exe @a; if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" } }

foreach ($d in 'classes','dex') { $p = Join-Path $out $d; if (Test-Path $p) { Remove-Item -Recurse -Force $p }; New-Item -ItemType Directory $p | Out-Null }
foreach ($f in 'res.zip','base.apk','unsigned.apk','aligned.apk','classes.jar','HubHome.apk','HubHome.apk.idsig') { $p = Join-Path $out $f; if (Test-Path $p) { Remove-Item -Force $p } }

Invoke-Tool "$bt\aapt2.exe" compile --dir "$src\res" -o "$out\res.zip"
Invoke-Tool "$bt\aapt2.exe" link -I $jar --manifest "$src\AndroidManifest.xml" -A "$src\assets" --min-sdk-version 23 --target-sdk-version 23 -o "$out\base.apk" "$out\res.zip"

$java = Get-ChildItem -Recurse "$src\java" -Filter *.java | ForEach-Object { $_.FullName }
Invoke-Tool "$jdk\javac.exe" -source 8 -target 8 -bootclasspath $jar -nowarn -d "$out\classes" @java
Invoke-Tool "$jdk\jar.exe" cf "$out\classes.jar" -C "$out\classes" .
Invoke-Tool "$jdk\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --min-api 23 --lib $jar --output "$out\dex" "$out\classes.jar"

Copy-Item "$out\base.apk" "$out\unsigned.apk"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$z = [System.IO.Compression.ZipFile]::Open("$out\unsigned.apk", 'Update')
[void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, "$out\dex\classes.dex", 'classes.dex')
$z.Dispose()

Invoke-Tool "$bt\zipalign.exe" -p -f 4 "$out\unsigned.apk" "$out\aligned.apk"
$env:PATH = "$jdk;$env:PATH"
Invoke-Tool "$bt\apksigner.bat" sign --key "$key\platform.pk8" --cert "$key\platform.x509.pem" --v1-signing-enabled true --v2-signing-enabled true --out "$out\HubHome.apk" "$out\aligned.apk"
Invoke-Tool "$bt\apksigner.bat" verify --print-certs "$out\HubHome.apk"
Get-Item "$out\HubHome.apk" | Select-Object Name, Length
