[CmdletBinding()]
param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$JdbcJar = $env:ORACLE_JDBC_JAR,
    [switch]$CompileOnly
)

$ErrorActionPreference = 'Stop'
$source = Join-Path $PSScriptRoot 'src\main\java'
$build = Join-Path $PSScriptRoot 'build\classes'
$javac = 'javac.exe'
$java = 'java.exe'

if ($JavaHome) {
    $javac = Join-Path $JavaHome 'bin\javac.exe'
    $java = Join-Path $JavaHome 'bin\java.exe'
}
if (-not (Get-Command $javac -ErrorAction SilentlyContinue)) {
    throw 'JDK 21 is required. Set JAVA_HOME or pass -JavaHome.'
}
if (-not $CompileOnly -and (-not $JdbcJar -or -not (Test-Path -LiteralPath $JdbcJar -PathType Leaf))) {
    throw 'Pass -JdbcJar or set ORACLE_JDBC_JAR to a local ojdbc11.jar.'
}

$javaFiles = @(Get-ChildItem -LiteralPath $source -Recurse -Filter '*.java' -File |
    ForEach-Object { $_.FullName })
New-Item -ItemType Directory -Path $build -Force | Out-Null
& $javac --release 21 -encoding UTF-8 -d $build @javaFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

if (-not $CompileOnly) {
    $absoluteJar = (Resolve-Path -LiteralPath $JdbcJar).Path
    & $java -cp "$build;$absoluteJar" kr.ac.termproject.equipment.Main
    exit $LASTEXITCODE
}
