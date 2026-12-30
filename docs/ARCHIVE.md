# 归档：试过的原型、调试工具、旧分支、实测文件夹

修 bug 的过程中留下了不少临时的东西。这里记下每一样是什么、为什么留着、数据在哪。**都没有删**。

## 1. 代码：试过的原型和调试工具（git 标签 `archive/...`）

每一样都是一份没进主线的改动。打了标签固定下来，原来的 `git stash` 也还在（标签和 stash 指向同一个提交）。

- 看内容：`git show archive/<名字>`
- 拿回工作区试：`git stash apply archive/<名字>`（要在干净的工作区上做；有冲突就是主线后来改过那里）
- 这些标签 2026-12-14 已推到 GitHub。以后新加的归档标签要单独推（`git push origin main` 不会带上）：`git push origin "refs/tags/archive/*"`

| 标签 | 是什么 | 结果 / 为什么留着 | 记录 |
|---|---|---|---|
| `archive/2026-12-08-debug-estimate-gap` | 调试工具：找到的路上，逐步算“这一步实际花的”减“估计降的” | 查估高、查估计偏低用。被下一个取代，留作参考 | `BUGS.md` 12-08 |
| `archive/2026-12-09-debug-gap-tool` | 调试工具：上面那个，加上“撞上限”的报告（离目标最近那格、代价图的路、路上每格能不能换气）。`HELPERBOT_GAP=节点数` | 把 86 次撞上限分成 ①②③ 几类的就是它 | `archive/SWIM_LIMIT_2026-12-09.md`，`docs/data/swim-limit-2026-12-09.txt`、`corner-soak-2026-12-10.txt` |
| `archive/2026-12-12-debug-hcheck-breakdown` | 调试工具：估高检查报警时，打印整条路和代价图自己的路（`BlockMap#debugWay`）；`HELPERBOT_DBGPOS` 等；TX 临时场景（TX8 是深水池） | 查 W64、深水池用的“拆解工具”，以后还会用 | `docs/data/w64-estimate-2026-12-10.txt`、`deep-pool-2026-12-13.txt` |
| `archive/2026-12-12-step1-goal-air-bound` | 试过，撤回：气的重设计第 1 步，搜索里加“气不够干完回去”的下限（`shortOfAir`） | 太复杂，节点没少 | `SWIM_LIMIT` 第 8 节 |
| `archive/2026-12-12-step3-proto-onThisBreath` | 试过，没留：每个节点当场按“这口气”淹一遍 | 深水池两边都是 32 万格，7 秒变 31 秒 | `SWIM_LIMIT` 第 8 节 |
| `archive/2026-12-13-way-it-came-real-start` | 试过，没留：“原路返回”用真实起点（移动层记最后露头的位置） | 对、不估高，量不出好处（深水池 32.4 万 → 31.0 万格） | `SWIM_LIMIT` 第 8 节 |
| `archive/2026-12-13-debug-kx1` | 调试：KX1 场景（第一类 ② 的复现，用 `scenes/kind2-big.bin`）、现在代价图上的 `debugWay`、因为气被拒的步在哪、对照实验开关 `HELPERBOT_KX` | 修第一类时要用的复现场景和工具 | `docs/data/kind2-repro-2026-12-13.txt`，`SWIM_LIMIT` 第 9 节 |
| `archive/2026-12-13-proto-air-labels` | 原型：方案 3 第 1 步，代价图按“还要多少气”存精确记录，只算代价图 | KX1 起点估计 907.9 → 1238.3 | `docs/data/air-labels-proto-2026-12-13.txt`，`SWIM_LIMIT` 第 10 节 |
| `archive/2026-12-13-proto-air-labels-step2` | 原型：方案 3 第 2 步，接进搜索（开关 `HELPERBOT_AIR_LABELS`，实验开关 `HELPERBOT_AIR_ESCAPE`），KX1、KX2 场景 | TE15 节点少一半多；KX1、深水池几乎不动（临界线、路线自己的洞） | `docs/data/air-labels-step2-2026-12-13.txt`，`SWIM_LIMIT` 第 10 节 |
| `archive/2026-12-19-debug-kx1-dead-dives` | 调试：统一世界以后的 KX1、KX2 场景，统计水下节点有多少没换到气、每格搜了几次；对照实验 KY1、KY2（跳过到不了新地方的深潜） | 量撞上限用；对照实验没用，还是撞 | `docs/data/kx1-after-one-world-2026-12-19.txt`，`SWIM_LIMIT` 11.7 |
| `archive/2026-12-19-proto-most-air-here` | 原型：同一格只留“最快的”和“气最多的”两种到法（`HELPERBOT_TWO`），代价图不从一口气过不去的水里走（`HELPERBOT_MASK`）；KX1、KX2 | 两个一起 KX1 找到路，格数少；用时还太长，没进代码 | `docs/data/most-air-here-2026-12-19.txt`，`SWIM_LIMIT` 11.8 |
| `archive/2026-12-19-proto-labels-own-dive` | 原型：代价图按“这口气用了多久”分记录，回空气只认原有的空气和这次下水的地方（`HELPERBOT_AIR_LABELS=1`），图只算到用得着的地方；KX1、KX2 和饿着的 KY1、KY2 | KX1 找到路，18.7 秒；平常的场景没变快，目标在窗口外时还走老办法。12-19 重写后进了代码（SWIM_LIMIT 11.13） | `docs/data/labels-own-dive-2026-12-19.txt`，`SWIM_LIMIT` 11.12 |
| `archive/2026-12-20-proto-table-remembers` | 原型：换气表查过的记住、用旧表当下限；代价图删掉没用的记录。场景 LA1～3（陆地、深海慢搜索）、SL1～3（`scenes/slow.bin`，从实测存档导出），带计时 | 49 秒 → 1.6 秒；图快三成 | `docs/data/dive-soak-2026-12-20.txt` |
| `archive/2026-12-23-proto-air-field` | 原型：换气表整片水共用一张，问到哪画到哪，看到一口气能游到的地方为止（`AirField`）；封顶水洞的场景 ZZ1～8，计时的 YY1～4 | 封顶水洞 8 个洞口全对（现在错 3 个），49 次重搜路价不差，场景里画表时间少一半多；代码多三百多行，WB9 更容易来回（来回走 2026-12-24 修好了，6b7e74b）。已照它写成正式代码（2026-12-24） | `docs/data/shared-air-table-2026-12-23.txt` |
| `archive/2026-12-20-debug-replay` | 调试工具：在实测留下的世界上，把 `trace.jsonl` 里的全量搜索原样重搜（`HELPERBOT_REPLAY`、`HELPERBOT_MAX`），按步子种类拆估计短了多少；实验开关 `HELPERBOT_AIRWALK`（脚下没东西不许白走） | 49 次撞上限剩 14 次；实验开着剩 3 次 | `SWIM_LIMIT` 11.15，`docs/data/replay-limits-2026-12-20.txt` |

更早撤回的改动用标签留着：`te11-halves-patch`（2026-12-01，TE11 那次只盖住症状的改法，见 `DEV_GUIDELINES` 第 3 节）。

## 2. 旧分支

都已经合进 `main`，留着没删：

| 分支 | 最后一次提交 | 是什么 |
|---|---|---|
| `async-pathfind` | 2026-11-02 | 寻路放到后台线程（`PERF_BACKLOG` 第 4 项） |
| `experiment/water-cost` | 2026-11-01 | 实验：陆地比水优先 |
| `underwater` | 2026-11-04 | 水下的一批改动 |
| `water-cost-real` | 2026-11-04 | 挖穿地板落进下面的水：路线知道自己的洞 |

## 3. 地形文件 `scenes/`（进 git）

| 文件 | 来源 | 用在 |
|---|---|---|
| `glow-squid-pocket.bin` | 玩家存档（2026-11-21） | WB5 等 |
| `glow-ocean-stuck.bin` | 玩家存档（2026-12-03） | WB7 |
| `kind2-big.bin` | 种子 18049787748125 重新导出，x -60～170、y -30～100、z -330～-10（2026-12-13） | 第一类 ② 的复现（KX1，在 `archive/2026-12-13-debug-kx1`），以后修第一类要做成回归场景 |

## 4. 实测文件夹 `soak/`（不进 git，约 1.3 GB）

每次真实世界实测一个文件夹（世界、日志、报告），`scripts\clean-soak.ps1` 能清，**现在都留着**。查 bug 用到的数和结论已经抄进 `docs/data/` 和对应的文档，所以清掉也不丢结论，只是没法再翻原始日志。

| 文件夹 | 日期 | 结论记在 |
|---|---|---|
| `trial`、`compare-realtime`、`queue-test`、`watchdog-before`、`watchdog-after` | 11-21～11-22 | 早期实测、看门狗前后对比（`BUGS.md` 11 月的行） |
| `glow8-*`、`glow-kelp-x3`、`kelp-measure`、`kelp-retry`、`simple-ink` | 11-22 | 发光墨囊、海带的早期实测 |
| `glow_ink_sac-1206-2016`、`profile-glow`、`profile-glow24`、`trace-glow`、`trace-glow-measure` | 12-06 | 性能分析、挖掘搜索撞上限（`BUGS.md` 12-06） |
| `air-glow24`、`exp-glow24`、`formal-glow24`、`now-glow24`、`places-glow24`、`reuse-glow24` | 12-07 | 按节点的气、代价图复用、多目标（`BUGS.md` 12-07） |
| `price-glow24`、`rules-glow24`、`gap1`、`swim1～3-glow24`、`debug*-glow24` | 12-08 | 游泳型撞上限的分类（`archive/SWIM_LIMIT_2026-12-09.md`） |
| `corner-glow24` | 12-10 | 修墙角以后的复测（`SWIM_LIMIT` 第 7 节，`docs/data/corner-soak-2026-12-10.txt`）。03 局的日志里有第一类 ② 那片海的原始记录。**49 次重搜（`archive/2026-12-20-debug-replay`）要用它的 4 个世界，这一轮整理（`archive/REWORK_2026-12.md`）做完之前别清** |
| `export-kind2` | 12-13 | 只为导出 `kind2-big.bin` 起的一个空服务器，世界没用了 |

## 5. 做完了的文档和清单 `docs/archive/`（2026-12-24 挪进来的）

只当历史看，不再更新。

| 文件 | 是什么 | 为什么归档 |
|---|---|---|
| `代价图演示.html` | 给玩家看的演示页，讲粗格代价图 | 演示的算法 2026-12-02 删了，换成逐块算的 `BlockMap` |
| `WORKSTATIONS_NOTES.md` | 高炉、切石机、锻造台、酿造台那次实验的思路 | 分支早删了；以后重做这一块时参考 |
| `PERF_SPIKES.md` | 偶发的单刻尖峰，待查 | 数是寻路还在主线程上时量的，要查得重新量 |
| `BARITONE_LESSONS_2026-12-15.md` | 从 Baritone 提交历史里找坑 | 查完了，结论进了 `BUGS.md`；原始记录在 `docs/data/baritone-lessons-2026-12-15.txt` |
| `TRAVEL_ESTIMATE_PLAN.md` | 赶路估计为什么重做、怎么做的 | 2026-11-23 做完了；TE 尺子场景的来历在里面 |
| `CODE_REVIEW_2026-12-27.md` | 7 个小模型把整个项目对着准则读了一遍，核对后留下的 60 条 | 2026-12-27 做完了；没做完的两条在 `BUGS.md`，文件开头写了是哪两行 |
| `REWORK_2026-12.md` | 从底往上整理那一轮的问题总表 | 第 0～6½ 步做完了，剩下的两步在 `ROADMAP.md`（2026-12-29 挪） |
| `SWIM_LIMIT_2026-12-09.md` | 水下搜索撞上限：分类、量的数、试过的办法 | 都修了；代码注释里的“SWIM_LIMIT 11.12”这种编号指它（2026-12-29 挪） |
| `UNDERWATER_PLAN.md` | 水下怎么做，按日期记的规矩 | 2026-11-04 收尾；没解决的小问题在它的“已知遗留”（2026-12-29 挪） |
| `PERF_DONE.md` | 做完了的优化和新动作，2026-11-02 的测量 | 从 `PERF_BACKLOG.md` 挪出来的，编号照旧（2026-12-29） |
| `soak-simple.txt` | 11-22 的一份实测清单（发光墨囊、海带干，各三个新世界），原来在 `scripts/` | 没有脚本用它；要再跑，用 `scripts\run-soak.ps1` 指到这个文件 |

## 6. 别人的代码，只看不抄：`refs/`（不进 git）

| 文件夹 | 是什么 | 怎么用 |
|---|---|---|
| `refs/baritone` | Baritone 主仓库的完整克隆（2026-12-26），检出在 `1.21.11`，跟咱们的游戏版本一样（它自己的默认分支是 `1.21.4`） | 寻路在 `src/main/java/baritone/pathing/`。别的分支不用切，`git -C refs/baritone show origin/<分支>:<文件>` 直接看；`builder-2` 的 `src/main/java/baritone/builder/README.md`、`PLAN.md` 讲了“带着整个世界去搜”为什么行不通。没了就重新克隆：`git clone --branch 1.21.11 https://github.com/cabaletta/baritone.git refs/baritone` |

以前看的服务端分支 Automatone 1.20 在项目外面：`E:\MC\ModDev\refs\pathfinding\automatone-1.20`。Baritone 是 LGPL-3.0，只学做法，不抄代码。

## 7. 从准则里挪出来的旧事

规矩还在 `DEV_GUIDELINES.md`，这里只留它们的来历（2026-12-27 精简时挪的）：

- **草稿、测试服只放 `work/`**：2026-12-24 测试服放在 C 盘临时文件夹，忘了清，一个晚上攒了 9.4 GB，是玩家先发现 C 盘少了 10 GB。
- **提交前派小模型查一遍**：2026-12-26 试的那次用了 13 万 token、两分半，报 7 条，5 条要改，另漏了 4 处旧注释旧文档。
- **小模型不许在后台留命令**：2026-12-27 有一个留下一条写错的搜索命令，把整个 D 盘搜了四十多分钟才被玩家发现。
- **先量，再下结论**：估计为什么偏高，猜错过两次（TE5、TE8），Z7“窗口边上的赶路估计”也猜错。
- **比较的数要出自同一次运行**：两次运行走的出口不一样，混着比，算出一个“来源不明的 29 刻”，差点为它改代码。
- **量真出问题的样本**：2026-12-08 拆了“能找到路的”搜索，修完撞上限一次没少；真撞上限的大多是游泳型，重跑也找不到路（`archive/SWIM_LIMIT_2026-12-09.md`）。
- **不为一个场景单开口子**：冰下池塘开过三个（路线的洞、`Escape.fromAbove`、洪水搜索只许挖冰），分在三处（`archive/SWIM_LIMIT_2026-12-09.md` 11.1a，头尾两个 12-18 删了）。
- **删之前查它盖着什么**：代价图里“往上一格按走算”是错的，删掉以后，从矮方块（土径、半砖）那一格就出不来了，路 57 刻估成 348（2026-12-22，TE23）。
- **挑之前问合不合格**：桥头的搜索先挑中“拿剩下几块再往前搭”，再因为会停在半空砍成 0 步，排在后面、近几十格的路没人看，就放弃了（PP4）。
- **报警先确认是不是检查算错**：路过保护区时，出口被当成“到了、剩 0”，检查一直报估高，其实估计是对的（`PathGoal#done`）。
