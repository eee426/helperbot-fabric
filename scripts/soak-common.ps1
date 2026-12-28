# What the soak scripts ask alike, in one place: is this process ours, is a run or the scenes going.
# Loaded by them ( . (Join-Path $PSScriptRoot "soak-common.ps1") ), does nothing by itself.

# The process a pid file names, if it's still the one written there: days later the number may
# belong to another program, so it counts only if it started before the file was written.
function Get-OurProcess([string]$pidFile) {
	$id = 0
	if (-not (Test-Path $pidFile) -or -not [int]::TryParse((Get-Content $pidFile -Raw).Trim(), [ref]$id)) { return $null }
	$p = Get-Process -Id $id -ErrorAction SilentlyContinue
	if ($p -and $p.StartTime -and $p.StartTime -le (Get-Item $pidFile).LastWriteTime.AddSeconds(10)) { return $p }
	return $null
}

# A soak run (its folder) still going: its queue, or any of its servers.
function Test-RunGoing([string]$run) {
	if (Get-OurProcess (Join-Path $run "queue-pid.txt")) { return $true }
	foreach ($d in Get-ChildItem $run -Directory -ErrorAction SilentlyContinue) {
		if (Get-OurProcess (Join-Path $d.FullName "pid.txt")) { return $true }
	}
	return $false
}

# The names of the soak runs going now, the newest first.
function Get-RunsGoing {
	$soak = Join-Path (Split-Path -Parent $PSScriptRoot) "soak"
	if (-not (Test-Path $soak)) { return @() }
	return @(Get-ChildItem $soak -Directory | Sort-Object LastWriteTime -Descending | Where-Object { Test-RunGoing $_.FullName } | ForEach-Object { $_.Name })
}

# The test scenes (run-scenarios.ps1) going: their server keeps run\scenarios\session.lock locked.
function Test-ScenesGoing {
	$lock = Join-Path (Split-Path -Parent $PSScriptRoot) "run\scenarios\session.lock"
	if (-not (Test-Path $lock)) { return $false }
	try {
		$s = [System.IO.File]::Open($lock, 'Open', 'Read', 'ReadWrite')
		try { [void]$s.ReadByte() } finally { $s.Close() }
		return $false
	} catch { return $true }
}
