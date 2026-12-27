# 实测（soak）的窗口：新建一次实测、看正在跑的、看结果。双击项目根目录的 实测.bat 打开。
# 它不自己跑任何东西：开始、停止、删除调的是 run-soak.ps1、stop-soak.ps1、clean-soak.ps1，结果页的
# 详细内容就是 soak-check.ps1 的原样输出。所以人从这里跑、AI 从命令行跑，写出和读到的都是同一批文件
# （soak\<名字>\），见 docs/SOAK_FOR_AI.md。
# 物品名单来自 scripts\soak-items.tsv（换游戏版本时要重新生成，见那个文件的第一行）。
param()

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$root = Split-Path -Parent $PSScriptRoot
$soakDir = Join-Path $root "soak"
$utf8 = [System.Text.UTF8Encoding]::new($false)
$green = [System.Drawing.Color]::FromArgb(214, 245, 214)
$red = [System.Drawing.Color]::FromArgb(250, 214, 214)
$grey = [System.Drawing.Color]::FromArgb(235, 235, 235)
$yellow = [System.Drawing.Color]::FromArgb(255, 245, 200)

# ---------- 数据 ----------

# 物品：id -> 中文名；搜索用的一行行文字
$itemZh = @{}
$itemRows = New-Object System.Collections.Generic.List[object]
foreach ($line in [System.IO.File]::ReadAllLines((Join-Path $PSScriptRoot "soak-items.tsv"), $utf8)) {
	if (-not $line -or $line.StartsWith("#")) { continue }
	$f = $line.Split("`t")
	$itemZh[$f[0]] = $f[1]
	$itemRows.Add([pscustomobject]@{ Id = $f[0]; Zh = $f[1]; En = $f[2]; Text = ("{0}  ({1})" -f $f[1], $f[0]) })
}

function Get-ItemName([string]$id) {
	$short = $id -replace "^minecraft:", ""
	if ($itemZh.ContainsKey($short)) { return $itemZh[$short] }
	return $short
}

function Test-Alive([string]$pidFile) {
	if (-not (Test-Path $pidFile)) { return $false }
	$id = 0
	if (-not [int]::TryParse((Get-Content $pidFile -Raw).Trim(), [ref]$id)) { return $false }
	$p = Get-Process -Id $id -ErrorAction SilentlyContinue
	# The number may have gone to another program since: it's ours only if it started before the file was written.
	# (A system process's start time can't be read: not one of ours either.)
	return [bool]($p -and $p.StartTime -and $p.StartTime -le (Get-Item $pidFile).LastWriteTime.AddSeconds(10))
}

function Get-Runs {
	if (-not (Test-Path $soakDir)) { return @() }
	return @(Get-ChildItem $soakDir -Directory | Sort-Object LastWriteTime -Descending)
}

# 一次实测还在跑吗：队列还在，或者还有服务器开着
function Test-RunGoing([string]$run) {
	if (Test-Alive (Join-Path $run "queue-pid.txt")) { return $true }
	foreach ($d in Get-ChildItem $run -Directory -ErrorAction SilentlyContinue) {
		if (Test-Alive (Join-Path $d.FullName "pid.txt")) { return $true }
	}
	return $false
}

# 测试场景在跑吗：它的服务器锁着 run\scenarios\session.lock
function Test-ScenesGoing {
	$lock = Join-Path $root "run\scenarios\session.lock"
	if (-not (Test-Path $lock)) { return $false }
	try {
		$s = [System.IO.File]::Open($lock, 'Open', 'Read', 'ReadWrite')
		try { [void]$s.ReadByte() } finally { $s.Close() }
		return $false
	} catch { return $true }
}

# 一份工作的报告：结果表的行，和开头那行里的死亡、现场数
function Read-Report([string]$jobDir) {
	$r = [pscustomobject]@{ Rows = @(); Deaths = ""; Captures = ""; Speed = "" }
	$path = Join-Path $jobDir "soak\report.md"
	if (-not (Test-Path $path)) { return $r }
	$rows = @()
	$inTable = $false
	foreach ($line in [System.IO.File]::ReadAllLines($path, $utf8)) {
		if ($line -match "死了 (\d+) 次") { $r.Deaths = $Matches[1] }
		if ($line -match "存了 (\d+) 份现场") { $r.Captures = $Matches[1] }
		if ($line -match "平均快 ([\d.]+) 倍") { $r.Speed = $Matches[1] }
		if ($line.StartsWith("| # |")) { $inTable = $true; continue }
		if ($inTable -and $line.StartsWith("|---")) { continue }
		if ($inTable -and $line.StartsWith("|")) {
			$c = $line.Trim("|").Split("|") | ForEach-Object { $_.Trim() }
			$rows += [pscustomobject]@{ Task = $c[1]; Result = $c[2]; Have = $c[3]; GameMin = $c[4]; RealMin = $c[5]; Breaths = $c[6] }
		} elseif ($inTable) { $inTable = $false }
	}
	$r.Rows = $rows
	return $r
}

function Get-LastStatus([string]$jobDir) {
	$path = Join-Path $jobDir "soak\events.log"
	if (-not (Test-Path $path)) { return "" }
	$last = ""
	foreach ($line in [System.IO.File]::ReadAllLines($path, $utf8)) {
		if ($line.Contains("状态：")) { $last = $line }
	}
	return ($last -replace "^\[[^\]]*\]\s*", "")
}

# jobs.txt 的一行：文件夹|种子|任务
function Get-Jobs([string]$run) {
	$path = Join-Path $run "jobs.txt"
	if (-not (Test-Path $path)) {
		# Older runs have no jobs.txt: their server folders, with the order each was given.
		return @(Get-ChildItem $run -Directory | Where-Object { Test-Path (Join-Path $_.FullName "soak") } | Sort-Object Name | ForEach-Object {
			$t = Join-Path $_.FullName "soak-tasks.txt"
			$order = if (Test-Path $t) { (@([System.IO.File]::ReadAllLines($t, $utf8) | Where-Object { $_.Trim() -and -not $_.StartsWith("#") }) -join "; ") } else { "?" }
			[pscustomobject]@{ Folder = $_.Name; Seed = ""; Order = $order }
		})
	}
	return @([System.IO.File]::ReadAllLines($path, $utf8) | Where-Object { $_.Trim() } | ForEach-Object {
		$f = $_.Split("|")
		[pscustomobject]@{ Folder = $f[0]; Seed = $f[1]; Order = $f[2] }
	})
}

function Format-Order([string]$order) {
	if ($order.Contains(";")) { return (($order.Split(";") | ForEach-Object { Format-Order $_ }) -join "；") }
	if ($order -eq "?") { return "?" }
	$p = $order.Trim() -split "\s+"
	$s = "{0} ×{1}" -f (Get-ItemName $p[0]), $(if ($p.Count -gt 1) { $p[1] } else { 1 })
	if ($p.Count -gt 2) { $s += "（最多 $($p[2]) 分钟）" }
	return $s
}

function New-Grid {
	$g = New-Object System.Windows.Forms.DataGridView
	$g.AllowUserToAddRows = $false
	$g.AllowUserToDeleteRows = $false
	$g.ReadOnly = $true
	$g.RowHeadersVisible = $false
	$g.SelectionMode = 'FullRowSelect'
	$g.MultiSelect = $false
	$g.AutoSizeColumnsMode = 'Fill'
	$g.BackgroundColor = [System.Drawing.Color]::White
	return $g
}

function Add-Columns($grid, [string[]]$names, [int[]]$weights) {
	for ($i = 0; $i -lt $names.Count; $i++) {
		$c = $grid.Columns.Add("c$i", $names[$i])
		$grid.Columns[$c].FillWeight = $weights[$i]
	}
}

function New-Button([string]$text, [int]$x, [int]$y, [int]$w = 110) {
	$b = New-Object System.Windows.Forms.Button
	$b.Text = $text
	$b.Location = New-Object System.Drawing.Point($x, $y)
	$b.Size = New-Object System.Drawing.Size($w, 30)
	return $b
}

function New-Label([string]$text, [int]$x, [int]$y, [int]$w = 120) {
	$l = New-Object System.Windows.Forms.Label
	$l.Text = $text
	$l.Location = New-Object System.Drawing.Point($x, $y)
	$l.Size = New-Object System.Drawing.Size($w, 22)
	$l.TextAlign = 'MiddleLeft'
	return $l
}

# ---------- 窗口 ----------

$form = New-Object System.Windows.Forms.Form
$form.Text = "HelperBot 实测"
$form.Size = New-Object System.Drawing.Size(1180, 760)
$form.StartPosition = 'CenterScreen'
$form.Font = New-Object System.Drawing.Font("Microsoft YaHei UI", 9)

$tabs = New-Object System.Windows.Forms.TabControl
$tabs.Dock = 'Fill'
$form.Controls.Add($tabs)
$tabNew = New-Object System.Windows.Forms.TabPage; $tabNew.Text = "  新建  "
$tabRun = New-Object System.Windows.Forms.TabPage; $tabRun.Text = "  正在跑  "
$tabRes = New-Object System.Windows.Forms.TabPage; $tabRes.Text = "  结果  "
$tabs.TabPages.AddRange(@($tabNew, $tabRun, $tabRes))

# ===== 新建 =====

$tabNew.Controls.Add((New-Label "搜物品（中文、英文或 id）：" 12 12 220))
$search = New-Object System.Windows.Forms.TextBox
$search.Location = New-Object System.Drawing.Point(12, 36)
$search.Size = New-Object System.Drawing.Size(330, 24)
$tabNew.Controls.Add($search)

$matchList = New-Object System.Windows.Forms.ListBox
$matchList.Location = New-Object System.Drawing.Point(12, 64)
$matchList.Size = New-Object System.Drawing.Size(330, 400)
$matchList.DisplayMember = "Text"
$tabNew.Controls.Add($matchList)

function Update-Matches {
	$q = $search.Text.Trim().ToLower()
	$matchList.BeginUpdate()
	$matchList.Items.Clear()
	foreach ($r in $itemRows) {
		if (-not $q -or $r.Zh.ToLower().Contains($q) -or $r.Id.Contains($q) -or $r.En.ToLower().Contains($q)) {
			[void]$matchList.Items.Add($r)
			if ($matchList.Items.Count -ge 300) { break }
		}
	}
	$matchList.EndUpdate()
	if ($matchList.Items.Count -gt 0) { $matchList.SelectedIndex = 0 }
}
$search.Add_TextChanged({ Update-Matches })

$tabNew.Controls.Add((New-Label "数量" 12 474 40))
$count = New-Object System.Windows.Forms.NumericUpDown
$count.Location = New-Object System.Drawing.Point(56, 474); $count.Size = New-Object System.Drawing.Size(70, 24)
$count.Minimum = 1; $count.Maximum = 2304; $count.Value = 8
$tabNew.Controls.Add($count)
$tabNew.Controls.Add((New-Label "最多游戏分钟" 136 474 90))
$minutes = New-Object System.Windows.Forms.NumericUpDown
$minutes.Location = New-Object System.Drawing.Point(228, 474); $minutes.Size = New-Object System.Drawing.Size(70, 24)
$minutes.Minimum = 1; $minutes.Maximum = 1440; $minutes.Value = 60
$tabNew.Controls.Add($minutes)
$add = New-Button "加入清单 →" 12 508 330
$tabNew.Controls.Add($add)

$tabNew.Controls.Add((New-Label "任务清单（一行一份工作，每份在一个新世界里从零开始）：" 360 12 500))
$tasks = New-Grid
$tasks.Location = New-Object System.Drawing.Point(360, 36)
$tasks.Size = New-Object System.Drawing.Size(560, 428)
$tasks.ReadOnly = $false
Add-Columns $tasks @("物品", "id", "数量", "最多游戏分钟") @(40, 35, 12, 18)
$tasks.Columns[0].ReadOnly = $true
$tasks.Columns[1].ReadOnly = $true
$tabNew.Controls.Add($tasks)

function Add-Task([string]$id, [string]$n, [string]$m) {
	$id = $id -replace "^minecraft:", ""
	[void]$tasks.Rows.Add((Get-ItemName $id), $id, $n, $m)
}
$add.Add_Click({
	$r = $matchList.SelectedItem
	if ($r) { Add-Task $r.Id ([string]$count.Value) ([string]$minutes.Value) }
})
$matchList.Add_DoubleClick({ $add.PerformClick() })

$remove = New-Button "删掉选中的" 360 474
$up = New-Button "上移" 476 474 70
$down = New-Button "下移" 552 474 70
$clear = New-Button "清空" 628 474 70
$load = New-Button "载入清单…" 704 474 105
$save = New-Button "存成清单…" 815 474 105
$tabNew.Controls.AddRange(@($remove, $up, $down, $clear, $load, $save))
$remove.Add_Click({ foreach ($r in @($tasks.SelectedRows)) { $tasks.Rows.Remove($r) } })
$clear.Add_Click({ $tasks.Rows.Clear() })
function Move-Task([int]$d) {
	if ($tasks.SelectedRows.Count -eq 0) { return }
	$i = $tasks.SelectedRows[0].Index
	$j = $i + $d
	if ($j -lt 0 -or $j -ge $tasks.Rows.Count) { return }
	$vals = @(0..3 | ForEach-Object { $tasks.Rows[$i].Cells[$_].Value })
	$tasks.Rows.RemoveAt($i)
	$tasks.Rows.Insert($j, $vals)
	$tasks.ClearSelection()
	$tasks.Rows[$j].Selected = $true
}
$up.Add_Click({ Move-Task -1 })
$down.Add_Click({ Move-Task 1 })

# 清单文件的格式和 run-soak.ps1 读的一样：一行一个任务，物品 数量 最多分钟；# 开头是说明
function Get-TaskLines {
	$lines = @()
	foreach ($r in $tasks.Rows) {
		$n = 0; $m = 0
		if (-not [int]::TryParse([string]$r.Cells[2].Value, [ref]$n) -or $n -lt 1) { throw "第 $($r.Index + 1) 行的数量不对" }
		if (-not [int]::TryParse([string]$r.Cells[3].Value, [ref]$m) -or $m -lt 1) { throw "第 $($r.Index + 1) 行的分钟数不对" }
		$lines += "minecraft:{0} {1} {2}" -f $r.Cells[1].Value, $n, $m
	}
	return $lines
}
$load.Add_Click({
	$d = New-Object System.Windows.Forms.OpenFileDialog
	$d.InitialDirectory = $PSScriptRoot
	$d.Filter = "清单 (*.txt)|*.txt|所有文件|*.*"
	if ($d.ShowDialog() -ne 'OK') { return }
	$tasks.Rows.Clear()
	foreach ($line in [System.IO.File]::ReadAllLines($d.FileName, $utf8)) {
		$t = $line.Trim()
		if (-not $t -or $t.StartsWith("#")) { continue }
		$p = $t -split "\s+"
		Add-Task $p[0] $(if ($p.Count -gt 1) { $p[1] } else { "1" }) $(if ($p.Count -gt 2) { $p[2] } else { "60" })
	}
})
$save.Add_Click({
	try { $lines = Get-TaskLines } catch { [void][System.Windows.Forms.MessageBox]::Show($_.Exception.Message); return }
	$d = New-Object System.Windows.Forms.SaveFileDialog
	$d.InitialDirectory = $PSScriptRoot
	$d.Filter = "清单 (*.txt)|*.txt"
	$d.FileName = "soak-my-list.txt"
	if ($d.ShowDialog() -ne 'OK') { return }
	$text = "# Orders for scripts\run-soak.ps1: item, how many, the most game minutes. Saved from soak-gui.`n" + ($lines -join "`n") + "`n"
	[System.IO.File]::WriteAllText($d.FileName, $text, $utf8)
})

# 选项
$opts = New-Object System.Windows.Forms.GroupBox
$opts.Text = "选项"
$opts.Location = New-Object System.Drawing.Point(940, 30)
$opts.Size = New-Object System.Drawing.Size(210, 330)
$tabNew.Controls.Add($opts)
$opts.Controls.Add((New-Label "这次的名字（自动起，可以改）" 12 24 195))
$runName = New-Object System.Windows.Forms.TextBox
$runName.Location = New-Object System.Drawing.Point(12, 48); $runName.Size = New-Object System.Drawing.Size(185, 24)
$opts.Controls.Add($runName)

# The name follows the list (its items and the time) until it's typed over; emptied, it follows again.
$script:nameAuto = $true
$script:settingName = $false
function Get-AutoName {
	$ids = @()
	foreach ($r in $tasks.Rows) { $id = [string]$r.Cells[1].Value; if ($ids -notcontains $id) { $ids += $id } }
	$head = if ($ids.Count -eq 0) { "soak" } elseif ($ids.Count -le 2) { $ids -join "-" } else { ($ids[0..1] -join "-") + "-and-$($ids.Count - 2)-more" }
	$name = "{0}-{1}" -f $head, (Get-Date -Format "MMdd-HHmm")
	$k = 2
	$base = $name
	while (Test-Path (Join-Path $soakDir $name)) { $name = "$base-$k"; $k++ }
	return $name
}
function Update-AutoName {
	if (-not $script:nameAuto) { return }
	$script:settingName = $true
	$runName.Text = Get-AutoName
	$script:settingName = $false
}
$runName.Add_TextChanged({
	if ($script:settingName) { return }
	# Emptied: automatic again, filled in at the next change to the list or at the start (not at once, or
	# typing a new name after clearing the box would land behind the automatic one).
	$script:nameAuto = -not $runName.Text.Trim()
})
$tasks.Add_RowsAdded({ Update-AutoName })
$tasks.Add_RowsRemoved({ Update-AutoName })
$opts.Controls.Add((New-Label "每个物品跑几个世界" 12 82 180))
$perItem = New-Object System.Windows.Forms.NumericUpDown
$perItem.Location = New-Object System.Drawing.Point(12, 106); $perItem.Minimum = 1; $perItem.Maximum = 20; $perItem.Value = 1
$opts.Controls.Add($perItem)
$opts.Controls.Add((New-Label "同时开几个服务器" 12 140 180))
$parallel = New-Object System.Windows.Forms.NumericUpDown
$parallel.Location = New-Object System.Drawing.Point(12, 164); $parallel.Minimum = 1; $parallel.Maximum = 6; $parallel.Value = 3
$opts.Controls.Add($parallel)
$opts.Controls.Add((New-Label "种子（留空随机；多个用逗号）" 12 198 195))
$seeds = New-Object System.Windows.Forms.TextBox
$seeds.Location = New-Object System.Drawing.Point(12, 222); $seeds.Size = New-Object System.Drawing.Size(185, 24)
$opts.Controls.Add($seeds)
$realTime = New-Object System.Windows.Forms.CheckBox
$realTime.Text = "不加速（和加速的对比用）"
$realTime.Location = New-Object System.Drawing.Point(12, 258); $realTime.Size = New-Object System.Drawing.Size(190, 24)
$opts.Controls.Add($realTime)

$start = New-Button "开始" 940 372 210
$start.Height = 44
$start.Font = New-Object System.Drawing.Font("Microsoft YaHei UI", 11, [System.Drawing.FontStyle]::Bold)
$tabNew.Controls.Add($start)
$startNote = New-Object System.Windows.Forms.Label
$startNote.Location = New-Object System.Drawing.Point(940, 422); $startNote.Size = New-Object System.Drawing.Size(210, 120)
$startNote.Text = "开始时先编译一次（半分钟左右），然后排队开服务器。跑的时候别编译代码。"
$tabNew.Controls.Add($startNote)

$launch = $null      # 正在启动的 run-soak.ps1
$launchName = ""
$launchOut = Join-Path $env:TEMP "helperbot-soak-gui-out.txt"
$launchErr = Join-Path $env:TEMP "helperbot-soak-gui-err.txt"

function Start-Soak {
	if ($script:launch) { return }
	try { $lines = Get-TaskLines } catch { [void][System.Windows.Forms.MessageBox]::Show($_.Exception.Message); return }
	if ($lines.Count -eq 0) { [void][System.Windows.Forms.MessageBox]::Show("清单是空的"); return }
	Update-AutoName   # (the time now, not when the list was made)
	$name = $runName.Text.Trim()
	if ($name -notmatch '^[\w\-]+$') { [void][System.Windows.Forms.MessageBox]::Show("名字只能用字母、数字、下划线、减号"); return }
	if (Test-Path (Join-Path $soakDir $name)) { [void][System.Windows.Forms.MessageBox]::Show("soak\$name 已经有了，换个名字，或者先在结果页删掉它"); return }
	$seedList = @()
	foreach ($s in ($seeds.Text -split "[,，\s]+" | Where-Object { $_ })) {
		$v = 0L
		if (-not [long]::TryParse($s, [ref]$v)) { [void][System.Windows.Forms.MessageBox]::Show("种子不是数字：$s"); return }
		$seedList += $v
	}
	# 编译会改所有服务器读的同一份 build\classes：别的实测或测试场景在跑时不开始
	foreach ($r in Get-Runs) {
		if (Test-RunGoing $r.FullName) { [void][System.Windows.Forms.MessageBox]::Show("实测 $($r.Name) 还在跑。开始会重新编译，打乱它；等它跑完或先停掉。"); return }
	}
	if (Test-ScenesGoing) { [void][System.Windows.Forms.MessageBox]::Show("测试场景正在跑（可能是 AI 在跑）。开始会重新编译，打乱它；等它跑完。"); return }

	$list = Join-Path $env:TEMP "helperbot-soak-gui-tasks.txt"
	[System.IO.File]::WriteAllText($list, "# Saved from soak-gui.`n" + ($lines -join "`n") + "`n", $utf8)
	$q = { param($s) "'" + $s.Replace("'", "''") + "'" }
	$cmd = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; `$ProgressPreference = 'SilentlyContinue'; & " + (& $q (Join-Path $PSScriptRoot "run-soak.ps1")) +
		" -Tasks " + (& $q $list) + " -Name " + (& $q $name) + " -PerItem $($perItem.Value) -Parallel $($parallel.Value)"
	if ($seedList.Count -gt 0) { $cmd += " -Seeds " + ($seedList -join ",") }
	if ($realTime.Checked) { $cmd += " -RealTime" }
	$cmd += "; exit `$LASTEXITCODE"
	$enc = [Convert]::ToBase64String([System.Text.Encoding]::Unicode.GetBytes($cmd))
	$script:launchName = $name
	$script:launch = Start-Process -FilePath "powershell" -ArgumentList "-NoProfile", "-ExecutionPolicy", "Bypass", "-EncodedCommand", $enc `
		-NoNewWindow -PassThru -RedirectStandardOutput $launchOut -RedirectStandardError $launchErr
	[void]$script:launch.Handle   # held now, or its exit code is lost (a Start-Process quirk)
	$start.Enabled = $false
	$start.Text = "编译、启动中…"
}
$start.Add_Click({ Start-Soak })

# ===== 正在跑 =====

$tabRun.Controls.Add((New-Label "实测：" 12 12 50))
$runPick = New-Object System.Windows.Forms.ComboBox
$runPick.DropDownStyle = 'DropDownList'
$runPick.Location = New-Object System.Drawing.Point(64, 12); $runPick.Size = New-Object System.Drawing.Size(260, 24)
$tabRun.Controls.Add($runPick)
$runState = New-Label "" 340 12 520
$tabRun.Controls.Add($runState)
$stop = New-Button "全部停止" 1030 8
$tabRun.Controls.Add($stop)

$jobs = New-Grid
$jobs.Location = New-Object System.Drawing.Point(12, 46)
$jobs.Size = New-Object System.Drawing.Size(1130, 470)
$jobs.Anchor = 'Top, Left, Right, Bottom'
Add-Columns $jobs @("工作", "任务", "种子", "状态", "结果", "最新一行状态（每游戏分钟一行：血、背包）") @(14, 14, 12, 8, 8, 44)
$tabRun.Controls.Add($jobs)

$queueBox = New-Object System.Windows.Forms.TextBox
$queueBox.Multiline = $true; $queueBox.ReadOnly = $true; $queueBox.ScrollBars = 'Vertical'
$queueBox.Location = New-Object System.Drawing.Point(12, 524); $queueBox.Size = New-Object System.Drawing.Size(1130, 160)
$queueBox.Anchor = 'Left, Right, Bottom'
$queueBox.Font = New-Object System.Drawing.Font("Consolas", 9)
$tabRun.Controls.Add($queueBox)

function Update-RunPick([string]$select) {
	$keep = if ($select) { $select } else { [string]$runPick.SelectedItem }
	$runPick.Items.Clear()
	foreach ($r in Get-Runs) { [void]$runPick.Items.Add($r.Name) }
	if ($keep -and $runPick.Items.Contains($keep)) { $runPick.SelectedItem = $keep }
	elseif ($runPick.Items.Count -gt 0) { $runPick.SelectedIndex = 0 }
}

function Update-Running {
	$name = [string]$runPick.SelectedItem
	if (-not $name) { $runState.Text = "还没有跑过实测"; return }
	$run = Join-Path $soakDir $name
	$queueLog = Join-Path $run "queue.log"
	$qtext = if (Test-Path $queueLog) { [System.IO.File]::ReadAllText($queueLog) } else { "" }
	$going = Test-RunGoing $run
	$mem = ""
	$memLog = Join-Path $run "memwatch.log"
	if (Test-Path $memLog) {
		$lowest = $null
		foreach ($l in [System.IO.File]::ReadAllLines($memLog)) {
			if ($l -match "free ([\d.]+) GB") { $v = [double]$Matches[1]; if ($null -eq $lowest -or $v -lt $lowest) { $lowest = $v } }
		}
		if ($null -ne $lowest) { $mem = "；空闲内存最低 {0:N1} GB" -f $lowest }
	}
	$stopped = ([regex]::Matches($qtext, "STOPPED")).Count
	$runState.Text = $(if ($going) { "在跑" } else { "已经结束" }) + $mem + $(if ($stopped) { "；因为内存不够停掉了 $stopped 个" } else { "" })
	$stop.Enabled = $going
	$sel = if ($jobs.SelectedRows.Count) { $jobs.SelectedRows[0].Index } else { -1 }
	$first = $jobs.FirstDisplayedScrollingRowIndex
	$jobs.Rows.Clear()
	foreach ($j in Get-Jobs $run) {
		$dir = Join-Path $run $j.Folder
		$state = "排队"
		if (Test-Path $dir) { $state = if (Test-Alive (Join-Path $dir "pid.txt")) { "在跑" } else { "结束" } }
		if ($qtext.Contains("STOPPED " + $j.Folder)) { $state = "被停（内存）" }
		$rep = Read-Report $dir
		$result = ($rep.Rows | ForEach-Object { $_.Result }) -join "、"
		$i = $jobs.Rows.Add($j.Folder, (Format-Order $j.Order), $j.Seed, $state, $result, (Get-LastStatus $dir))
		$color = switch ($state) { "在跑" { $yellow } "排队" { $grey } default { if ($result -and -not ($rep.Rows | Where-Object { $_.Result -ne "完成" })) { $green } else { $red } } }
		$jobs.Rows[$i].DefaultCellStyle.BackColor = $color
	}
	if ($sel -ge 0 -and $sel -lt $jobs.Rows.Count) { $jobs.ClearSelection(); $jobs.Rows[$sel].Selected = $true }
	if ($first -ge 0 -and $first -lt $jobs.Rows.Count) { $jobs.FirstDisplayedScrollingRowIndex = $first }
	$queueBox.Text = $qtext
	$queueBox.SelectionStart = $queueBox.Text.Length
	$queueBox.ScrollToCaret()
}
$runPick.Add_SelectedIndexChanged({ Update-Running })
$stop.Add_Click({
	$name = [string]$runPick.SelectedItem
	if (-not $name) { return }
	if ([System.Windows.Forms.MessageBox]::Show("停掉实测 $name 的队列和所有还开着的服务器？", "停止", 'YesNo') -ne 'Yes') { return }
	& (Join-Path $PSScriptRoot "stop-soak.ps1") -Name $name | Out-Null
	Update-Running
})

# ===== 结果 =====

$resList = New-Object System.Windows.Forms.ListBox
$resList.Location = New-Object System.Drawing.Point(12, 36); $resList.Size = New-Object System.Drawing.Size(220, 610)
$resList.Anchor = 'Top, Left, Bottom'
$tabRes.Controls.Add((New-Label "历次实测（新的在上）：" 12 10 220))
$tabRes.Controls.Add($resList)
$refresh = New-Button "刷新" 12 652 105
$delete = New-Button "删除这次…" 127 652 105
$refresh.Anchor = 'Left, Bottom'; $delete.Anchor = 'Left, Bottom'
$tabRes.Controls.AddRange(@($refresh, $delete))

$resInfo = New-Label "" 246 10 700
$tabRes.Controls.Add($resInfo)
$results = New-Grid
$results.Location = New-Object System.Drawing.Point(246, 36)
$results.Size = New-Object System.Drawing.Size(900, 230)
$results.Anchor = 'Top, Left, Right'
Add-Columns $results @("工作", "任务", "结果", "背包里有", "游戏分钟", "真实分钟", "换气", "死亡", "现场", "加速倍数") @(17, 17, 7, 7, 7, 7, 6, 6, 6, 7)
$tabRes.Controls.Add($results)

$openDir = New-Button "打开文件夹" 246 272
$openLog = New-Button "打开完整日志" 362 272
$openReport = New-Button "打开报告" 478 272
$copyAi = New-Button "复制「让 AI 看」的话" 594 272 170
$openTrace = New-Button "详细记录" 770 272
$showCheck = New-Button "回到检查输出" 886 272 120
$tabRes.Controls.AddRange(@($openDir, $openLog, $openReport, $copyAi, $openTrace, $showCheck))
$tabRes.Controls.Add((New-Label "下面是 soak-check.ps1 的原样输出（AI 看的就是这个）；选中上面一行会跳到那份工作。" 246 306 900))

$detail = New-Object System.Windows.Forms.TextBox
$detail.Multiline = $true; $detail.ReadOnly = $true; $detail.ScrollBars = 'Both'; $detail.WordWrap = $false
$detail.Location = New-Object System.Drawing.Point(246, 330); $detail.Size = New-Object System.Drawing.Size(900, 356)
$detail.Anchor = 'Top, Left, Right, Bottom'
$detail.Font = New-Object System.Drawing.Font("Consolas", 9)
$detail.BackColor = [System.Drawing.Color]::White
$tabRes.Controls.Add($detail)

function Update-ResList {
	$keep = [string]$resList.SelectedItem
	$resList.Items.Clear()
	foreach ($r in Get-Runs) { [void]$resList.Items.Add($r.Name) }
	if ($keep -and $resList.Items.Contains($keep)) { $resList.SelectedItem = $keep }
	elseif ($resList.Items.Count -gt 0) { $resList.SelectedIndex = 0 }
}

function Show-Result {
	$name = [string]$resList.SelectedItem
	$results.Rows.Clear()
	$detail.Text = ""
	if (-not $name) { $resInfo.Text = ""; return }
	$form.Cursor = 'WaitCursor'
	try {
		$run = Join-Path $soakDir $name
		$bytes = (Get-ChildItem $run -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
		$done = 0; $all = 0
		foreach ($j in Get-Jobs $run) {
			$dir = Join-Path $run $j.Folder
			$rep = Read-Report $dir
			if ($rep.Rows.Count -eq 0) {
				$all++
				$i = $results.Rows.Add($j.Folder, (Format-Order $j.Order), $(if (Test-Path $dir) { "没有报告" } else { "没开始" }), "", "", "", "", "", "", "")
				$results.Rows[$i].DefaultCellStyle.BackColor = $grey
				continue
			}
			foreach ($row in $rep.Rows) {
				$all++
				if ($row.Result -eq "完成") { $done++ }
				$task = [regex]::Replace($row.Task, "minecraft:([a-z0-9_]+)", { param($m) Get-ItemName $m.Groups[1].Value })
				$i = $results.Rows.Add($j.Folder, $task, $row.Result, $row.Have, $row.GameMin, $row.RealMin, $row.Breaths, $rep.Deaths, $rep.Captures, $rep.Speed)
				$results.Rows[$i].DefaultCellStyle.BackColor = if ($row.Result -eq "完成") { $green } else { $red }
			}
		}
		$going = if (Test-RunGoing $run) { "（还在跑）" } else { "" }
		$resInfo.Text = "{0}：完成 {1} / {2}{3}；占硬盘 {4:N0} MB" -f $name, $done, $all, $going, ($bytes / 1MB)
		$out = & (Join-Path $PSScriptRoot "soak-check.ps1") -Name $name 2>&1 | Out-String
		$detail.Text = $out.Replace("`r`n", "`n").Replace("`n", "`r`n")
	} finally { $form.Cursor = 'Default' }
}

function Get-SelectedJobDir {
	$name = [string]$resList.SelectedItem
	if (-not $name -or $results.SelectedRows.Count -eq 0) { return $null }
	return Join-Path (Join-Path $soakDir $name) ([string]$results.SelectedRows[0].Cells[0].Value)
}

$resList.Add_SelectedIndexChanged({ Show-Result })
$refresh.Add_Click({ Update-ResList; Show-Result })
$results.Add_SelectionChanged({
	if ($results.SelectedRows.Count -eq 0) { return }
	$at = $detail.Text.IndexOf("server: " + [string]$results.SelectedRows[0].Cells[0].Value)
	if ($at -ge 0) { $detail.SelectionStart = $at; $detail.SelectionLength = 0; $detail.ScrollToCaret() }
})
$openDir.Add_Click({
	$d = Get-SelectedJobDir
	if (-not $d -and $resList.SelectedItem) { $d = Join-Path $soakDir ([string]$resList.SelectedItem) }
	if ($d -and (Test-Path $d)) { Start-Process explorer.exe $d }
})
$openLog.Add_Click({
	$d = Get-SelectedJobDir
	if (-not $d) { [void][System.Windows.Forms.MessageBox]::Show("先在上面选一份工作"); return }
	$f = Join-Path $d "console.log"
	if (Test-Path $f) { Start-Process notepad.exe $f }
})
$openReport.Add_Click({
	$d = Get-SelectedJobDir
	if (-not $d) { [void][System.Windows.Forms.MessageBox]::Show("先在上面选一份工作"); return }
	$f = Join-Path $d "soak\report.md"
	if (Test-Path $f) { Start-Process notepad.exe $f }
})
# The full record of the job chosen (see scripts\trace.ps1): what's in it, how much of each, and how to pick from it.
$openTrace.Add_Click({
	$d = Get-SelectedJobDir
	if (-not $d) { [void][System.Windows.Forms.MessageBox]::Show("先在上面选一份工作"); return }
	$f = Join-Path $d "soak\trace.jsonl"
	if (-not (Test-Path $f)) { $detail.Text = "这份工作没有详细记录（加详细记录以前跑的实测没有）。"; return }
	$form.Cursor = 'WaitCursor'
	try {
		$counts = & (Join-Path $PSScriptRoot "trace.ps1") -File $f -Count | Out-String
		$text = "详细记录：$f`n大小 {0:N1} MB。每行一条，带游戏刻、类型和这条的全部数据。`n`n各类有多少条：`n{1}`n" -f ((Get-Item $f).Length / 1MB), $counts
		$text += "筛选（在 PowerShell 里）：`n  scripts\trace.ps1 -File `"$f`" -Type search.end -Fields t,kind,target,nodes,hitLimit,closest`n"
		$text += "  scripts\trace.ps1 -File `"$f`" -Type memory`n  scripts\trace.ps1 -File `"$f`" -Type hunt. -Last 20`n"
		$detail.Text = $text.Replace("`r`n", "`n").Replace("`n", "`r`n")
	} finally { $form.Cursor = 'Default' }
})
$showCheck.Add_Click({ Show-Result })

$copyAi.Add_Click({
	$name = [string]$resList.SelectedItem
	if (-not $name) { return }
	[System.Windows.Forms.Clipboard]::SetText("看一下实测 $name 的结果（scripts\soak-check.ps1 -Name $name）")
	$copyAi.Text = "已复制"
})
$delete.Add_Click({
	$name = [string]$resList.SelectedItem
	if (-not $name) { return }
	$run = Join-Path $soakDir $name
	if (Test-RunGoing $run) { [void][System.Windows.Forms.MessageBox]::Show("它还在跑，先在「正在跑」页停掉"); return }
	if ([System.Windows.Forms.MessageBox]::Show("删除 soak\$name（世界、日志、报告、现场都删，不能恢复）？`n要留作测试场景的现场先复制到 scenes\。", "删除", 'YesNo', 'Warning') -ne 'Yes') { return }
	& (Join-Path $PSScriptRoot "clean-soak.ps1") -Name $name | Out-Null
	Update-ResList
	Show-Result
})

# ---------- 定时：启动进度、正在跑页、标题栏 ----------

$timer = New-Object System.Windows.Forms.Timer
$timer.Interval = 3000
$timer.Add_Tick({
	if ($script:launch -and $script:launch.HasExited) {
		$code = $script:launch.ExitCode
		$script:launch = $null
		$start.Enabled = $true
		$start.Text = "开始"
		$out = ""
		foreach ($f in @($launchOut, $launchErr)) { if (Test-Path $f) { $out += [System.IO.File]::ReadAllText($f, $utf8) } }
		if ($code -eq 0 -and (Test-Path (Join-Path $soakDir $script:launchName))) {
			Update-RunPick $script:launchName
			Update-ResList
			$tabs.SelectedTab = $tabRun
		} else {
			[void][System.Windows.Forms.MessageBox]::Show("没能开始（退出码 $code）：`n`n$out", "出错了")
		}
	}
	$going = @(Get-Runs | Where-Object { Test-RunGoing $_.FullName } | ForEach-Object { $_.Name })
	$t = "HelperBot 实测"
	if ($going.Count) { $t += "  —  运行中：" + ($going -join "、") }
	if (Test-ScenesGoing) { $t += "  —  测试场景在跑" }
	if ($script:launch) { $t += "  —  编译、启动中" }
	$form.Text = $t
	if ($tabs.SelectedTab -eq $tabRun) { Update-Running }
})
$tabs.Add_SelectedIndexChanged({
	if ($tabs.SelectedTab -eq $tabRun) { Update-RunPick ""; Update-Running }
	if ($tabs.SelectedTab -eq $tabRes -and $resList.Items.Count -eq 0) { Update-ResList }
})

Update-Matches
Update-AutoName
Update-RunPick ""
$timer.Start()
[void]$form.ShowDialog()
$timer.Stop()
