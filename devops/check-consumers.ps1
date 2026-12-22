<#
.SYNOPSIS
    Compiles the projects that use autoFrameX against the framework as it is now.

.DESCRIPTION
    Nothing else says when a framework change breaks a consuming project: the framework's own build does not
    compile them. This installs the framework into the local Maven repository and then runs "test-compile" for
    every consumer. It compiles a temporary copy of each consumer's pom.xml and src, so the projects themselves
    are never changed or cleaned, and it points the copy's autoFrameX dependencies at the current version even
    when the project pins an older release.

    A consumer is a folder next to this repository whose pom.xml depends on an autoFrameX module.

    Compiling is all this proves. It does not run the consumers' tests.

.PARAMETER Consumer
    Folders to check instead of the ones found next to this repository.

.PARAMETER SkipInstall
    Use the framework jars already in the local Maven repository.

.EXAMPLE
    .\devops\check-consumers.ps1

.EXAMPLE
    .\devops\check-consumers.ps1 -Consumer ..\Leaftaps -SkipInstall

.OUTPUTS
    Exit code 0 when every consumer compiles, 1 when one does not, 2 when there was nothing to check.
#>
[CmdletBinding()]
param(
    [string[]] $Consumer,
    [switch] $SkipInstall
)

$ErrorActionPreference = 'Stop'

$repo = Split-Path -Parent $PSScriptRoot
[xml] $parentPom = Get-Content -Raw -Encoding UTF8 (Join-Path $repo 'pom.xml')
$version = $parentPom.project.version
$groupId = $parentPom.project.groupId
$modules = @($parentPom.project.modules.module)

# The autoFrameX dependencies of a pom, wherever they are declared.
function Get-FrameworkDependency([xml] $pom) {
    $pom.SelectNodes("//*[local-name()='dependency'][*[local-name()='groupId']='$groupId']")
}

if (-not $Consumer) {
    $Consumer = @(Get-ChildItem -Directory (Split-Path -Parent $repo) |
        Where-Object { $_.FullName -ne $repo -and (Test-Path (Join-Path $_.FullName 'pom.xml')) } |
        Where-Object {
            [xml] $pom = Get-Content -Raw -Encoding UTF8 (Join-Path $_.FullName 'pom.xml')
            @(Get-FrameworkDependency $pom).Count -gt 0
        } |
        ForEach-Object { $_.FullName })
}
if (-not $Consumer) {
    Write-Host "No consumer projects found next to $repo"
    exit 2
}

$work = Join-Path ([IO.Path]::GetTempPath()) ('autoframex-consumers\' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force $work | Out-Null

if (-not $SkipInstall) {
    Write-Host "Installing autoFrameX $version ..."
    $log = Join-Path $work 'framework-install.log'
    & mvn -ntp -B -f (Join-Path $repo 'pom.xml') -l $log clean install -DskipTests
    if ($LASTEXITCODE -ne 0) {
        Write-Host "The framework itself does not build; see $log"
        exit 1
    }
}

$results = foreach ($path in $Consumer) {
    $source = (Resolve-Path $path).Path
    $name = Split-Path -Leaf $source
    $copy = Join-Path $work $name
    $log = Join-Path $work "$name.log"
    $status = 'FAIL'
    $detail = ''

    Write-Host "Compiling $name ..."
    try {
        New-Item -ItemType Directory -Force $copy | Out-Null
        [xml] $pom = Get-Content -Raw -Encoding UTF8 (Join-Path $source 'pom.xml')
        $dependencies = @(Get-FrameworkDependency $pom)

        # A module that no longer exists could still be resolved from an old jar in ~/.m2 and pass falsely.
        $unknown = @($dependencies | ForEach-Object { $_.artifactId } | Where-Object { $modules -notcontains $_ })
        if ($unknown) {
            $detail = "depends on autoFrameX modules that do not exist: $($unknown -join ', ')"
        } else {
            foreach ($dependency in $dependencies) {
                $node = $dependency.SelectSingleNode("*[local-name()='version']")
                if ($node) { $node.InnerText = $version }
            }
            $pom.Save((Join-Path $copy 'pom.xml'))
            if (Test-Path (Join-Path $source 'src')) {
                Copy-Item -Recurse (Join-Path $source 'src') (Join-Path $copy 'src')
            }

            & mvn -ntp -B -f (Join-Path $copy 'pom.xml') -l $log clean test-compile
            if ($LASTEXITCODE -eq 0) {
                $status = 'PASS'
                $sources = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $copy 'src') -ErrorAction SilentlyContinue).Count
                $detail = "$sources source file(s)"
            } else {
                $errors = @(Get-Content $log | Where-Object { $_ -match '^\[ERROR\]' } | Select-Object -First 5)
                $detail = "see $log`n    " + ($errors -join "`n    ")
            }
        }
    } finally {
        # The copy can hold the consumer's test settings, so it does not stay in the temp folder.
        if (Test-Path $copy) { Remove-Item -Recurse -Force $copy }
    }
    [pscustomobject] @{ Project = $name; Status = $status; Detail = $detail }
}

Write-Host ''
Write-Host "autoFrameX $version"
foreach ($result in $results) {
    Write-Host ("  {0}  {1}  {2}" -f $result.Status, $result.Project, $result.Detail)
}
Write-Host "Logs: $work"

if (@($results | Where-Object { $_.Status -ne 'PASS' })) { exit 1 }
exit 0
