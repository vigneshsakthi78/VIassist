<#
.SYNOPSIS
  Import Vicky learning-notes into the API classpath.

.DESCRIPTION
  Copies day notes + indexes + roadmaps + revision summaries.
  Skips scratch, practice sets, problem banks, mocks, quizzes (keeps jar smaller).
  Runtime: SegmentIndex stays slim; day notes are loaded on demand for detailed answers.

.PARAMETER Source
  Root of learning-notes (folder that contains README.md and track dirs).

.EXAMPLE
  .\scripts\import-learning-notes.ps1 -Source "D:\vicky-learning-notes-2026-12-09\learning-notes"
#>
param(
    [Parameter(Mandatory = $true)]
    [string] $Source
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root "backend\src\main\resources\learning-notes"

if (-not (Test-Path $Source)) {
    throw "Source not found: $Source"
}

if (Test-Path $dest) {
    Remove-Item -Recurse -Force $dest
}
New-Item -ItemType Directory -Force -Path $dest | Out-Null

function Should-Copy([System.IO.FileInfo] $file, [string] $sourceRoot) {
    $rel = $file.FullName.Substring($sourceRoot.Length).TrimStart('\', '/')
    $lowerRel = $rel.ToLowerInvariant()
    $name = $file.Name.ToLowerInvariant()

    if ($lowerRel -match '(^|\\)scratch(\\|$)') { return $false }
    if ($name -match 'practice-problems' -or $name -match '-practice\.md$') { return $false }
    if ($lowerRel -match '(^|\\)problem-bank(\\|$)' -or $lowerRel -match '(^|\\)sql-problem-bank(\\|$)') { return $false }
    if ($name -match '^mock-\d' -or $name -match '^quiz-\d') { return $false }
    if ($file.Extension -ne '.md') { return $false }

    if ($name -in @('index.md', 'readme.md', 'our-roadmap.md', 'roadmap-coverage.md')) { return $true }
    if ($lowerRel -match '(^|\\)revision(\\|$)') { return $true }
    if ($name -match '^day-') { return $true }
    if ($name -match 'master-sheet|scenarios|flashcards|revision-plan|weak-spots|cheatsheet|cheat-sheet') { return $true }
    return $false
}

$sourceRoot = (Resolve-Path $Source).Path
$copied = 0
$bytes = 0L
Get-ChildItem -Path $sourceRoot -Recurse -File -Filter '*.md' | ForEach-Object {
    if (-not (Should-Copy $_ $sourceRoot)) { return }
    $rel = $_.FullName.Substring($sourceRoot.Length).TrimStart('\', '/')
    $target = Join-Path $dest $rel
    $parent = Split-Path $target -Parent
    if (-not (Test-Path $parent)) {
        New-Item -ItemType Directory -Force -Path $parent | Out-Null
    }
    Copy-Item -Force $_.FullName $target
    $copied++
    $bytes += $_.Length
}

Write-Host "Imported $copied markdown files ($([math]::Round($bytes/1MB, 1)) MB) [day notes + indexes; practice/banks skipped]"
Write-Host "Destination: $dest"
Write-Host "Day notes are served on-demand (not fully heap-indexed) so Render free tier stays up."
