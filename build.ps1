# Builds HiResAudio.apk without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner
# Usage: powershell -ExecutionPolicy Bypass -File build.ps1 [-Tools <folder>]
# The tools folder contains:
#   jdk\<any>\            a JDK 17 or newer
#   bt\<any>\             Android SDK build-tools (aapt2, d8, zipalign, apksigner)
#   plat\<any>\android.jar Android platform 36 or newer
#   shizuku\{api,provider,aidl,shared}\classes.jar  from the Shizuku API AARs (dev.rikka.shizuku)
param([string]$Tools = "$PSScriptRoot\tools")

$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
$jdk = (Get-ChildItem "$Tools\jdk" -Directory | Select-Object -First 1).FullName
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"
$bt = (Get-ChildItem "$Tools\bt" -Directory | Select-Object -First 1).FullName
$androidJar = (Get-ChildItem "$Tools\plat" -Directory | Select-Object -First 1).FullName + "\android.jar"
$libs = @("api", "provider", "aidl", "shared") | ForEach-Object { "$Tools\shizuku\$_\classes.jar" }
$out = "$root\build"

function Invoke-Step([string]$name, [string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "Step '$name' failed (code $LASTEXITCODE)" }
}

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\dex" | Out-Null

Invoke-Step "aapt2 compile" "$bt\aapt2.exe" @("compile", "--dir", "$root\res", "-o", "$out\res.zip")
Invoke-Step "aapt2 link" "$bt\aapt2.exe" @("link", "-o", "$out\app.unaligned.apk", "-I", $androidJar,
    "--manifest", "$root\AndroidManifest.xml", "--java", "$out\gen",
    "--min-sdk-version", "33", "--target-sdk-version", "36",
    "--version-code", "1", "--version-name", "1.0", "$out\res.zip")

$sources = Get-ChildItem "$root\src", "$out\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
Invoke-Step "javac" "$jdk\bin\javac.exe" (@("-source", "8", "-target", "8", "-encoding", "UTF-8", "-Xlint:-options",
    "-bootclasspath", "$androidJar;$bt\core-lambda-stubs.jar", "-cp", ($libs -join ";"), "-d", "$out\classes") + $sources)
Invoke-Step "jar" "$jdk\bin\jar.exe" @("cf", "$out\classes.jar", "-C", "$out\classes", ".")
Invoke-Step "d8" "$bt\d8.bat" (@("--release", "--min-api", "33", "--lib", $androidJar,
    "--output", "$out\dex", "$out\classes.jar") + $libs)

# Add classes.dex to the APK (existing entries stay as they are)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$out\app.unaligned.apk", "Update")
[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", "classes.dex") | Out-Null
$zip.Dispose()

Invoke-Step "zipalign" "$bt\zipalign.exe" @("-p", "-f", "4", "$out\app.unaligned.apk", "$out\app.aligned.apk")

# Signing key: created on the first build. Keep it, updates must be signed with the same key.
$ks = "$root\signing\hiresbt.keystore"
if (-not (Test-Path $ks)) {
    New-Item -ItemType Directory -Force "$root\signing" | Out-Null
    Invoke-Step "keytool" "$jdk\bin\keytool.exe" @("-genkeypair", "-keystore", $ks, "-storepass", "android",
        "-keypass", "android", "-alias", "hiresbt", "-keyalg", "RSA", "-keysize", "2048",
        "-validity", "10000", "-dname", "CN=Hi-Res Audio")
}
Invoke-Step "apksigner" "$bt\apksigner.bat" @("sign", "--ks", $ks, "--ks-pass", "pass:android",
    "--key-pass", "pass:android", "--out", "$root\HiResAudio.apk", "$out\app.aligned.apk")

Write-Host "Done: $root\HiResAudio.apk ($([math]::Round((Get-Item "$root\HiResAudio.apk").Length / 1KB)) KB)"
