$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$javaHome = $env:JAVA_HOME
if (-not $javaHome) {
    $javaCommand = Get-Command java.exe -ErrorAction Stop
    $javaHome = Split-Path -Parent (Split-Path -Parent $javaCommand.Source)
}
if (-not (Test-Path (Join-Path $javaHome 'bin\jlink.exe'))) { throw "JDK with jlink.exe not found: $javaHome" }
$gradleHome = Join-Path $root '.gradle-home'
$env:GRADLE_USER_HOME = $gradleHome
& (Join-Path $root 'gradlew.bat') ':desktop:installDist' '--no-daemon'
if ($LASTEXITCODE -ne 0) { throw 'Java bridge build failed.' }

$publish = Join-Path $PSScriptRoot 'publish'
$shellOut = Join-Path $PSScriptRoot '.shell-publish'
$runtime = Join-Path $publish 'runtime'
$bridge = Join-Path $publish 'bridge'
$lib = Join-Path $bridge 'lib'
Remove-Item $publish,$shellOut -Recurse -Force -ErrorAction SilentlyContinue
New-Item $lib -ItemType Directory -Force | Out-Null
& (Join-Path $javaHome 'bin\jlink.exe') '--add-modules' 'java.se' '--strip-debug' '--no-header-files' '--no-man-pages' '--output' $runtime
if ($LASTEXITCODE -ne 0) { throw 'Java runtime packaging failed.' }
Copy-Item (Join-Path $root 'desktop\build\install\desktop\lib\rawreader-desktop.jar') $bridge -Force
Get-ChildItem (Join-Path $root 'desktop\build\install\desktop\lib') -Filter '*.jar' | Where-Object Name -ne 'rawreader-desktop.jar' | Copy-Item -Destination $lib -Force
& 'dotnet' 'publish' (Join-Path $PSScriptRoot 'RawReader.Desktop.csproj') '-c' 'Release' '-r' 'win-x64' '--self-contained' 'true' '-o' $shellOut
if ($LASTEXITCODE -ne 0) { throw 'C# shell publish failed.' }
Copy-Item (Join-Path $shellOut '*') $publish -Recurse -Force
Remove-Item $shellOut -Recurse -Force
Write-Host "Published native C# shell and Java bridge to $publish"
