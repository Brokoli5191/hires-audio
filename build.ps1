# Builds HiResAudio.apk without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner
# Runs in Windows PowerShell and in PowerShell 7 (Windows, Linux, macOS).
#
# Usage: build.ps1 [-Tools <folder>] [-VersionName 1.0] [-VersionCode 1]
# The tools folder contains:
#   jdk/<any>/              a JDK 17 or newer
#   bt/<any>/               Android SDK build-tools (aapt2, d8, zipalign, apksigner)
#   plat/<any>/android.jar  Android platform 36 or newer
#   shizuku/{api,provider,aidl,shared}/classes.jar  from the Shizuku API 13.1.5 AARs
#
# Signing key: signing/hiresbt.keystore (alias "hiresbt"). Its password comes from the
# SIGNING_PASSWORD environment variable or signing/password.txt. Without a keystore a new
# one is created. Keep it: updates must be signed with the same key.
param(
    [string]$Tools = (Join-Path $PSScriptRoot "tools"),
    [string]$VersionName = "1.0",
    [int]$VersionCode = 1
)

$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
$win = [IO.Path]::DirectorySeparatorChar -eq '\'
$exe = if ($win) { ".exe" } else { "" }
$bat = if ($win) { ".bat" } else { "" }
$sep = [IO.Path]::PathSeparator

function J([string]$base) {
    foreach ($part in $args) { $base = Join-Path $base $part }
    return $base
}

function First-Dir([string]$path) {
    # Also accepts symbolic links to folders (used by the GitHub Action)
    $d = Get-ChildItem $path -ErrorAction SilentlyContinue |
        Where-Object { Test-Path $_.FullName -PathType Container } | Select-Object -First 1
    if (-not $d) { throw "Missing tools folder: $path" }
    return $d.FullName
}

function Invoke-Step([string]$name, [string]$tool, [string[]]$arguments) {
    & $tool @arguments
    if ($LASTEXITCODE -ne 0) { throw "Step '$name' failed (code $LASTEXITCODE)" }
}

$jdk = First-Dir (J $Tools "jdk")
$env:JAVA_HOME = $jdk
$env:PATH = (J $jdk "bin") + $sep + $env:PATH
$bt = First-Dir (J $Tools "bt")
$androidJar = J (First-Dir (J $Tools "plat")) "android.jar"
$libs = @("api", "provider", "aidl", "shared") | ForEach-Object { J $Tools "shizuku" $_ "classes.jar" }
$out = J $root "build"

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force (J $out "gen"), (J $out "classes"), (J $out "dex") | Out-Null

Invoke-Step "aapt2 compile" (J $bt "aapt2$exe") @("compile", "--dir", (J $root "res"), "-o", (J $out "res.zip"))
Invoke-Step "aapt2 link" (J $bt "aapt2$exe") @("link", "-o", (J $out "app.unaligned.apk"), "-I", $androidJar,
    "--manifest", (J $root "AndroidManifest.xml"), "--java", (J $out "gen"),
    "--min-sdk-version", "33", "--target-sdk-version", "36",
    "--version-code", "$VersionCode", "--version-name", $VersionName, (J $out "res.zip"))

$sources = Get-ChildItem (J $root "src"), (J $out "gen") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
Invoke-Step "javac" (J $jdk "bin" "javac$exe") (@("-source", "8", "-target", "8", "-encoding", "UTF-8", "-Xlint:-options",
    "-bootclasspath", ($androidJar + $sep + (J $bt "core-lambda-stubs.jar")), "-cp", ($libs -join $sep),
    "-d", (J $out "classes")) + $sources)
Invoke-Step "jar" (J $jdk "bin" "jar$exe") @("cf", (J $out "classes.jar"), "-C", (J $out "classes"), ".")
Invoke-Step "d8" (J $bt "d8$bat") (@("--release", "--min-api", "33", "--lib", $androidJar,
    "--output", (J $out "dex"), (J $out "classes.jar")) + $libs)

# Add classes.dex to the APK (existing entries stay as they are)
foreach ($a in "System.IO.Compression", "System.IO.Compression.FileSystem", "System.IO.Compression.ZipFile") {
    try { Add-Type -AssemblyName $a -ErrorAction Stop } catch { }
}
$zip = [IO.Compression.ZipFile]::Open((J $out "app.unaligned.apk"), "Update")
[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (J $out "dex" "classes.dex"), "classes.dex") | Out-Null
$zip.Dispose()

Invoke-Step "zipalign" (J $bt "zipalign$exe") @("-p", "-f", "4", (J $out "app.unaligned.apk"), (J $out "app.aligned.apk"))

# Signing. The password is handed over in an environment variable, never on the command line.
$ks = J $root "signing" "hiresbt.keystore"
$pwFile = J $root "signing" "password.txt"
$pw = $env:SIGNING_PASSWORD
if (-not $pw -and (Test-Path $pwFile)) { $pw = (Get-Content $pwFile -Raw).Trim() }
if (-not (Test-Path $ks)) {
    New-Item -ItemType Directory -Force (J $root "signing") | Out-Null
    if (-not $pw) {
        $bytes = New-Object byte[] 24
        [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $pw = [Convert]::ToBase64String($bytes) -replace '[+/=]', 'x'
        [IO.File]::WriteAllText($pwFile, $pw)
    }
    $env:HIRESBT_KS_PASS = $pw
    Invoke-Step "keytool" (J $jdk "bin" "keytool$exe") @("-genkeypair", "-keystore", $ks,
        "-storepass:env", "HIRESBT_KS_PASS", "-keypass:env", "HIRESBT_KS_PASS", "-alias", "hiresbt",
        "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000", "-dname", "CN=Hi-Res Audio")
}
if (-not $pw) { throw "No signing password: set SIGNING_PASSWORD or put it into signing/password.txt" }
$env:HIRESBT_KS_PASS = $pw
$apk = J $root "HiResAudio.apk"
Invoke-Step "apksigner" (J $bt "apksigner$bat") @("sign", "--ks", $ks, "--ks-key-alias", "hiresbt",
    "--ks-pass", "env:HIRESBT_KS_PASS", "--key-pass", "env:HIRESBT_KS_PASS", "--out", $apk, (J $out "app.aligned.apk"))
Remove-Item Env:HIRESBT_KS_PASS

Write-Host "Done: $apk ($([math]::Round((Get-Item $apk).Length / 1KB)) KB, version $VersionName / $VersionCode)"
