# Samples memory every 20 s while the soak servers run; if free memory falls under 1.2 GB, stops
# the last-started server so the machine isn't run out of memory. Writes memwatch.log next to the run.
param([string]$Run)
$log = Join-Path $Run "memwatch.log"
Start-Sleep 15
while ($true) {
	$pids = Get-ChildItem $Run -Recurse -Filter pid.txt | ForEach-Object { [int](Get-Content $_.FullName -Raw) }
	$live = @($pids | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue })
	$os = Get-CimInstance Win32_OperatingSystem
	$free = $os.FreePhysicalMemory / 1MB
	$sizes = ($live | ForEach-Object { "{0}:{1:N0}MB" -f $_, ((Get-Process -Id $_).WorkingSet64 / 1MB) }) -join " "
	Add-Content $log ("{0} free {1:N1} GB; {2}" -f (Get-Date -Format HH:mm:ss), $free, $sizes)
	if ($live.Count -eq 0) { break }
	if ($free -lt 1.2) {
		$victim = $live[-1]
		Stop-Process -Id $victim -Force
		Add-Content $log ("{0} free memory under 1.2 GB: stopped {1}" -f (Get-Date -Format HH:mm:ss), $victim)
	}
	Start-Sleep 20
}
