# Checks that game types outside the game layer stay within the stable vocabulary.
#   scripts\check-game-layer.ps1
# Looks at every net.minecraft type named in the code (imports and full names) outside
# com.vale.helperbot.game, the entry points (HelperBot.java, command/) and the test scenes, and
# lists any not in scripts\game-layer-allowed.txt. Exit code 1 if there are any.
# What it can't see: a game type used without being named (var, a method's return passed on).
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root "src\main\java\com\vale\helperbot"
$allowed = Get-Content (Join-Path $PSScriptRoot "game-layer-allowed.txt") -Encoding utf8 |
	Where-Object { $_ -and -not $_.StartsWith("#") } | ForEach-Object { $_.Trim() }
$allowedSet = New-Object 'System.Collections.Generic.HashSet[string]'
$allowed | ForEach-Object { [void]$allowedSet.Add($_) }
$skip = @("\game\", "\test\", "\command\")
$bad = @()
Get-ChildItem $src -Recurse -Filter *.java | Where-Object {
	$p = $_.FullName.Substring($src.Length)
	-not ($skip | Where-Object { $p.Contains($_) }) -and $_.Name -ne "HelperBot.java"
} | ForEach-Object {
	$file = $_
	Select-String -CaseSensitive -Path $file.FullName -Pattern 'net\.minecraft\.[a-z_.]+\.[A-Z]\w*' -AllMatches | ForEach-Object {
		$line = $_
		foreach ($m in $line.Matches) {
			if (-not $allowedSet.Contains($m.Value)) {
				$bad += "{0}:{1}  {2}" -f $file.FullName.Substring($src.Length + 1), $line.LineNumber, $m.Value
			}
		}
	}
}
if ($bad.Count -gt 0) {
	Write-Output "Game types outside the game layer that aren't in the allowed list ($($bad.Count)):"
	$bad | ForEach-Object { Write-Output "  $_" }
	Write-Output "Go through com.vale.helperbot.game, or add the type to scripts\game-layer-allowed.txt if it's stable."
	exit 1
}
Write-Output "Game layer check: OK ($($allowedSet.Count) allowed types)."
