# Run every automated check that the repository currently supports.
# Usage: .\scripts\check-all.ps1
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$failed = @()

function Find-Jdk([string]$major) {
    $roots = @("C:\Program Files\Microsoft", "C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium")
    foreach ($r in $roots) {
        if (-not (Test-Path $r)) { continue }
        $hit = Get-ChildItem $r -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match "^jdk-$major" -or $_.Name -match "^jdk$major" } |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($hit) { return $hit.FullName }
    }
    throw "JDK $major not found."
}

function Find-Maven {
    if ($env:MAVEN_HOME) {
        $c = Join-Path $env:MAVEN_HOME "bin\mvn.cmd"
        if (Test-Path $c) { return $c }
    }
    $c = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($c) { return $c.Source }
    $c = "D:\Tools\apache-maven-3.9.11\bin\mvn.cmd"
    if (Test-Path $c) { return $c }
    throw "Maven not found. Set MAVEN_HOME."
}

Write-Host "== Android unit tests =="
$env:JAVA_HOME = Find-Jdk 17
& .\gradlew.bat --no-daemon :app:testDebugUnitTest
if ($LASTEXITCODE -ne 0) { $failed += "Android unit tests" }
else {
    Get-ChildItem app\build\test-results\testDebugUnitTest\*.xml -ErrorAction SilentlyContinue | ForEach-Object {
        $x = [xml](Get-Content $_.FullName)
        Write-Host ("  {0}: tests={1} failures={2} errors={3}" -f $x.testsuite.name, $x.testsuite.tests, $x.testsuite.failures, $x.testsuite.errors)
    }
}

Write-Host "== Backend tests =="
$env:JAVA_HOME = Find-Jdk 21
& (Find-Maven) -f backend\pom.xml -q verify
if ($LASTEXITCODE -ne 0) { $failed += "Backend tests" }
else {
    Get-ChildItem backend\target\surefire-reports\*.txt -ErrorAction SilentlyContinue | ForEach-Object {
        (Select-String -Path $_.FullName -Pattern 'Tests run').Line.Trim() | ForEach-Object { Write-Host "  $_" }
    }
}

Write-Host "== Geoprocessing tests =="
python -m unittest discover -s geo
if ($LASTEXITCODE -ne 0) { $failed += "Geoprocessing tests" }

Write-Host "== Bundled package self-check =="
python geo\verify_region.py app\src\main\assets\pilot
if ($LASTEXITCODE -ne 0) { $failed += "Package self-check" }

Write-Host ""
if ($failed.Count -eq 0) { Write-Host "All automated checks passed." }
else { Write-Host ("Failed: " + ($failed -join ", ")); exit 1 }
