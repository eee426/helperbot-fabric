# Stops a soak run: its queue first (so nothing new starts), then every server still going.
#   scripts\stop-soak.ps1 -Name <run>
#   scripts\stop-soak.ps1 -All          every run under soak\
param([string]$Name = "", [switch]$All)

$soak = Join-Path (Split-Path -Parent $PSScriptRoot) "soak"
$runs = if ($All) { Get-ChildItem $soak -Directory } elseif ($Name) { @(Get-Item (Join-Path $soak $Name)) } else { Write-Output "give -Name <run> or -All"; exit 1 }
foreach ($run in $runs) {
	$files = @(Get-ChildItem $run.FullName -Filter queue-pid.txt) + @(Get-ChildItem $run.FullName -Recurse -Filter pid.txt)
	foreach ($f in $files) {
		$id = [int](Get-Content $f.FullName -Raw)
		if (Get-Process -Id $id -ErrorAction SilentlyContinue) {
			Stop-Process -Id $id -Force
			Write-Output "stopped $id ($($f.Directory.Name))"
		}
	}
}
