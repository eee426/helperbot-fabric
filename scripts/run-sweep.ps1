# Plans every item from an empty bag at the spawn of a generated world, and lists what it can't.
#   scripts\run-sweep.ps1             seed 12345
#   scripts\run-sweep.ps1 -Seed 42
# The list is written to run\plan-sweep.txt: OK / NO / REFUSED, item, kinds of step, seconds, problems.
# Next to it, run\where-from.txt (each item's dimension, as the remote shows it) and run\biome-table.txt
# (each block's biomes, as the planner has them).
# The test scenes use a flat world without structures, so this is what shows if the knowledge
# of structures and biomes really works. It leaves server.properties as it found it.
param([string]$Seed = "12345")

$root = Split-Path -Parent $PSScriptRoot
$run = Join-Path $root "run"
New-Item -ItemType Directory -Force $run | Out-Null
Set-Content -Encoding ascii (Join-Path $run "eula.txt") "eula=true"
$properties = Join-Path $run "server.properties"
# Read and written without a byte order mark: with one, Java reads the first line as a key it doesn't know.
$noBom = [System.Text.UTF8Encoding]::new($false)
$kept = if (Test-Path $properties) { [System.IO.File]::ReadAllText($properties, $noBom) } else { $null }
@"
online-mode=false
# No player joins: without this the server stops ticking after a minute (since 1.21).
pause-when-empty-seconds=0
level-name=sweep
level-seed=$Seed
spawn-protection=0
max-tick-time=-1
view-distance=8
simulation-distance=6
"@ | ForEach-Object { [System.IO.File]::WriteAllText($properties, $_, $noBom) }
$world = Join-Path $run "sweep"
if (Test-Path $world) { Remove-Item -Recurse -Force $world }
$env:HELPERBOT_BENCH = "sweep"
& (Join-Path $root "gradlew.bat") -p $root runServer --console=plain 2>&1 |
	Select-String -Pattern "BENCH|structure index|indexes built|Exception|BUILD FAILED" | ForEach-Object { $_.Line }
Remove-Item Env:\HELPERBOT_BENCH
if (Test-Path $world) { Remove-Item -Recurse -Force $world }
if ($null -ne $kept) { [System.IO.File]::WriteAllText($properties, $kept, $noBom) }
