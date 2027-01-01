<#
Summarize CSVs from measure-editor.ps1. The main and attributed WebView PSS
are added within each sample before taking medians. Units are MiB and ms.
#>
param([Parameter(Mandatory)][string[]]$InputCsv)

$ErrorActionPreference = 'Stop'

function Get-EditorMedian([double[]]$Values) {
    if ($Values.Count -eq 0) { throw 'No samples' }
    [array]::Sort($Values)
    $mid = [int][Math]::Floor($Values.Count / 2)
    if ($Values.Count % 2) { return $Values[$mid] }
    return ($Values[$mid - 1] + $Values[$mid]) / 2
}

foreach ($file in $InputCsv) {
    $rows = @(Import-Csv -LiteralPath $file)
    if (!$rows.Count) { throw "No samples in $file" }
    $fields = @('ColdMs', 'FgPssKiB', 'BgPssKiB', 'FgRendererPssKiB', 'BgRendererPssKiB', 'FgWebViews', 'BgWebViews')
    $hasIdle = $rows[0].PSObject.Properties.Name -contains 'IdleCpuTicks'
    if ($hasIdle) {
        $fields += @('Api', 'IdleFromMs', 'IdleToMs', 'CpuTicksPerSecond', 'IdleCpuTicks')
    }
    foreach ($row in $rows) {
        foreach ($field in $fields) {
            if ($row.$field -notmatch '^\d+$') { throw "Invalid $field in $file" }
        }
        if ($hasIdle -and ([int]$row.CpuTicksPerSecond -le 0 -or [int]$row.IdleFromMs -ge [int]$row.IdleToMs)) {
            throw "Invalid idle interval or CPU unit in $file"
        }
    }
    foreach ($group in ($rows | Group-Object -Property Api,Version,Case)) {
        $samples = $group.Group
        $foreground = foreach ($s in $samples) { ([double]$s.FgPssKiB + [double]$s.FgRendererPssKiB) / 1024 }
        $background = foreach ($s in $samples) { ([double]$s.BgPssKiB + [double]$s.BgRendererPssKiB) / 1024 }
        $summary = [ordered]@{
            Api = $samples[0].Api
            Version = $samples[0].Version
            Case = $samples[0].Case
            Samples = $samples.Count
            ColdMs = Get-EditorMedian $samples.ColdMs
            ForegroundMiB = [Math]::Round((Get-EditorMedian $foreground), 2)
            BackgroundMiB = [Math]::Round((Get-EditorMedian $background), 2)
            BackgroundMainMiB = [Math]::Round((Get-EditorMedian $samples.BgPssKiB) / 1024, 2)
            BackgroundRendererMiB = [Math]::Round((Get-EditorMedian $samples.BgRendererPssKiB) / 1024, 2)
            ForegroundWebViews = ($samples.FgWebViews | Sort-Object -Unique) -join ','
            BackgroundWebViews = ($samples.BgWebViews | Sort-Object -Unique) -join ','
        }
        if ($hasIdle) {
            $cpu = foreach ($s in $samples) { 1000 * [double]$s.IdleCpuTicks / [double]$s.CpuTicksPerSecond }
            $duration = foreach ($s in $samples) { [int]$s.IdleToMs - [int]$s.IdleFromMs }
            $summary.IdleWindowMs = Get-EditorMedian $duration
            $summary.IdleCpuMs = Get-EditorMedian $cpu
            $summary.MaxIdleCpuMs = ($cpu | Measure-Object -Maximum).Maximum
            $summary.PositiveCpuSamples = @($cpu | Where-Object { $_ -gt 0 }).Count
        }
        [pscustomobject]$summary
    }
}
