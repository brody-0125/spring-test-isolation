param(
    [string]$Version = $(Get-Content "$PSScriptRoot\..\gradle.properties" | Where-Object { $_ -match '^version=' } | ForEach-Object { $_.Split('=')[1] })
)
$ErrorActionPreference = 'Stop'
$root = Resolve-Path "$PSScriptRoot\.."
Push-Location $root
try {
    $repoArgs = @()
    if ($env:MAVEN_REPO_LOCAL) {
        New-Item -ItemType Directory -Force -Path $env:MAVEN_REPO_LOCAL | Out-Null
        $repoArgs += "-Dmaven.repo.local=$((Resolve-Path -LiteralPath $env:MAVEN_REPO_LOCAL).Path)"
    }
    $gradlew = if ($env:OS -eq 'Windows_NT') { './gradlew.bat' } else { './gradlew' }
    $publishArgs = $repoArgs + @(
        ':descriptor:publishToMavenLocal'
        ':runtime:publishToMavenLocal'
        ':maven-plugin:publishToMavenLocal'
        "-Pversion=$Version"
        '--no-daemon'
    )
    & $gradlew @publishArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Publishing Maven verification artifacts failed"
    }
    $evidence = Join-Path $root "build\evidence\verify-maven"
    New-Item -ItemType Directory -Force -Path $evidence | Out-Null
    $log = Join-Path $evidence "mvn-test.log"
    Push-Location (Join-Path $root "verification-maven")
    try {
        $testArgs = $repoArgs + @(
            '-q'
            "-Dspring-test-isolation.version=$Version"
            '-Dtest=MavenForkIsolationTestA,MavenForkIsolationTestB'
            '-DfailIfNoTests=true'
            'test'
        )
        mvn @testArgs *> $log
        if ($LASTEXITCODE -ne 0) {
            Get-Content $log
            throw "Maven verification failed (see $log)"
        }
        Write-Host "Maven verification PASS (log: $log)"
    } finally {
        Pop-Location
    }
} finally {
    Pop-Location
}
