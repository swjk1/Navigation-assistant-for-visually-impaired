# Runs the two model-guided baselines with real model calls, on this computer, where the API key is.
#
#   powershell -ExecutionPolicy Bypass -File D:\nav\projectx\run-live.ps1 pilot    2 trips per method
#   powershell -ExecutionPolicy Bypass -File D:\nav\projectx\run-live.ps1 dev      120 trips per method
#
# Needs Java (Android Studio's copy will do) and OPENAI_API_KEY set in Windows. The key is only read by the simulator, never printed or
# saved. Development buildings only: this script has no way to run the sealed ones.
# Every reply is saved, so a run that stops can be started again without paying for the same calls twice.
param(
    [Parameter(Mandatory = $true)][ValidateSet("pilot", "dev")][string]$Stage,
    [string]$Repo = "",
    [string]$Work = ""
)
$ErrorActionPreference = "Stop"
# Worked out here, not in the defaults above: Windows PowerShell 5 does not know the script's folder there yet.
if (-not $Repo) { $Repo = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path) }
if (-not $Work) { $Work = "$Repo-live" }

# A terminal opened before the key was set does not have it yet.
if (-not $env:OPENAI_API_KEY) { $env:OPENAI_API_KEY = [Environment]::GetEnvironmentVariable("OPENAI_API_KEY", "User") }
if (-not $env:OPENAI_API_KEY) { $env:OPENAI_API_KEY = [Environment]::GetEnvironmentVariable("OPENAI_API_KEY", "Machine") }
if (-not $env:OPENAI_API_KEY) { Write-Host "OPENAI_API_KEY is not set in Windows. Nothing was run."; exit 1 }

# Java: what the terminal knows, else the copy that comes with Android Studio, else an installed JDK.
if ($env:JAVA_HOME -and -not (Test-Path (Join-Path $env:JAVA_HOME "bin"))) { $env:JAVA_HOME = "" }
if (-not $env:JAVA_HOME -and -not (Get-Command java -ErrorAction SilentlyContinue)) {
    $places = "$env:ProgramFiles\Android\Android Studio\jbr", "$env:LOCALAPPDATA\Programs\Android Studio\jbr",
        "$env:ProgramFiles\Eclipse Adoptium\jdk-21*", "$env:ProgramFiles\Java\jdk-21*", "$env:ProgramFiles\Microsoft\jdk-21*"
    $found = $places | ForEach-Object { Get-Item $_ -ErrorAction SilentlyContinue } | Where-Object { Test-Path (Join-Path $_.FullName "bin\java.exe") } | Select-Object -First 1
    if (-not $found) { Write-Host "No Java was found. Install JDK 21 and run this again. Nothing was run."; exit 1 }
    $env:JAVA_HOME = $found.FullName
}
if ($env:JAVA_HOME) { Write-Host "Using Java from $env:JAVA_HOME" }

if ($Stage -eq "pilot") { $filter = "px-dev-sf-proc-floor-digit-1001"; $cap = "0.50"; $expected = "about 0.03" }
else { $filter = "px-dev-sf"; $cap = "5"; $expected = "about 1.35" }

Write-Host "Stage '$Stage': gpt-4.1-mini, expected cost $expected USD. It stops calling the model once total spending reaches $cap USD."
if ((Read-Host "Type yes to go ahead") -ne "yes") { Write-Host "Nothing was run."; exit 0 }

if (-not (Test-Path $Work)) { git clone --branch px/baselines $Repo $Work; if ($LASTEXITCODE -ne 0) { exit 1 } }
else { git -C $Work pull --ff-only; if ($LASTEXITCODE -ne 0) { Write-Host "Could not update $Work. Nothing was run."; exit 1 } }

$env:OPENAI_MODEL = "gpt-4.1-mini"
$env:OPENAI_PRICE_IN = "0.4"
$env:OPENAI_PRICE_OUT = "1.6"
$env:LLM_BUDGET_USD = $cap
$env:NAV_LLM_ALLOW = "1"
$env:NAV_LLM_DRY_RUN = "0"
$env:BENCH_THREADS = "4"

$sim = Join-Path $Work "my-app\navigation-sim"
$out = Join-Path $Repo "projectx\live"
New-Item -ItemType Directory -Force $out | Out-Null
Push-Location $sim
try {
    # Gradle writes notes to stderr; that is not a failure.
    $ErrorActionPreference = "Continue"
    foreach ($method in "fts", "rnav") {
        $name = "t2-live-$Stage-$method"
        Remove-Item "benchmarks\$name.json" -ErrorAction SilentlyContinue
        & .\gradlew.bat run --console=plain "--args=--benchmark --name $name --design robot-rig-chest-c1+$method --seeds 1 --filter $filter" 2>&1 |
            ForEach-Object { "$_" } | Tee-Object -FilePath (Join-Path $out "$name.log")
        if (Test-Path "benchmarks\$name.json") { Copy-Item "benchmarks\$name.json" $out -Force }
        else { Write-Host "The $method run did not finish. What it printed is in $out\$name.log"; exit 1 }
    }
    $cache = "benchmarks\llm-cache\openai-responses-gpt-4.1-mini"
    if (Test-Path $cache) { Compress-Archive -Path $cache -DestinationPath (Join-Path $out "replies.zip") -Force }
    Copy-Item "benchmarks\llm-cache\openai-spend.txt" $out -Force
} finally { Pop-Location }
Write-Host "Finished. Results are in $out"
