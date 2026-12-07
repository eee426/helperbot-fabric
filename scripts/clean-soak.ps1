# Deletes the long runs' folders (see run-soak.ps1): worlds, logs, reports, captures.
#   scripts\clean-soak.ps1              list them, with sizes, and delete nothing
#   scripts\clean-soak.ps1 -All         delete every run
#   scripts\clean-soak.ps1 -Name <run>  delete that run (a folder name under soak\)
# A capture worth keeping as a test scene goes to scenes\ first (see Arena#paste).
# Runs whose servers are still going are skipped.
param([string]$Name = "", [switch]$All)

$root = Split-Path -Parent $PSScriptRoot
# The process a pid file names, if it's still the one written there: days later the number may
# belong to another program, so it counts only if it started before the file was written.
function Get-OurProcess([string]$pidFile) {
	$id = 0
	if (-not (Test-Path $pidFile) -or -not [int]::TryParse((Get-Content $pidFile -Raw).Trim(), [ref]$id)) { return $null }
	$p = Get-Process -Id $id -ErrorAction SilentlyContinue
	if ($p -and $p.StartTime -and $p.StartTime -le (Get-Item $pidFile).LastWriteTime.AddSeconds(10)) { return $p }
	return $null
}
$soak = Join-Path $root "soak"
if (-not (Test-Path $soak)) { Write-Output "nothing to clean (no soak folder)"; exit 0 }
$runs = Get-ChildItem $soak -Directory
foreach ($run in $runs) {
	$mb = (Get-ChildItem $run.FullName -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum / 1MB
	$live = @(Get-ChildItem $run.FullName -Recurse -Filter *pid.txt -ErrorAction SilentlyContinue |
		Where-Object { Get-OurProcess $_.FullName }).Count
	$state = if ($live -gt 0) { "running ($live)" } else { "stopped" }
	Write-Output ("{0}  {1:N0} MB  {2}" -f $run.Name, $mb, $state)
	if (($All -or $run.Name -eq $Name) -and $live -eq 0) {
		Remove-Item -Recurse -Force $run.FullName
		Write-Output "  deleted"
	}
}
