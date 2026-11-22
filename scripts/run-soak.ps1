# Long runs in real worlds: several servers at once, each with its own normal seed, giving the bot
# one order after another from a list (see SoakRunner). Fast, but never ahead of chunk loading.
#   scripts\run-soak.ps1                                   1 server, a random seed, the water list
#   scripts\run-soak.ps1 -Instances 3                      3 servers, each its own random seed
#   scripts\run-soak.ps1 -Seeds 42,77 -Tasks my-list.txt   these seeds (to run a world again, or
#                                                          to compare before and after a change)
#   scripts\run-soak.ps1 -Wait                             wait for them all to finish
# Everything goes into soak\<name>\<n>-<seed>\ (the world, logs\, soak\report.md, soak\events.log,
# soak\captures\). Nothing else is touched. scripts\clean-soak.ps1 deletes it again.
param(
	[int]$Instances = 1,
	[long[]]$Seeds = @(),
	[string]$Tasks = "",
	[string]$Name = "",
	[string]$Memory = "3G",
	[switch]$Wait,
	# Normal speed throughout, to compare with a sped-up run of the same seed.
	[switch]$RealTime
)

$root = Split-Path -Parent $PSScriptRoot
if (-not $Tasks) { $Tasks = Join-Path $PSScriptRoot "soak-water.txt" }
$Tasks = (Resolve-Path $Tasks).Path
if (-not $Name) { $Name = Get-Date -Format "yyyyMMdd-HHmm" }
# A new world each time unless told: more worlds, more of what can go wrong. The seed is in the
# folder name and the report, so any of them can be run again with -Seeds.
if ($Seeds.Count -eq 0) {
	$rng = [System.Random]::new()
	$Seeds = 1..$Instances | ForEach-Object { [long]$rng.Next() * 65536 + $rng.Next(65536) }
}

# Build once; all servers run the same classes (they're only read).
& (Join-Path $root "gradlew.bat") -p $root soakLaunch --offline -q
if ($LASTEXITCODE -ne 0) { Write-Error "build failed"; exit 1 }
$java = (Get-Content (Join-Path $root "build\soak\java.txt") -Raw).Trim()
$argFile = Join-Path $root "build\soak\java-args.txt"

# A free port for each (other runs may be going: they'd fail to start on one in use).
function Get-FreePort([int]$from) {
	for ($port = $from; $port -lt $from + 200; $port++) {
		$l = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Any, $port)
		try { $l.Start(); $l.Stop(); return $port } catch { }
	}
	throw "no free port from $from"
}

$base = Join-Path $root "soak\$Name"
$nextPort = 25600
$procs = @()
for ($i = 0; $i -lt $Seeds.Count; $i++) {
	$seed = $Seeds[$i]
	$dir = Join-Path $base ("{0}-{1}" -f ($i + 1), $seed)
	New-Item -ItemType Directory -Force $dir | Out-Null
	$port = Get-FreePort $nextPort
	$nextPort = $port + 1
	Set-Content -Encoding ascii (Join-Path $dir "eula.txt") "eula=true"
	@"
online-mode=false
# No player joins: without this the server stops ticking after a minute (since 1.21).
pause-when-empty-seconds=0
level-name=world
level-seed=$seed
server-port=$port
spawn-protection=0
max-tick-time=-1
view-distance=8
simulation-distance=6
"@ | Set-Content -Encoding utf8 (Join-Path $dir "server.properties")
	Copy-Item $Tasks (Join-Path $dir "soak-tasks.txt")
	$env:HELPERBOT_SOAK = "1"
	if ($RealTime) { $env:HELPERBOT_SOAK_REALTIME = "1" } else { Remove-Item Env:HELPERBOT_SOAK_REALTIME -ErrorAction SilentlyContinue }
	Remove-Item Env:HELPERBOT_SCENARIOS -ErrorAction SilentlyContinue
	$p = Start-Process -FilePath $java -ArgumentList "-Xmx$Memory", "`"@$argFile`"", "nogui" -WorkingDirectory $dir `
		-RedirectStandardOutput (Join-Path $dir "console.log") -RedirectStandardError (Join-Path $dir "console-err.log") `
		-WindowStyle Hidden -PassThru
	Set-Content -Encoding ascii (Join-Path $dir "pid.txt") $p.Id
	Write-Output ("started {0}: seed {1}, pid {2}, {3}" -f ($i + 1), $seed, $p.Id, $dir)
	$procs += $p
}
Remove-Item Env:HELPERBOT_SOAK -ErrorAction SilentlyContinue
Remove-Item Env:HELPERBOT_SOAK_REALTIME -ErrorAction SilentlyContinue
# The memory guard, for as long as they run (see soak-memwatch.ps1): memwatch.log in the run's folder.
Start-Process -FilePath "powershell" -ArgumentList "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
	"`"$(Join-Path $PSScriptRoot 'soak-memwatch.ps1')`"", "-Run", "`"$base`"" -WindowStyle Hidden | Out-Null
Write-Output "memory guard: $base\memwatch.log (stops the last server if free memory falls under 1.2 GB)"
Write-Output "reports: $base\*\soak\report.md   (stop one: Stop-Process -Id <pid>)"
if ($Wait) { $procs | Wait-Process }
