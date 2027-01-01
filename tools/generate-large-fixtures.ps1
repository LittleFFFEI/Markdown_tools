param(
    [string]$OutputDirectory = (Join-Path $PSScriptRoot "..\test-fixtures\generated")
)

$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$paragraph = @'
## 性能段落

中文内容与公式：$A x = \lambda x$。

| 方法 | 复杂度 |
| --- | --- |
| CG | \(O(n)\) |

'@
$paragraph = $paragraph.Replace("`r`n", "`n")
$paragraphByteCount = [System.Text.Encoding]::UTF8.GetByteCount($paragraph)

foreach ($target in 100KB, 1MB) {
    $name = if ($target -eq 100KB) { "large-100kb.md" } else { "large-1mb.md" }
    $builder = [System.Text.StringBuilder]::new()
    $byteCount = 0
    while ($byteCount -lt $target) {
        [void]$builder.Append($paragraph)
        $byteCount += $paragraphByteCount
    }
    [System.IO.File]::WriteAllText(
        (Join-Path $OutputDirectory $name),
        $builder.ToString(),
        [System.Text.UTF8Encoding]::new($false)
    )
}

Get-ChildItem -LiteralPath $OutputDirectory | Select-Object Name, Length
