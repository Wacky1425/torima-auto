param([string]$Serial, [switch]$InstallCodex, [switch]$BuildQa)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $repo
foreach ($tool in @('git', 'adb', 'python')) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "Missing $tool. Install it or add the existing executable to PATH, then rerun." }
}
$branch = (& git branch --show-current).Trim()
if ($LASTEXITCODE -ne 0 -or $branch -ne 'dev/torima') { throw 'Use a dedicated checkout on dev/torima.' }
if (-not $Serial) {
    $devices = @(& adb devices | Select-String '^([^\s]+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value })
    if ($devices.Count -ne 1) { throw 'Expected one authorized device. Rerun with -Serial using adb devices.' }
    $Serial = $devices[0]
}
$config = Join-Path $PSScriptRoot 'local.json'
if (Test-Path $config) {
    $old = Get-Content $config -Raw | ConvertFrom-Json
    if ($old.serial -ne $Serial) { throw 'Existing local.json selects a different device; review it before changing.' }
} else {
    @{serial=$Serial; scope='qa'; max_seconds=120; max_actions=30} | ConvertTo-Json | Set-Content $config -Encoding UTF8
}
& python (Join-Path $PSScriptRoot 'lab.py') doctor
if ($LASTEXITCODE -ne 0) { throw 'ADB preflight failed.' }
if ($BuildQa) {
    foreach ($name in @('JAVA_HOME','ANDROID_HOME','TORIMA_KEYSTORE','TORIMA_STORE_PASSWORD','TORIMA_KEY_ALIAS','TORIMA_KEY_PASSWORD','QA_VERSION_CODE')) {
        if (-not [Environment]::GetEnvironmentVariable($name)) { throw "Missing $name. No new signing key will be generated. Use CI QA update instead." }
    }
    & .\gradlew.bat :app:testQaUnitTest :app:testDebugUnitTest :app:assembleQa --no-daemon
    if ($LASTEXITCODE -ne 0) { throw 'QA build failed.' }
    & python (Join-Path $PSScriptRoot 'lab.py') install-local --apk (Join-Path $repo 'app\build\outputs\apk\qa\app-qa.apk') --build-tools (Join-Path $env:ANDROID_HOME 'build-tools\35.0.0')
    if ($LASTEXITCODE -ne 0) { throw 'Local QA signer/identity verification or installation failed.' }
}
if (-not (Get-Command codex -ErrorAction SilentlyContinue)) {
    if (-not $InstallCodex) { throw 'Codex missing. Rerun with -InstallCodex (requires npm), then sign in when prompted.' }
    if (-not (Get-Command npm.cmd -ErrorAction SilentlyContinue)) { throw 'Install Node.js LTS, then rerun with -InstallCodex.' }
    & npm.cmd install -g @openai/codex
    if ($LASTEXITCODE -ne 0) { throw 'Codex installation failed.' }
}
$prompt = Get-Content (Join-Path $PSScriptRoot 'AGENT_TASK.md') -Raw -Encoding UTF8
# Interactive local agent keeps normal sandbox/approval behavior. No bypass flags.
& codex $prompt
