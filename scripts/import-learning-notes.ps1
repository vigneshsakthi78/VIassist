<#
.SYNOPSIS
  Import a Render-safe learning-notes pack into the API classpath.

.DESCRIPTION
  Copies only indexes, roadmaps, and revision summaries — not full day notes.
  Full day-note packs (~30MB+) OOM the free Render heap when building SegmentIndex.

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
    if ($name -match 'practice') { return $false }
    if ($lowerRel -match '(^|\\)problem-bank(\\|$)' -or $lowerRel -match '(^|\\)sql-problem-bank(\\|$)') { return $false }
    if ($name -match '^mock-\d' -or $name -match '^quiz-\d' -or $name -match '^day-') { return $false }
    if ($file.Extension -ne '.md') { return $false }

    if ($name -in @('index.md', 'readme.md', 'our-roadmap.md', 'roadmap-coverage.md')) { return $true }
    if ($lowerRel -match '(^|\\)revision(\\|$)') {
        if ($name -match 'master|revision-plan|flashcards|weak-spots|scenarios|cheatsheet|cheat-sheet') {
            return $true
        }
    }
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

Write-Host "Imported $copied markdown files ($([math]::Round($bytes/1MB, 2)) MB) [slim pack: indexes/roadmaps/revision only]"
Write-Host "Destination: $dest"
Write-Host "Next: rebuild/redeploy the API so SegmentIndex loads classpath:learning-notes/**"
