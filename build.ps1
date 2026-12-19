param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$AndroidSdk = $env:ANDROID_HOME,
    [string]$Gradle,
    [string]$SigningDir = $env:LIANYOUSHU_SIGNING_DIR,
    [switch]$Offline,
    [string]$OutputApk
)

$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$build = (New-Item -ItemType Directory -Path (Join-Path $project '.build') -Force).FullName
if (!$JavaHome) {
    $localJdk = Get-ChildItem -LiteralPath (Join-Path $build 'jdk') -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\javac.exe') } |
        Select-Object -First 1
    $JavaHome = $localJdk.FullName
}
if (!$AndroidSdk) { $AndroidSdk = Join-Path $build 'sdk' }
if (!$JavaHome) { throw 'Set JAVA_HOME or pass -JavaHome with a JDK 17+ installation.' }
if (!$Gradle) { $Gradle = Join-Path $project 'gradlew.bat' }
if (!$SigningDir) { $SigningDir = Join-Path $env:LOCALAPPDATA 'LianYouShu\signing' }
$signing = (Get-Item -LiteralPath $SigningDir).FullName
if (($signing + '\').StartsWith($project + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Release signing material must be stored outside the project.'
}
$key = Join-Path $signing 'lianji.p12'
$passwordFile = Join-Path $signing 'password.txt'
foreach ($file in @($key, $passwordFile)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing release signing input: $file" }
}
$expected = 'e556a1b2c053aea4f1711067deee5f9466a1ec9c2fccf55d877e9d5db431aa41'
$androidJar = Join-Path $AndroidSdk 'platforms\android-35\android.jar'
if (!(Test-Path -LiteralPath $androidJar)) { throw 'Install the Android 35 platform into the SDK.' }
$tools = Join-Path $AndroidSdk 'build-tools\35.0.1'
if (!(Test-Path -LiteralPath $tools)) { $tools = Join-Path $AndroidSdk 'build-tools\android-15' }
if (!(Test-Path -LiteralPath $tools)) { throw 'Install Android build-tools 35.0.1 into the SDK.' }

function Invoke-BuildTool([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$(Split-Path -Leaf $Program) exited with code $LASTEXITCODE." }
}

$java = Join-Path $JavaHome 'bin\java.exe'
$zipalign = Join-Path $tools 'zipalign.exe'
$apksigner = Join-Path $tools 'lib\apksigner.jar'

$previousGradleHome = $env:GRADLE_USER_HOME
$previousJavaHome = $env:JAVA_HOME
$previousAndroidHome = $env:ANDROID_HOME
$previousSdkRoot = $env:ANDROID_SDK_ROOT
$work = (New-Item -ItemType Directory -Path (Join-Path $build ('apk-' + [Guid]::NewGuid().ToString('N')))).FullName
$unsigned = Join-Path $build 'gradle-app\outputs\apk\release\app-release-unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$signed = Join-Path $work 'signed.apk'
$target = if ($OutputApk) {
    $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
} else {
    Join-Path $project '练有数.apk'
}

try {
    $env:GRADLE_USER_HOME = Join-Path $build 'gradle-user'
    $env:JAVA_HOME = $JavaHome
    $env:ANDROID_HOME = $AndroidSdk
    $env:ANDROID_SDK_ROOT = $AndroidSdk
    $gradleArguments = @('--no-daemon','--gradle-user-home',(Join-Path $build 'gradle-user'),
        '--project-cache-dir',(Join-Path $build 'gradle-cache'),'-p',$project,':app:assembleRelease')
    if ($Offline) { $gradleArguments += '--offline' }
    Invoke-BuildTool $Gradle $gradleArguments

    $signingInput = $unsigned
    & $zipalign '-c' '-P' '16' '4' $unsigned
    if ($LASTEXITCODE -ne 0) {
        Invoke-BuildTool $zipalign @('-f','-P','16','4',$unsigned,$aligned)
        $signingInput = $aligned
    }

    Invoke-BuildTool $java @('-jar',$apksigner,'sign','--ks',$key,'--ks-key-alias','lianji',
        '--ks-pass',"file:$passwordFile",'--v4-signing-enabled','false','--out',$signed,$signingInput)
    $report = & $java -jar $apksigner verify --verbose --print-certs $signed
    if ($LASTEXITCODE -ne 0) { throw 'APK verification failed.' }
    $digests = @($report | Select-String '^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$')
    if ($digests.Count -ne 1 -or $digests[0].Matches[0].Groups[1].Value -ne $expected) {
        throw 'Release certificate mismatch. Output was not replaced.'
    }
    Write-Output "Verified release certificate SHA-256: $expected"
    Invoke-BuildTool $zipalign @('-c','-P','16','4',$signed)
    Copy-Item -LiteralPath $signed -Destination $target -Force
    Get-Item -LiteralPath $target | Select-Object FullName,Length
} finally {
    $env:GRADLE_USER_HOME = $previousGradleHome
    $env:JAVA_HOME = $previousJavaHome
    $env:ANDROID_HOME = $previousAndroidHome
    $env:ANDROID_SDK_ROOT = $previousSdkRoot
    $resolvedWork = (Resolve-Path -LiteralPath $work).Path
    if ($resolvedWork.StartsWith($build + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolvedWork -Recurse -Force
    }
}
