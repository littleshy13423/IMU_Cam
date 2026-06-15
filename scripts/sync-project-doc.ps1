param(
    [string]$EditedFile = "",
    [string]$ProjectRoot = ""
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($ProjectRoot)) {
    $ProjectRoot = Split-Path -Parent $PSScriptRoot
}

$configPath = Join-Path $ProjectRoot "scripts\doc-sync-config.json"
$config = Get-Content -Path $configPath -Raw -Encoding UTF8 | ConvertFrom-Json

$docPath = Join-Path $ProjectRoot $config.docFileName
if (-not (Test-Path -LiteralPath $docPath)) {
    Write-Error "Missing project doc: $docPath"
}

$zoomSource = Join-Path $ProjectRoot "app\src\main\java\com\example\imu_cam\camera\CameraZoomLevels.kt"
$buildGradle = Join-Path $ProjectRoot "app\build.gradle.kts"
$sourceRoot = Join-Path $ProjectRoot "app\src\main\java\com\example\imu_cam"

function Replace-BetweenMarkers {
    param(
        [string]$Content,
        [string]$StartMarker,
        [string]$EndMarker,
        [string]$NewBody
    )
    $pattern = "(?s)($([regex]::Escape($StartMarker)))(.*?)$([regex]::Escape($EndMarker))"
    if ($Content -notmatch $pattern) {
        return $Content
    }
    return [regex]::Replace($Content, $pattern, "$StartMarker`r`n$NewBody`r`n$EndMarker", 1)
}

function Get-ZoomLevelsFromSource {
    param([string]$Path)
    if (-not (Test-Path $Path)) { return @("1", "2", "3", "5", "6", "7") }
    $text = Get-Content -Path $Path -Raw -Encoding UTF8
    if ($text -match 'DOC_SYNC:ZOOM_LEVELS=([0-9.,]+)') {
        return ($Matches[1] -split ',') | ForEach-Object { $_.Trim() }
    }
    if ($text -match 'listOf\(([^)]+)\)') {
        return ($Matches[1] -split ',') | ForEach-Object { ($_ -replace 'f', '').Trim() }
    }
    return @("1", "2", "3", "5", "6", "7")
}

function Get-VersionName {
    param([string]$Path)
    if (-not (Test-Path $Path)) { return "unknown" }
    $text = Get-Content -Path $Path -Raw -Encoding UTF8
    if ($text -match 'versionName\s*=\s*"([^"]+)"') {
        return $Matches[1]
    }
    return "unknown"
}

function Get-PurposeLabel {
    param(
        [string]$RelativePath,
        $Config
    )
    foreach ($entry in $Config.purposeByPattern) {
        if ($RelativePath -match $entry.pattern) {
            return $entry.label
        }
    }
    return $Config.defaultPurpose
}

function Get-ImplementationPaths {
    param(
        [string]$Root,
        $Config
    )
    if (-not (Test-Path $Root)) { return @() }
    $files = Get-ChildItem -Path $Root -Recurse -Filter *.kt | Sort-Object FullName
    $rows = @()
    foreach ($file in $files) {
        $relative = $file.FullName.Substring($Root.Length + 1) -replace '\\', '/'
        $fullRelative = "app/src/main/java/com/example/imu_cam/$relative"
        $purpose = Get-PurposeLabel -RelativePath $relative -Config $Config
        $rows += "| $purpose | ``$fullRelative`` |"
    }
    return $rows
}

$zoomLevels = Get-ZoomLevelsFromSource -Path $zoomSource
$zoomLabels = ($zoomLevels | ForEach-Object { "${_}x" }) -join ', '
$versionName = Get-VersionName -Path $buildGradle
$pathRows = Get-ImplementationPaths -Root $sourceRoot -Config $config

$zoomSection = $config.zoomSectionTemplate.Replace('{levels}', $zoomLabels)
$versionSection = $config.versionSectionTemplate.Replace('{version}', $versionName)
$pathsSection = ($pathRows | Select-Object -Unique) -join "`r`n"

$content = Get-Content -Path $docPath -Raw -Encoding UTF8
$updated = Replace-BetweenMarkers $content "<!-- DOC_SYNC:ZOOM -->" "<!-- /DOC_SYNC:ZOOM -->" $zoomSection
$updated = Replace-BetweenMarkers $updated "<!-- DOC_SYNC:PATHS -->" "<!-- /DOC_SYNC:PATHS -->" $pathsSection
$updated = Replace-BetweenMarkers $updated "<!-- DOC_SYNC:VERSION -->" "<!-- /DOC_SYNC:VERSION -->" $versionSection

if ($updated -ne $content) {
    [System.IO.File]::WriteAllText($docPath, $updated, [System.Text.UTF8Encoding]::new($false))
    Write-Output "synced"
} else {
    Write-Output "unchanged"
}
