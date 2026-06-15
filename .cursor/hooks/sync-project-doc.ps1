# Cursor afterFileEdit hook: sync 项目功能.md when app code changes.
$ErrorActionPreference = "SilentlyContinue"

$raw = [Console]::In.ReadToEnd()
if ([string]::IsNullOrWhiteSpace($raw)) { exit 0 }

try {
    $payload = $raw | ConvertFrom-Json
} catch {
    exit 0
}

$editedFile = $payload.file_path
if ([string]::IsNullOrWhiteSpace($editedFile)) { $editedFile = $payload.path }
if ([string]::IsNullOrWhiteSpace($editedFile)) { $editedFile = $payload.file }

if ([string]::IsNullOrWhiteSpace($editedFile)) { exit 0 }

$normalized = $editedFile -replace '\\', '/'

if ($normalized -match '项目功能\.md$') { exit 0 }
if ($normalized -match '^\.cursor/') { exit 0 }
if ($normalized -notmatch '^(app/|scripts/)') { exit 0 }

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
& powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $projectRoot "scripts\sync-project-doc.ps1") -EditedFile $editedFile -ProjectRoot $projectRoot | Out-Null
exit 0
