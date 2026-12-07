# First look at a soak run (see docs/SOAK_FOR_AI.md): for each server, its report as written, its
# events as written (all but the once-a-minute status lines, unless -Status), how often each line in
# scripts\soak-patterns.txt appears in its console.log, its error lines, and its captures.
# Nothing is merged, guessed or summed up: what's printed is what's in the files.
#   scripts\soak-check.ps1                  the newest run under soak\
#   scripts\soak-check.ps1 -Name glow8-x3   that run
#   scripts\soak-check.ps1 -Status          the status lines too (health, bag every game minute)
param([string]$Name = "", [switch]$Status)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
# The process a pid file names, if it's still the one written there: days later the number may
# belong to another program, so it counts only if it started before the file was written.
function Get-OurProcess([string]$pidFile) {
	$id = 0
	if (-not (Test-Path $pidFile) -or -not [int]::TryParse((Get-Content $pidFile -Raw).Trim(), [ref]$id)) { return $null }
	$p = Get-Process -Id $id -ErrorAction SilentlyContinue
	if ($p -and $p.StartTime -and $p.StartTime -le (Get-Item $pidFile).LastWriteTime.AddSeconds(10)) { return $p }
	return $null
}
$root = Split-Path -Parent $PSScriptRoot
$soak = Join-Path $root "soak"
if (-not (Test-Path $soak)) { Write-Output "no soak folder: nothing has been run"; exit 1 }
if (-not $Name) {
	$newest = Get-ChildItem $soak -Directory | Sort-Object LastWriteTime -Descending | Select-Object -First 1
	if (-not $newest) { Write-Output "no runs under $soak"; exit 1 }
	$Name = $newest.Name
}
$run = Join-Path $soak $Name
if (-not (Test-Path $run)) { Write-Output "no run called $Name under $soak"; exit 1 }

# The once-a-minute status lines start with this word.
$statusWord = "状态："
$patterns = Get-Content (Join-Path $PSScriptRoot "soak-patterns.txt") -Encoding UTF8 |
	Where-Object { $_.Trim() -and -not $_.StartsWith("#") }

Write-Output "run: $run"
foreach ($dir in Get-ChildItem $run -Directory | Sort-Object Name) {
	Write-Output ""
	Write-Output ("=" * 70)
	Write-Output "server: $($dir.Name)"
	$pidFile = Join-Path $dir.FullName "pid.txt"
	if (Test-Path $pidFile) {
		$p = Get-OurProcess $pidFile
		$state = if ($p) { "STILL RUNNING (pid $($p.Id))" } else { "stopped" }
		Write-Output "process: $state"
	}

	$report = Join-Path $dir.FullName "soak\report.md"
	Write-Output ""
	Write-Output "--- report.md (up to its event list)"
	if (Test-Path $report) {
		foreach ($line in Get-Content $report -Encoding UTF8) {
			if ($line.StartsWith("## ")) { break }
			if ($line.Trim()) { Write-Output $line }
		}
	} else { Write-Output "(no report.md yet)" }

	$events = Join-Path $dir.FullName "soak\events.log"
	Write-Output ""
	Write-Output ("--- events.log" + $(if ($Status) { "" } else { " (without the status lines; -Status for them)" }))
	if (Test-Path $events) {
		Get-Content $events -Encoding UTF8 | Where-Object { $Status -or -not $_.Contains($statusWord) }
	} else { Write-Output "(no events.log)" }

	$console = Join-Path $dir.FullName "console.log"
	Write-Output ""
	Write-Output "--- lines in console.log containing each pattern (scripts\soak-patterns.txt)"
	if (Test-Path $console) {
		$text = Get-Content $console -Encoding UTF8
		foreach ($p in $patterns) {
			$n = @($text | Where-Object { $_.Contains($p) }).Count
			Write-Output ("{0,6}  {1}" -f $n, $p)
		}
		$errors = @($text | Where-Object { $_.Contains("/ERROR]") -or $_.Contains("Exception") })
		if ($errors.Count -gt 0) {
			Write-Output ""
			Write-Output "--- first error lines (of $($errors.Count))"
			$errors | Select-Object -First 5
		}
	} else { Write-Output "(no console.log)" }
	$err = Join-Path $dir.FullName "console-err.log"
	if ((Test-Path $err) -and (Get-Item $err).Length -gt 0) {
		Write-Output ""
		Write-Output "--- console-err.log (not empty: first lines)"
		Get-Content $err -Encoding UTF8 -TotalCount 5
	}
	$crashes = Join-Path $dir.FullName "crash-reports"
	if (Test-Path $crashes) {
		Write-Output ""
		Write-Output "--- crash reports"
		Get-ChildItem $crashes | ForEach-Object { $_.FullName }
	}

	$captures = Join-Path $dir.FullName "soak\captures"
	Write-Output ""
	Write-Output "--- captures"
	$files = @(Get-ChildItem $captures -Filter *.txt -ErrorAction SilentlyContinue)
	if ($files.Count -eq 0) { Write-Output "(none)" }
	foreach ($f in $files) {
		$first = (Get-Content $f.FullName -Encoding UTF8 -TotalCount 4) -join " | "
		Write-Output "$($f.FullName)"
		Write-Output "    $first"
	}
}
$queueLog = Join-Path $run "queue.log"
if (Test-Path $queueLog) {
	Write-Output ""
	Write-Output ("=" * 70)
	$qpid = Join-Path $run "queue-pid.txt"
	if (Get-OurProcess $qpid) {
		Write-Output "queue: STILL RUNNING"
	}
	Write-Output "--- queue.log"
	Get-Content $queueLog
}
$memwatch = Join-Path $run "memwatch.log"
if (Test-Path $memwatch) {
	$lines = Get-Content $memwatch
	$low = $lines | Where-Object { $_ -match "free ([\d.]+) GB" } | ForEach-Object { [double]$Matches[1] } | Measure-Object -Minimum
	Write-Output ""
	Write-Output ("=" * 70)
	Write-Output ("memory (memwatch.log): lowest free {0} GB over {1} samples" -f $low.Minimum, $lines.Count)
	$lines | Where-Object { $_.Contains("stopped") }
}
