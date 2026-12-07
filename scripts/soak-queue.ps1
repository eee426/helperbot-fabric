# The queue of a soak run (started by run-soak.ps1, hidden; not meant to be run by hand): one
# server per job in jobs.txt, each in a new world of its own, at most -Parallel at once; when one
# ends the next starts. It also guards memory: no new server unless there's room for one, and if
# free memory falls under 1.2 GB the newest server is stopped. Everything it does goes to queue.log;
# the memory samples to memwatch.log.
param(
	[string]$Run,
	[string]$Java,
	[string]$ArgFile,
	[string]$Memory = "1800M",
	[int]$Parallel = 3,
	[switch]$RealTime
)

$queueLog = Join-Path $Run "queue.log"
$memLog = Join-Path $Run "memwatch.log"
function Write-Queue([string]$text) {
	Add-Content -Encoding ascii $queueLog ("{0} {1}" -f (Get-Date -Format "HH:mm:ss"), $text)
}
# Written as UTF-8 without a byte order mark: Java reads soak-tasks.txt and server.properties, and
# a mark in front of the first line made that line unreadable.
$utf8 = [System.Text.UTF8Encoding]::new($false)
function Set-Text([string]$path, [string]$text) { [System.IO.File]::WriteAllText($path, $text, $utf8) }

function Get-FreePort([int]$from) {
	for ($port = $from; $port -lt $from + 400; $port++) {
		$l = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Any, $port)
		try { $l.Start(); $l.Stop(); return $port } catch { }
	}
	throw "no free port from $from"
}
function Get-FreeGB { (Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB }

# A new server needs about its heap and a bit; don't start one without that free.
$needGB = 3.0
$floorGB = 1.2

$jobs = [System.Collections.Generic.Queue[string]]::new()
foreach ($line in [System.IO.File]::ReadAllLines((Join-Path $Run "jobs.txt"), $utf8)) {
	if ($line.Trim()) { $jobs.Enqueue($line) }
}
$total = $jobs.Count
Write-Queue "queue: $total jobs, at most $Parallel at once, -Xmx$Memory"
Set-Text (Join-Path $Run "queue-pid.txt") "$PID"

$env:HELPERBOT_SOAK = "1"
if ($RealTime) { $env:HELPERBOT_SOAK_REALTIME = "1" } else { Remove-Item Env:HELPERBOT_SOAK_REALTIME -ErrorAction SilentlyContinue }
Remove-Item Env:HELPERBOT_SCENARIOS -ErrorAction SilentlyContinue

$running = @{}   # pid -> folder name
$nextPort = 25600
$lastSample = [DateTime]::MinValue
while ($jobs.Count -gt 0 -or $running.Count -gt 0) {
	foreach ($id in @($running.Keys)) {
		if (-not (Get-Process -Id $id -ErrorAction SilentlyContinue)) {
			Write-Queue ("ended  {0} (pid {1})" -f $running[$id], $id)
			$running.Remove($id)
		}
	}
	$free = Get-FreeGB
	if ($free -lt $floorGB -and $running.Count -gt 0) {
		$newest = ($running.Keys | Sort-Object { (Get-Process -Id $_).StartTime } | Select-Object -Last 1)
		Stop-Process -Id $newest -Force
		Write-Queue ("STOPPED {0} (pid {1}): free memory {2:N1} GB, under {3} GB" -f $running[$newest], $newest, $free, $floorGB)
	}
	while ($jobs.Count -gt 0 -and $running.Count -lt $Parallel -and (Get-FreeGB) -ge $needGB) {
		$fields = $jobs.Dequeue().Split("|")
		$folder, $seed, $order = $fields[0], $fields[1], $fields[2]
		$dir = Join-Path $Run $folder
		New-Item -ItemType Directory -Force $dir | Out-Null
		$port = Get-FreePort $nextPort
		$nextPort = $port + 1
		Set-Text (Join-Path $dir "eula.txt") "eula=true`n"
		Set-Text (Join-Path $dir "server.properties") (@(
			"online-mode=false",
			"# No player joins: without this the server stops ticking after a minute (since 1.21).",
			"pause-when-empty-seconds=0",
			"level-name=world",
			"level-seed=$seed",
			"server-port=$port",
			"spawn-protection=0",
			"max-tick-time=-1",
			"view-distance=8",
			"simulation-distance=6"
		) -join "`n")
		Set-Text (Join-Path $dir "soak-tasks.txt") "$order`n"
		$p = Start-Process -FilePath $Java -ArgumentList "-Xmx$Memory", "`"@$ArgFile`"", "nogui" -WorkingDirectory $dir `
			-RedirectStandardOutput (Join-Path $dir "console.log") -RedirectStandardError (Join-Path $dir "console-err.log") `
			-WindowStyle Hidden -PassThru
		Set-Text (Join-Path $dir "pid.txt") "$($p.Id)"
		$running[$p.Id] = $folder
		Write-Queue ("start  {0} (pid {1}, port {2}); {3} left in the queue" -f $folder, $p.Id, $port, $jobs.Count)
	}
	if (((Get-Date) - $lastSample).TotalSeconds -ge 20) {
		$lastSample = Get-Date
		$sizes = ($running.Keys | ForEach-Object { "{0}:{1:N0}MB" -f $_, ((Get-Process -Id $_ -ErrorAction SilentlyContinue).WorkingSet64 / 1MB) }) -join " "
		Add-Content -Encoding ascii $memLog ("{0} free {1:N1} GB; {2}" -f (Get-Date -Format HH:mm:ss), $free, $sizes)
	}
	Start-Sleep -Seconds 3
}
Write-Queue "queue done: $total jobs"
