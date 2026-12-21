# Static pre-flight checks that don't need Gradle.
# Catches the classes of error that cost a full CI round:
#   - malformed XML under app/src/main/res
#   - the same resource name twice in one configuration (resource merger failure)
#   - R.* references in changed Kotlin files that no resource defines
#   - a Pref.*("key") added by a changed file that RestorableSettings neither allows nor never-restores
# Usage: powershell -NoProfile -File tools/preflight.ps1 [-All]
# Exit code 0 = clean, 1 = findings.

param([switch]$All)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$errors = New-Object System.Collections.Generic.List[string]

function Get-ChangedKotlin {
    $changed = @()
    # Git prints "LF will be replaced by CRLF" on stderr for a file that was written with LF, and PowerShell turns a
    # native command's stderr into a terminating error while $ErrorActionPreference is Stop. Run the two calls with it
    # relaxed and merge stderr in, so a warning can never abort the checks.
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $diff = & git diff --name-only HEAD -- '*.kt' 2>&1 | Where-Object { $_ -is [string] }
    $untracked = & git ls-files --others --exclude-standard -- '*.kt' 2>&1 | Where-Object { $_ -is [string] }
    $ErrorActionPreference = $prev
    if ($diff) { $changed += $diff }
    if ($untracked) { $changed += $untracked }
    return @($changed | Where-Object { $_ -and (Test-Path $_) } | ForEach-Object { (Resolve-Path $_).Path })
}

function Get-ResourceNodes($file) {
    $doc = [xml](Get-Content $file -Raw)
    foreach ($node in $doc.DocumentElement.ChildNodes) {
        if ($node.NodeType -ne 'Element') { continue }
        [pscustomobject]@{
            Type = $node.LocalName
            Name = ([System.Xml.XmlElement]$node).GetAttribute('name')
            Item = ([System.Xml.XmlElement]$node).GetAttribute('type')
            File = $file
        }
    }
}

# 1. Every XML under res/ parses.
Get-ChildItem 'app/src/main/res' -Recurse -Filter *.xml | ForEach-Object {
    try { [void][xml](Get-Content $_.FullName -Raw) }
    catch { $errors.Add("XML parse: $($_.FullName): $($_.Exception.Message)") }
}

$valueTypes = 'string', 'plurals', 'string-array', 'integer-array', 'array', 'color', 'dimen', 'style', 'integer', 'bool'

# 2. No duplicate resource name of the same type inside one values configuration.
Get-ChildItem 'app/src/main/res' -Directory | Where-Object Name -like 'values*' | ForEach-Object {
    $config = $_.Name
    $seen = @{}
    Get-ChildItem $_.FullName -Filter *.xml -Recurse | ForEach-Object {
        foreach ($res in Get-ResourceNodes $_.FullName) {
            $type = $res.Type
            if ($type -eq 'item' -and $res.Item) { $type = $res.Item }
            if ($valueTypes -notcontains $type -or -not $res.Name) { continue }
            $id = "$type/$($res.Name)"
            if ($seen.ContainsKey($id)) { $errors.Add("Duplicate resource in ${config}: $id (also in $($seen[$id]))") }
            else { $seen[$id] = $_.Name }
        }
    }
}

# 3. Resource names that exist (default values plus drawables/mipmaps).
$resNames = @{}
Get-ChildItem 'app/src/main/res' -Directory | Where-Object Name -like 'values*' | ForEach-Object {
    Get-ChildItem $_.FullName -Filter *.xml -Recurse | ForEach-Object {
        foreach ($res in Get-ResourceNodes $_.FullName) {
            $type = $res.Type
            if ($type -eq 'item' -and $res.Item) { $type = $res.Item }
            if ($valueTypes -notcontains $type -or -not $res.Name) { continue }
            $rType = if ($type -eq 'string-array' -or $type -eq 'integer-array') { 'array' } else { $type }
            $resNames["$rType/$($res.Name)"] = $true
        }
    }
}
Get-ChildItem 'app/src/main/res' -Directory | Where-Object Name -match '^(drawable|mipmap)' | ForEach-Object {
    $type = if ($_.Name -match '^mipmap') { 'mipmap' } else { 'drawable' }
    Get-ChildItem $_.FullName -File | ForEach-Object {
        $resNames["$type/$($_.BaseName -replace '\.9$', '')"] = $true
    }
}

$changed = if ($All) {
    @(Get-ChildItem 'app/src/main/kotlin' -Recurse -Filter *.kt | ForEach-Object { $_.FullName })
} else {
    Get-ChangedKotlin
}
if (-not $changed -or $changed.Count -eq 0) {
    Write-Host "preflight: clean (XML + resources; no changed Kotlin files)."
    exit 0
}

# 4. Every R.<type>.<name> used by a changed Kotlin file exists.
$refTypes = 'string', 'plurals', 'color', 'dimen', 'style', 'array', 'drawable', 'mipmap'
$refPattern = '(?<![\w$.])R\.(' + ($refTypes -join '|') + ')\.([A-Za-z0-9_]+)'
$checkedRefs = 0
foreach ($file in $changed) {
    $text = (Get-Content $file -Raw) -replace '(?s)/\*.*?\*/', '' -replace '(?m)//.*$', ''
    foreach ($m in [regex]::Matches($text, $refPattern)) {
        $checkedRefs++
        $id = "$($m.Groups[1].Value)/$($m.Groups[2].Value)"
        if (-not $resNames.ContainsKey($id)) { $errors.Add("Missing resource: $id (used in $file)") }
    }
}

# 5. Every Pref.*("key") in a changed file is listed in RestorableSettings.
$restorable = Get-Content 'app/src/main/kotlin/com/nocturne/music/feature/backup/RestorableSettings.kt' -Raw
$prefPattern = 'Pref\.(bool|int|long|float|string)\("([^"]+)"'
$prefKeys = @{}
foreach ($file in $changed) {
    $text = (Get-Content $file -Raw) -replace '(?s)/\*.*?\*/', '' -replace '(?m)//.*$', ''
    foreach ($m in [regex]::Matches($text, $prefPattern)) {
        $prefKeys[$m.Groups[2].Value] = $true
    }
}
foreach ($key in $prefKeys.Keys) {
    if ($restorable -notmatch ('"' + [regex]::Escape($key) + '"')) { $errors.Add("Pref key not in RestorableSettings: $key") }
}

if ($errors.Count -gt 0) {
    $errors | ForEach-Object { Write-Host "FAIL $_" }
    Write-Host ""
    Write-Host "$($errors.Count) finding(s)."
    exit 1
}

Write-Host "preflight: clean (XML, resources, $checkedRefs R refs, $($prefKeys.Count) pref keys in changed files)."
exit 0
