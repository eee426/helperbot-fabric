# Stops a soak run: its queue first (so nothing new starts), then every server still going.
#   scripts\stop-soak.ps1 -Name <run>
#   scripts\stop-soak.ps1 -All          every run under soak\
param([string]$Name = "", [switch]$All)

# The process a pid file names, if it's still the one written there: days later the number may
# belong to another program, so it counts only if it started before the file was written.
function Get-OurProcess([string]$pidFile) {
	$id = 0
	if (-not (Test-Path $pidFile) -or -not [int]::TryParse((Get-Content $pidFile -Raw).Trim(), [ref]$id)) { return $null }
	$p = Get-Process -Id $id -ErrorAction SilentlyContinue
	if ($p -and $p.StartTime -and $p.StartTime -le (Get-Item $pidFile).LastWriteTime.AddSeconds(10)) { return $p }
	return $null
}
$soak = Join-Path (Split-Path -Parent $PSScriptRoot) "soak"
$runs = if ($All) { Get-ChildItem $soak -Directory } elseif ($Name) { @(Get-Item (Join-Path $soak $Name)) } else { Write-Output "give -Name <run> or -All"; exit 1 }
foreach ($run in $runs) {
	$files = @(Get-ChildItem $run.FullName -Filter queue-pid.txt) + @(Get-ChildItem $run.FullName -Recurse -Filter pid.txt)
	foreach ($f in $files) {
		$p = Get-OurProcess $f.FullName
		if ($p) {
			Stop-Process -Id $p.Id -Force
			Write-Output "stopped $($p.Id) ($($f.Directory.Name))"
		}
	}
}
