# Hub Keyboard logic tests on the laptop (no radio). Exit 0 = KBD ALL PASS.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jdk  = 'C:\Program Files\OpenLogic\jre-17.0.7.7-hotspot\bin'
$out  = Join-Path $root 'build\kbdtest'
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory $out | Out-Null
& "$jdk\javac.exe" -encoding UTF-8 -d $out (Join-Path $root 'src\java\com\three\launcher\KeyLayout.java') (Join-Path $PSScriptRoot 'KbdTest.java')
if ($LASTEXITCODE -ne 0) { throw 'kbd test compile failed' }
& "$jdk\java.exe" -cp $out com.three.launcher.KbdTest
exit $LASTEXITCODE
