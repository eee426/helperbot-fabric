# Long runs in real worlds (see docs/tests/SOAK.md, docs/tests/SOAK_FOR_AI.md): every order in the list is a
# job of its own, in a new world, from nothing; at most -Parallel servers run at once, and as one
# ends the next job starts (soak-queue.ps1 does that, hidden, and guards memory). Fast, but never
# ahead of chunk loading (see SoakRunner).
#   scripts\run-soak.ps1                                    the water list, a random seed per job
#   scripts\run-soak.ps1 -Tasks my-list.txt -PerItem 3      each order in 3 different worlds
#   scripts\run-soak.ps1 -Seeds 42,77                       these seeds, in turn, job after job (to run
#                                                           a world again, or compare before and after)
#   scripts\run-soak.ps1 -Wait                              return only when the whole queue is done
# Everything goes into soak\<name>\: one folder per job, <n>-<item>-<seed>\ (the world, logs\,
# soak\report.md, soak\events.log, soak\captures\), and queue.log, memwatch.log. Nothing else is
# touched. scripts\soak-check.ps1 shows the results, scripts\clean-soak.ps1 deletes them.
param(
	[string]$Tasks = "",
	[string]$Name = "",
	[int]$Parallel = 3,
	[int]$PerItem = 1,
	[long[]]$Seeds = @(),
	[string]$Memory = "1800M",
	[switch]$Wait,
	# Normal speed throughout, to compare with a sped-up run of the same seed.
	[switch]$RealTime
)

$root = Split-Path -Parent $PSScriptRoot
if (-not $Tasks) { $Tasks = Join-Path $PSScriptRoot "soak-water.txt" }
$Tasks = (Resolve-Path $Tasks).Path
if (-not $Name) { $Name = Get-Date -Format "yyyyMMdd-HHmm" }
$base = Join-Path $root "soak\$Name"
if (Test-Path $base) { Write-Error "soak\$Name is there already: pick another -Name, or clean it first"; exit 1 }

# Build once; all servers run the same classes, only read: so not while another run or the scenes are going, reading them.
. (Join-Path $PSScriptRoot "soak-common.ps1")
$busy = @(Get-RunsGoing)
if ($busy.Count) { Write-Error "soak run $($busy -join ', ') is still going, and building again would upset it: wait, or stop it first (stop-soak.ps1)"; exit 1 }
if (Test-ScenesGoing) { Write-Error "the test scenes are going, and building again would upset them: wait for them"; exit 1 }
& (Join-Path $root "gradlew.bat") -p $root soakLaunch --offline -q
if ($LASTEXITCODE -ne 0) { Write-Error "build failed"; exit 1 }
$java = (Get-Content (Join-Path $root "build\soak\java.txt") -Raw).Trim()
$argFile = Join-Path $root "build\soak\java-args.txt"

# The jobs: each order PerItem times, each with its own seed. A new world each time unless told:
# more worlds, more of what can go wrong. The seed is in the folder name and the report, so any of
# them can be run again with -Seeds.
$utf8 = [System.Text.UTF8Encoding]::new($false)
$orders = [System.IO.File]::ReadAllLines($Tasks, $utf8) | ForEach-Object { $_.Trim() } |
	Where-Object { $_ -and -not $_.StartsWith("#") }
$rng = [System.Random]::new()
$jobs = @()
$n = 0
foreach ($order in $orders) {
	$item = ($order -split "\s+")[0] -replace "^.*:", ""
	for ($k = 0; $k -lt $PerItem; $k++) {
		$seed = if ($Seeds.Count -gt 0) { $Seeds[$n % $Seeds.Count] } else { [long]$rng.Next() * 65536 + $rng.Next(65536) }
		$n++
		$jobs += ("{0:D2}-{1}-{2}|{2}|{3}" -f $n, $item, $seed, $order)
	}
}
if ($jobs.Count -eq 0) { Write-Error "no orders in $Tasks"; exit 1 }
New-Item -ItemType Directory -Force $base | Out-Null
[System.IO.File]::WriteAllText((Join-Path $base "jobs.txt"), ($jobs -join "`n") + "`n", $utf8)
Copy-Item $Tasks (Join-Path $base "tasks.txt")

$queueArgs = @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$(Join-Path $PSScriptRoot 'soak-queue.ps1')`"",
	"-Run", "`"$base`"", "-Java", "`"$java`"", "-ArgFile", "`"$argFile`"", "-Memory", $Memory, "-Parallel", $Parallel)
if ($RealTime) { $queueArgs += "-RealTime" }
$queue = Start-Process -FilePath "powershell" -ArgumentList $queueArgs -WindowStyle Hidden -PassThru
Write-Output ("queue started: {0} jobs, at most {1} at once (queue pid {2})" -f $jobs.Count, $Parallel, $queue.Id)
Write-Output "folder: $base   (queue.log says what started and ended; scripts\soak-check.ps1 -Name $Name for results)"
Write-Output "to stop it all: Stop-Process -Id $($queue.Id), then each server's pid.txt"
if ($Wait) { $queue | Wait-Process; Write-Output "queue done" }
