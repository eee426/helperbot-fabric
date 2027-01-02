# Picks lines out of a full record (trace.jsonl, see trace/Trace.java) and prints them as they are:
# nothing merged or summed up, only chosen. One JSON object a line: t (server tick), bot, type, ctx
# (the scene, in the scenes' record), then the event's own fields.
#   scripts\trace.ps1 -Name <soak run>                  every job's record of that soak run
#   scripts\trace.ps1 -Scenes                           the last scene run's (run\scenario-trace.jsonl)
#   scripts\trace.ps1 -File <path>                      any record
#   -Type search.end,memory    only these types (a name ending in . takes all under it: search.)
#   -Ctx W34                   only this scene
#   -From 1200 -To 2400        only these ticks
#   -Where hitLimit=true,kind=locked   only lines whose fields have these values (as written)
#   -Fields t,kind,target,nodes        print only these fields
#   -Count                     how many of each type, nothing else
#   -Last 50                   only the last so many lines (of each record)
# Types: log, body, bag, layer, plan, hunt.find, hunt.weigh, hunt.soonest, hunt.soonest.end, hunt.way, hunt.way.end, scoop.soonest, scoop.soonest.end, gather.pick,
# gather.way, gather.way.end, search.start, search.end, move.goto, move.findway, move.route,
# move.step, move.arrived, move.fail, move.replan, move.borrow, move.giveBack, move.off, move.rejoin, move.errand, move.leavezone, move.wider, move.whole,
# move.wantsBlocks, move.airCheck, memory, expedition.givenUp, fight.start, fight.aside, fight.end, breath.start, breath.digout, breath.end,
# lava.look, lava.end, pickup, soak, scene.start, scene.end.
param([string]$Name = "", [switch]$Scenes, [string]$File = "", [string[]]$Type = @(), [string]$Ctx = "",
	[long]$From = -1, [long]$To = -1, [string[]]$Where = @(), [string[]]$Fields = @(), [switch]$Count, [int]$Last = 0)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$root = Split-Path -Parent $PSScriptRoot
$files = @()
if ($File) { $files = @($File) }
elseif ($Scenes) { $files = @(Join-Path $root "run\scenario-trace.jsonl") }
else {
	$soak = Join-Path $root "soak"
	if (-not $Name) {
		$newest = Get-ChildItem $soak -Directory | Sort-Object LastWriteTime -Descending | Select-Object -First 1
		if (-not $newest) { Write-Output "no soak runs, and no -Scenes or -File given"; exit 1 }
		$Name = $newest.Name
	}
	$files = @(Get-ChildItem (Join-Path $soak $Name) -Recurse -Filter trace.jsonl | Sort-Object FullName | ForEach-Object { $_.FullName })
	if ($files.Count -eq 0) { Write-Output "no trace.jsonl under soak\$Name (runs from before the record was kept have none)"; exit 1 }
}

$Type = @($Type | ForEach-Object { $_ -split "," } | Where-Object { $_ })
$Where = @($Where | ForEach-Object { $_ -split "," } | Where-Object { $_ })
$Fields = @($Fields | ForEach-Object { $_ -split "," } | Where-Object { $_ })
$conds = @($Where | ForEach-Object { $k, $v = $_ -split "=", 2; [pscustomobject]@{ Key = $k; Value = $v } })
$utf8 = [System.Text.UTF8Encoding]::new($false)

function Test-Type([string]$t) {
	if ($Type.Count -eq 0) { return $true }
	foreach ($w in $Type) { if ($t -eq $w -or ($w.EndsWith(".") -and $t.StartsWith($w))) { return $true } }
	return $false
}

function Format-Value($v) {
	if ($null -eq $v) { return "null" }
	if ($v -is [string]) { return $v }
	if ($v -is [bool]) { return $v.ToString().ToLower() }
	return ($v | ConvertTo-Json -Compress -Depth 8)
}

foreach ($f in $files) {
	if (-not (Test-Path $f)) { Write-Output "no record: $f"; continue }
	if ($files.Count -gt 1) { Write-Output "=== $f" }
	$counts = [ordered]@{}
	$out = New-Object System.Collections.Generic.List[string]
	foreach ($line in [System.IO.File]::ReadLines($f, $utf8)) {
		if (-not $line) { continue }
		# Cheap checks on the text first; only lines that pass are parsed.
		if (-not ($line -match '"type":"([^"]*)"')) { continue }
		$t = $Matches[1]
		if (-not (Test-Type $t)) { continue }
		if ($Ctx -and -not $line.Contains('"ctx":"' + $Ctx + '"')) { continue }
		$needParse = $From -ge 0 -or $To -ge 0 -or $conds.Count -gt 0 -or $Fields.Count -gt 0
		$o = $null
		if ($needParse) {
			try { $o = $line | ConvertFrom-Json } catch { continue }
			if ($From -ge 0 -and $o.t -lt $From) { continue }
			if ($To -ge 0 -and $o.t -gt $To) { continue }
			$ok = $true
			foreach ($c in $conds) { if ((Format-Value $o.($c.Key)) -ne $c.Value) { $ok = $false; break } }
			if (-not $ok) { continue }
		}
		if ($Count) { $counts[$t] = 1 + $(if ($counts.Contains($t)) { $counts[$t] } else { 0 }); continue }
		if ($Fields.Count -gt 0) {
			$out.Add((($Fields | ForEach-Object { "{0}={1}" -f $_, (Format-Value $o.$_) }) -join "  "))
		} else {
			$out.Add($line)
		}
	}
	if ($Count) { $counts.GetEnumerator() | Sort-Object Value -Descending | ForEach-Object { "{0,8}  {1}" -f $_.Value, $_.Key } ; continue }
	$shown = if ($Last -gt 0 -and $out.Count -gt $Last) { $out.GetRange($out.Count - $Last, $Last) } else { $out }
	$shown
}
