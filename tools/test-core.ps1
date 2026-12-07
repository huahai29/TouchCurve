$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$tmp = Join-Path $env:TEMP ("touchcurve_test_" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tmp | Out-Null
try {
    $src = Join-Path $root "app\src\main\java\com\touchcurve\app"
    & javac --release 17 -Xlint:all -Werror -encoding UTF-8 -d $tmp `
        (Join-Path $src "Curve.java") `
        (Join-Path $src "ChartData.java") `
        (Join-Path $src "Oscillator.java") `
        (Join-Path $src "TurningFeedback.java") `
        (Join-Path $src "ChartContract.java") `
        (Join-Path $src "ChartEngine.java") `
        (Join-Path $src "ContractJson.java") `
        (Join-Path $src "LocalIntentParser.java") `
        (Join-Path $root "tools\test\CoreTests.java")
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java -cp $tmp com.touchcurve.app.CoreTests
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
}
