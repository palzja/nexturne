$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$failures = [System.Collections.Generic.List[string]]::new()
$forbidden = '(?m)^\s*import\s+com\.nocturne\.music\.(?:core\.seal|feature\.(?:account\.nocturne|live|temu|social|update|seal))\b|^\s*import\s+com\.nocturne\.engine\.(?:api\.NocturneApi|temu)\b|\b(?:SealTask|ApiKeyInterceptor|NocturneApi|CrashSender|CrashHttp|CrashAdminData|PlaylistShareApi|PlaylistShareFlow|PlaylistShareJson|PlaylistShareLinks|PlaylistShareStore|rememberShared|HifiQuality|HifiEnabled)\b|https?://srv\.(?:auvalys|nocturne)\.id'
$stripComments = '(?s)/\*.*?\*/|(?m)^\s*//.*$'
foreach ($dir in @("$root\app\src\main", "$root\engine\src\main")) {
    Get-ChildItem $dir -Recurse -Filter '*.kt' | ForEach-Object {
        $code = [regex]::Replace([IO.File]::ReadAllText($_.FullName), $stripComments, '')
        if ($code -cmatch $forbidden) { $failures.Add("Removed server integration referenced in $($_.FullName)") }
    }
}

# Parse every resource and manifest, not just the edited files.
Get-ChildItem "$root\app\src" -Recurse -Filter '*.xml' | ForEach-Object {
    try { [xml][IO.File]::ReadAllText($_.FullName) | Out-Null }
    catch { $failures.Add("Invalid XML: $($_.FullName)") }
}

# Direct app string/plural references must still have a default definition after resource removal.
$defined = [System.Collections.Generic.HashSet[string]]::new()
Get-ChildItem "$root\app\src\main\res\values" -Filter '*.xml' | ForEach-Object {
    $xml = [xml][IO.File]::ReadAllText($_.FullName)
    foreach ($node in $xml.resources.ChildNodes) {
        if ($node.LocalName -in 'string', 'plurals' -and $node.name) {
            [void]$defined.Add("$($node.LocalName).$($node.name)")
        }
    }
}
$refs = [regex]'(?<![\w.])R\.(string|plurals)\.([A-Za-z0-9_]+)'
Get-ChildItem "$root\app\src" -Recurse -Filter '*.kt' | ForEach-Object {
    $code = [regex]::Replace([IO.File]::ReadAllText($_.FullName), $stripComments, '')
    foreach ($match in $refs.Matches($code)) {
        $key = "$($match.Groups[1].Value).$($match.Groups[2].Value)"
        if (-not $defined.Contains($key)) { $failures.Add("Missing $key in $($_.FullName)") }
    }
}
foreach ($file in @('app\build.gradle.kts', 'gradle.properties')) {
    if ([IO.File]::ReadAllText((Join-Path $root $file)) -match 'SealTask|SEAL_SALT|nocturneGoogleWebClientId|nocturneApiKey|nocturneSealSalt') {
        $failures.Add("Obsolete server build configuration in $file")
    }
}
$manifest = [IO.File]::ReadAllText("$root\app\src\main\AndroidManifest.xml")
if ($manifest -match 'REQUEST_INSTALL_PACKAGES|UPDATE_PACKAGES_WITHOUT_USER_ACTION|android:host="(?:temu|room|auth)"') {
    $failures.Add('Obsolete updater permission or upstream account/social deep link')
}
if ($failures.Count) {
    $failures | Sort-Object -Unique | Write-Output
    throw "$($failures.Count) static verification failures"
}
Write-Output 'PASS: no upstream server integration/config, XML parses, string/plural references resolve.'
Write-Output 'Static checks only; this does not compile Android or replace device testing.'
