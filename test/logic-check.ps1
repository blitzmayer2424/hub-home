# ATOTO LogicService recovery decision tests on the laptop (no radio). Exit 0 = LOGIC ALL PASS.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jdk  = 'C:\Program Files\OpenLogic\jre-17.0.7.7-hotspot\bin'
$out  = Join-Path $root 'build\logictest'
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory $out | Out-Null
& "$jdk\javac.exe" -encoding UTF-8 -d $out (Join-Path $root 'src\java\com\three\launcher\LogicPolicy.java') (Join-Path $PSScriptRoot 'LogicTest.java')
if ($LASTEXITCODE -ne 0) { throw 'logic test compile failed' }
& "$jdk\java.exe" -cp $out com.three.launcher.LogicTest
exit $LASTEXITCODE
