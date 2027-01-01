<#
On a disposable, read-only emulator with the release APK already installed, measure
process-cold startup and the cost of keeping a document in the background.
Only the test app on the named emulator is reset. Never point this at a real device.
#>
param(
    [Parameter(Mandatory)][ValidatePattern('^emulator-\d+$')][string]$Serial,
    [Parameter(Mandatory)][string]$OutputCsv,
    [Parameter(Mandatory)][switch]$ResetDisposableEmulatorApp,
    [ValidateRange(1, 20)][int]$Samples = 5,
    [ValidateSet('blank', 'split', 'editor')][string[]]$Cases = @('blank', 'split', 'editor')
)

$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$package = 'com.example.markdowneditor'
function Invoke-EmulatorShell {
    $output = & $adb -s $Serial shell @args
    if ($LASTEXITCODE) { throw "adb failed: $args" }
    return ($output -join "`n")
}

function Get-EditorProcessId {
    $appId = (Invoke-EmulatorShell pidof $package).Trim()
    if ($appId -notmatch '^\d+$') { throw 'Could not identify the application process' }
    return $appId
}

function Get-RendererIds {
    $services = Invoke-EmulatorShell dumpsys activity services $package
    $processes = [regex]::Matches($services, 'app=ProcessRecord\{\S+ (\d+):[^\s]+:sandboxed_process')
    $processes | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
}

function Get-MemorySample {
    $appId = Get-EditorProcessId
    $memory = Invoke-EmulatorShell dumpsys meminfo $appId
    if ($memory -notmatch 'TOTAL PSS:\s+(\d+)\s+TOTAL RSS:\s+(\d+)') { throw 'Missing application memory data' }
    $pss = [int]$Matches[1]
    $rss = [int]$Matches[2]
    if ($memory -notmatch 'WebViews:\s+(\d+)') { throw 'Missing WebView count' }
    $views = [int]$Matches[1]
    $rendererPss = 0
    $ids = @(Get-RendererIds)
    foreach ($rendererId in $ids) {
        # A direct process dump disrupted WebView 91 on the API 31 emulator.
        # --local reads the system's memory accounting without calling the renderer.
        $renderer = Invoke-EmulatorShell dumpsys meminfo --local -s $rendererId
        if ($renderer -notmatch 'TOTAL PSS:\s+(\d+)') { throw 'Missing renderer memory data' }
        $rendererPss += [int]$Matches[1]
    }
    return @{ Pss = $pss; Rss = $rss; WebViews = $views; Renderer = $rendererPss; AppId = $appId; RendererIds = $ids }
}

function Get-IdleCounters([string]$AppId) {
    if ((Get-EditorProcessId) -ne $AppId) { throw 'The app restarted during measurement' }
    $ids = @($AppId) + @(Get-RendererIds)
    $ticks = 0L
    foreach ($processId in $ids) {
        # After removing PID and command, user and system time are fields 12 and 13.
        $stat = Invoke-EmulatorShell cat "/proc/$processId/stat"
        $fields = ($stat -replace '^.*\) ', '') -split '\s+'
        if ($fields[11] -notmatch '^\d+$' -or $fields[12] -notmatch '^\d+$') { throw 'Missing CPU data' }
        $ticks += [long]$fields[11] + [long]$fields[12]
    }
    return @{ Processes = $ids -join ','; Ticks = $ticks }
}

function Get-EditorControls {
    $null = Invoke-EmulatorShell uiautomator dump /data/local/tmp/markdown-benchmark.xml
    $tree = [xml](Invoke-EmulatorShell cat /data/local/tmp/markdown-benchmark.xml)
    return $tree.SelectNodes("//node[@package='$package']")
}

function Invoke-ControlTap($Node) {
    if (!$Node -or $Node.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
        throw 'Expected editor control not found'
    }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
    $null = Invoke-EmulatorShell input tap $x $y
}

if (!$ResetDisposableEmulatorApp -or (Invoke-EmulatorShell getprop ro.kernel.qemu).Trim() -ne '1') {
    throw 'Requires a disposable Android emulator'
}
$version = [regex]::Match((Invoke-EmulatorShell dumpsys package $package), 'versionName=(\S+)').Groups[1].Value
if (!$version) { throw 'Install the release APK first' }
$api = (Invoke-EmulatorShell getprop ro.build.version.sdk).Trim()
$ticksPerSecond = [int](Invoke-EmulatorShell getconf CLK_TCK)
if ($ticksPerSecond -le 0) { throw 'Unknown CPU time unit' }
$results = @()
$csvOptions = if ($PSVersionTable.PSVersion.Major -lt 6) { @{ NoTypeInformation = $true } } else { @{} }
foreach ($case in $Cases) {
    foreach ($index in 1..$Samples) {
        if ((Invoke-EmulatorShell pm clear $package).Trim() -ne 'Success') { throw 'Reset failed' }
        $launch = Invoke-EmulatorShell am start -W -n "$package/.MainActivity"
        if ($launch -notmatch 'TotalTime:\s+(\d+)') { throw $launch }
        $time = [int]$Matches[1]
        Start-Sleep -Seconds 4
        if ($case -ne 'blank') {
            $controls = Get-EditorControls
            $label = if ($case -eq 'split') { '分屏' } else { '编辑' }
            $tab = $controls | Where-Object { $_.text -eq $label -or $_.'content-desc' -eq $label } | Select-Object -First 1
            if ($tab) { Invoke-ControlTap $tab }
            Start-Sleep -Milliseconds 500
            $field = Get-EditorControls | Where-Object { $_.class -eq 'android.widget.EditText' } | Select-Object -First 1
            Invoke-ControlTap $field
            Start-Sleep -Milliseconds 700
            $null = Invoke-EmulatorShell input text Markdown%seditor%ssample
            Start-Sleep -Milliseconds 500
            $field = Get-EditorControls | Where-Object { $_.class -eq 'android.widget.EditText' } | Select-Object -First 1
            if ($field.text -ne 'Markdown editor sample') { throw "Test input failed ($($field.text))" }
            Start-Sleep -Seconds 4
        }
        $fg = Get-MemorySample
        if ($case -eq 'split' -and $fg.WebViews -ne 1) { throw 'Expected a split preview' }
        if ($case -eq 'editor' -and $fg.WebViews -ne 0) { throw 'Expected editor only' }
        if ($fg.WebViews -gt 0 -and !$fg.Renderer) { throw 'No associated renderer found' }
        $null = Invoke-EmulatorShell input keyevent KEYCODE_HOME
        $watch = [Diagnostics.Stopwatch]::StartNew()
        Start-Sleep -Seconds 8
        $start = Get-IdleCounters $fg.AppId
        $from = $watch.ElapsedMilliseconds
        $remaining = 20000 - $from
        if ($remaining -gt 0) { Start-Sleep -Milliseconds $remaining }
        $end = Get-IdleCounters $fg.AppId
        $to = $watch.ElapsedMilliseconds
        if ($end.Processes -ne $start.Processes) { throw 'Background processes changed during CPU sampling' }
        $bg = Get-MemorySample
        if ($bg.AppId -ne $fg.AppId) { throw 'The app restarted during memory sampling' }
        if ($bg.WebViews -gt 0 -and !$bg.Renderer) { throw 'Missing background renderer' }
        $row = [pscustomobject]@{
            Version = $version; Case = $case; Sample = $index; ColdMs = $time
            FgPssKiB = $fg.Pss; FgRssKiB = $fg.Rss; FgWebViews = $fg.WebViews
            BgPssKiB = $bg.Pss; BgRssKiB = $bg.Rss; BgWebViews = $bg.WebViews
            FgRendererPssKiB = $fg.Renderer; BgRendererPssKiB = $bg.Renderer
            Api = $api; RendererSampling = 'local'
            IdleFromMs = $from; IdleToMs = $to; CpuTicksPerSecond = $ticksPerSecond
            IdleCpuTicks = $end.Ticks - $start.Ticks
        }
        $row
        $results += $row
        $results | Export-Csv @csvOptions -Encoding UTF8 -Path $OutputCsv
    }
}
