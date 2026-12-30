# 整个项目对照准则查一遍（2026-12-27）

7 个小模型分头读完了全部主代码、遥控模组、测试场景、脚本和现行文档，对着 `docs/core/DEV_GUIDELINES.md` 查，共报了一百二十多条。
重复的并在一起，我逐条或抽样回代码核对过，下面是留下的 60 条。

**2026-12-27 做完，归档。** 有 ✅ 的都改了。没做完的不在这里跟，去处：
- 2（掉落物吸不进来就干等）：`BUGS.md` 2026-12-19，“玩家往它包里塞了四组地狱岩”那行，玩家先搁着。
- 59 剩下的一半（`Air#digPenalty`）：`BUGS.md` 2026-12-27，“紧贴着栅栏站”那行，一起修。
- 44（几个小记号没进 `Memory`）：不改，记在 `ARCHITECTURE.md`“清单和寿命”。

做的时候看出来的：
- 11：掉落里抄了 4 遍的那条公式其实是多余的，后面 `sureTrials` 要的次数总比它多，删掉就行。
- 40：采集任务里“自己走回玩家身边”那一段也没人走了（一单结束后的回程归 `AcquireTask`），一起删了。
- 34、35：有几处之前改文档、搬代码时已经好了。

- “核对”一栏：✔ 我看过代码，属实；◐ 属实，但眼下碰不到或影响很小。
- 行号是提交 `11f94a2` 之后那一版的（查的时候冻结的拷贝）。

## 一、真的会出错（7 条）

**2026-12-27：1、3、4、5、6、7 已修；第 2 条玩家说先搁一搁（`docs/bugs/BUGS.md` 2026-12-19 那行）。**

| # | 在哪 | 问题 | 核对 | 建议 |
|---|---|---|---|---|
| 1 ✅ | `scripts/soak-gui.ps1`:607（603、613、614 同样） | 路径里混进了制表符，`soak\trace.jsonl` 写成了 `soak⇥race.jsonl`。实测窗口的“详细记录”按钮永远说没有记录 | ✔ | 改 4 处 |
| 2 | `task/DropFetch.java`:145 | 站到掉落物旁边却吸不进来（比如背包满了），会一直站着等，直到东西消失（约 5 分钟）。只打一条“异常”日志，不会换别的做。采集自己查背包满，打猎和放工作台不查 | ✔ 补方块那种 12-19 已记在 BUGS，是同一个根；Z7 偶发也是干站在这里 | 等够了还没吸进来就先不管它；第 7 步本来就有这条 |
| 3 ✅ | `game/StructureIndex.java`:336 | 结构名字拆成词时用了 `Set.of`，有重复的词就抛异常，整张结构表建不起来。原版没有这样的名字，别的模组可能有 | ✔ | 换成同文件里现成的 `words()` |
| 4 ✅ | `test/Scenarios.java` E5 | 场景把服务器视距改成 3，机器人中途死了就不改回来，后面的场景全在 3 下跑 | ✔（我昨天写的） | 在统一收尾处恢复 |
| 5 ✅ | `test/Scenarios.java`:2631（W46）、1225（LV2） | 检查不严：W46 标题要“说明到不了”，只要结束就算过；LV2 一开始就失败也算过 | ✔ | 补上条件 |
| 6 ✅ | `test/Arena.java`:100 | 场景文件要是被截断，读到末尾会死循环 | ✔ 只有文件坏了才会 | 读到末尾就报错 |
| 7 ✅ | `task/GatherTask.java`:322 | 比“捡地上的”和“再挖一个”哪个便宜时，把已知到不了的方块也算进去了，可能误以为捡东西太贵 | ✔ 影响小 | 把下面几行的过滤提前 |

## 二、同一件事写在两处以上（准则第 1 条）

| # | 在哪 | 问题 | 核对 | 轻重 |
|---|---|---|---|---|
| 8 ✅ | `task/HuntTask.java`:220 与 `task/DropFetch.java`:107 | 比较“打猎”和“捡东西”时，一个按每格 5 刻算路，一个按真实走路速度（约 3.6 刻），注释却说是同一把尺子 | ✔ | 以后容易出错 |
| 9 ✅ | `knowledge/CraftPlanner.java`:872 与 1708 | “从地面挖下去要多久”整段写了两遍，连写死的 80 格上限都一样 | ✔ | 以后容易出错 |
| 10 ✅ | `knowledge/CraftPlanner.java`:461、480、1151、1163、1235、1243 | “要做几次”的取整公式写了 6 遍，合成、烧炼的用时也各写几遍 | ✔ | 以后容易出错 |
| 11 ✅ | `game/DropAnalysis.java`:384、421、446、461 | “试几次才算不掉”的公式写了 4 遍，掉落率的查法有现成的 `rate()`，有两处没用 | ✔ | 以后容易出错 |
| 12 ✅ | `knowledge/CraftPlanner.java`:1408 与 `knowledge/WhereFrom.java` | “世界里能拿到什么”推算了两遍 | ◐ 两处都在，细节没逐行比 | 以后容易出错 |
| 13 ✅ | `knowledge/CraftPlanner.java`:630 与 1055；1168 与 1279；1311、1414、1431、1608 | 选采集工具、“还缺几个”、“这种怪能不能猎”各写了两到四处，后一种几处口径还不一样 | ✔ 口径不同是不是有意，要问 | 以后容易出错 |
| 14 ✅ | `task/GatherTask.java`:941 | 0.95 写死，隔几十行就有名字 `SURE_DROP_RATE` | ✔ | 小整理 |
| 15 ✅ | `task/HuntTask.java`:755 | 提示文字里写死“8 格”，数字在 `Budgets.Hunt.CLOSER` | ✔ | 小整理 |
| 16 ✅ | `Habitat.arrived(…, 16, …)` | 16 写在打猎、采集、装水、放工作台四处 | ✔ | 小整理 |
| 17 ✅ | `task/` 里四个 `count(Inventory)` | 原版有现成的 `countItem`，另外两处已经在用 | ✔ | 小整理 |
| 18 ✅ | `task/DropFetch.java`:234 与 253；`task/Explorer.java`:190 与 212 | 拾取范围、“再走几处”的公式各写两遍 | ✔ | 小整理 |
| 19 ✅ | `bot/Body.java`:36 与 `MovementController.java`:411；`bot/BotPlayer.java`:713；`bot/Perf.java` 四处 | “脚在哪一格”、“任务要不要这样东西”、合计，都有现成的又写了一遍 | ✔ | 小整理 |
| 20 ✅ | `path/AirField.java`:239 与 `path/Flood.java`:54 | “头上的空气会不会马上被水灌满”写了两遍，是为了快 | ✔ | 至少两边互相注明 |
| 21 ✅ | `path/LocalPathfinder.java`:859 与 `path/Snapshot.java`:158 | 边上多看 4 格，两处各写一个 4 | ✔ | 小整理 |
| 22 ✅ | `path/LocalPathfinder.java`:1055、196、1296 | “在水下待了多久”写了三遍，靠注释保持一致 | ✔ | 以后容易出错 |
| 23 ✅ | `path/PathGoal.java`:143 | 给目标加条件的几个方法里，`anywhereFrom` 没把范围那些一起带过去（准则第 1 节专门说过） | ◐ 现在三处用的都没有范围 | 以后容易出错 |
| 24 ✅ | `test/Scenarios.java` H5、NE1、PP2；ST3～ST10；WB10、WB11 | 现成的 `farTrip` 又手写三遍；一样的坑、水池各搭各的 | ✔ 抽查 | 小整理 |

## 三、写死的数，该进 `rules/`

| # | 在哪 | 问题 | 核对 |
|---|---|---|---|
| 25 ✅ | `path/Air.java`:258 | 留气的规矩 `× 1.25 + 40`，所有水下决定都用它，却没有名字 | ✔ |
| 26 ✅ | `path/LocalPathfinder.java`:53 | 三档窗口的大小写在类里，别的搜索范围都在 `Budgets` | ✔ |
| 27 ✅ | `bot/WalkStep.java`、`PillarStep.java`、`MovementController.java`:1616 | 跑、跳、游的饥饿消耗写死；游泳那个 `GameFacts` 里已经有 | ✔ |
| 28 ✅ | `bot/Body.java`:358 | 摔伤的 3 格写死，`GameFacts.SAFE_FALL` 就是它 | ✔ |
| 29 ✅ | `task/OutOfReach.java`:28 | “离开 100 格就忘” | ✔ |
| 30 ✅ | `knowledge/CraftPlanner.java`:1622 | 一天 24000 刻写了两次 | ✔ |
| 31 ✅ | `path/moves/MoveRules.java`:26；`path/Escape.java`:29；`path/MineSpot.java`:19；`task/Station.java`:189 | 摔伤的代价 10、往上看 64、够得着留 0.3、高度差 8 | ✔ |
| 32 ✅ | `test/Scenarios.java` 约 50 处 | 搜索上限、站立高度写死，没用常量的名字 | ◐ 有些是故意的 |

## 四、注释和文档过时、放错位置

| # | 在哪 | 问题 | 核对 |
|---|---|---|---|
| 33 ✅ | `Hands`:211、271；`MovementController`:534；`RouteSearch`:236；`LocalPathfinder`:99、1969；`MineSpot`:130；`StructureIndex`:372；`Station`:187；`GatherTask`:79、134；`Scenarios` 几处 | 说明挂在别的方法上面，或者孤零零没有主人 | ✔ 抽查 6 处都对 |
| 34 ✅ | `MoveRules`:13、`Loot`:18、`Estimates`:14、`Budgets` 三处 | 指向已经改名、搬走的类和方法（`Vanilla`、`checkDrop`、`knowledge/…`） | ✔ |
| 35 ✅ | `docs/core/ARCHITECTURE.md`:182，`docs/bugs/BUGS.md` 11-14、12-19 两行 | 提到的名字代码里已经没有（`avoidUntil` 搬了家、`SAME_POCKET`、`PLACE_COST`） | ✔ |
| 36 ✅ | `docs/tests/REGRESSION_TESTS.md` | M1、D1、H1～H3 一个编号用在两件事上；S1 写的是“死胡同”，代码里是“跨过沟” | ✔ |
| 37 ✅ | `scripts/run-sweep.ps1`:4、32；`scripts/trace.ps1`:14 | 说会写的文件其实不写；找的日志早没有了；类型清单少了新加的几种 | ✔ |
| 38 ✅ | `docs/archive/LAUNCH_CHECKLIST.md`:74，`docs/SOAK*.md` | 少写了按正常速度跑实测的开关（`-RealTime`） | ✔ |

## 五、没人用的

| # | 在哪 | 问题 | 核对 |
|---|---|---|---|
| 39 ✅ | 30 个文件 | 没用的 import 72 个（用脚本数的；一部分只有注释提到） | ✔ |
| 40 ✅ | `GatherTask` 两个、`HuntTask` 一个构造函数 | 没人调用 | ✔ |
| 41 ✅ | `BotPlayer`:172 `awardKillScore`；`Perf.total()`；`Sight.canHitFrom` 的 `self` 参数；`RouteSearch`:466 的 `own-question`；`SoakRunner` 两个字段；`PathStep`:36 重复的参数 | 没用，或者永远走不到 | ✔ 前四个核对过 |

## 六、按准则可以商量的

| # | 在哪 | 问题 | 核对 |
|---|---|---|---|
| 42 ✅ | `bot/RouteSearch.java` | “改用全量搜索、先去补方块、换气没用不去”这些决定只写日志，没记详细记录 | ✔ |
| 43 ✅ | `knowledge/CraftPlanner.java` | 拉黑、挑工具的决定没记详细记录（只记了最后比较的几条路） | ✔ |
| 44 | `task/HuntTask.java`:98、`GatherTask.java`:303 等；`BotPlayer`:521 | “试过没有”“追了多久”放在类里，没进 `Memory` | ◐ 只活一个任务，漏不出去 |
| 45 ✅ | `game/StructureOdds.java`:217 | 停服时后台线程不等它结束，极少数情况会把旧世界的表写进新世界 | ◐ 只有单机反复开关存档才可能 |

## 七、报了，但核对下来不对或不算的

| 小模型说 | 实际 |
|---|---|
| 往上游的速度 0.175，注释算出来是 0.135，对不上 | 注释后半句写了：留下 0.135，当刻再推 0.04，走 0.175。没错 |
| 大多数代码注释是中文 | 3225 段注释里只有 4 段带中文，都是在引用游戏里的原话 |
| 挖沙砾时把挖不动的当 0 刻 | 那里只会是沙子、沙砾这种会掉的方块，没有挖不动的 |
| 窗口底下没加载时当成有地 | 只会让估计偏低，准则允许 |
| 边走边想的下一段，换气时窗口没放大 | 换气的路找到就是通到底的，不会有“下一段” |
| 打猎把同一个水洞里的几只一起算到不了 | 有意的，注释写了理由，准则里也有 |
| “值不值得走”“该不该换气”在内核外面判断 | `RouteSearch`、换气层本来就算内核 |

## 八、2026-12-27 第二轮（6 个小模型反过来找“已经集中、文档没记”的，顺带看到的）

该记的已补进 `docs/core/ARCHITECTURE.md`“每件事只问谁”和测试一节。下面是顺带看到的重复，都回代码核对过，没改。

| # | 在哪 | 问题 | 轻重 |
|---|---|---|---|
| 46 ✅ | `task/ScoopStep.java` `travel` | 去远处走不动时没问 `Stuck.here` | 可能真出错，已进 BUGS.md |
| 47 ✅ | `task/ScoopStep.java` `map` | 重试时没重新计时（`Explorer#restartClock`） | 可能真出错，已进 BUGS.md |
| 48 ✅ | `task/GatherTask.java` `way` 与 `task/HuntTask.java` `way` | “搜到的这条路到了哪个目标”挑法各写一遍（一个比离终点，一个比离自己） | 以后容易出错 |
| 49 ✅ | `HuntTask` `explore` 与 `ScoopStep` `travel` | 去远处半路受阻再出发，各写一遍；采集另有自己的计数 | 以后容易出错 |
| 50 ✅ | `GatherTask` `startTravel`、`HuntTask` `headFor`、`ScoopStep` `headFor` | “按该在的高度走去那里”三处一样的写法（含第 16 条的 16） | 小整理 |
| 51 ✅ | `task/MineCost.java`:78 与 `knowledge/CraftPlanner.java`:838 | “干着干还是潜下去干”的分支各写一遍，只有 `Air.diving` 是共用的 | 以后容易出错 |
| 52 ✅ | `game/MobDrops.java` `buildSpawns` | 自己翻群系刷怪表，没用 `Spawning.spawns` | 小整理 |
| 53 ✅ | `DropAnalysis` 两处、`CraftPlanner` 两处、`Station`、`Digging` | “要合适的工具才掉”这一句写了 6 遍 | 小整理 |
| 54 ✅ | `BotPlayer`:568、615、618，`HuntTask`:710 | 站着打不打得到，用原版两个方法拼；`Sight.canHitFrom` 公开了却没人在外面用（并第 41 条） | 小整理 |
| 55 ✅ | `scripts/` clean-soak、soak-check、stop-soak、soak-gui | “这个进程还是不是我们的”同一段抄了 4 份 | 以后容易出错 |
| 56 ✅ | `run-soak.ps1` | 开跑就编译，不看场景或别的实测是不是还在跑；只有实测窗口会先拦 | 以后容易出错 |
| 57 ✅ | 遥控器 `ChunkMapScreen`、`ItemPickerScreen` | 分辨“点一下”和“拖动”各写一遍 | 小整理 |
| 58 ✅ | `Scenarios.java` | “规划失败：…”那句抄了 7 遍；H5、NE1 手写的赶路不看走没走失败（并第 24 条） | 小整理 |
| 59 ◐ | `path/Air.java`:200 `digPenalty` 与 `Foothold.surfaceFeet` | 泡在水里的高方块（含水楼梯、栅栏）那一格，一个当站着、一个当浮着；搬 `Foothold` 时小模型看到，以前就这样，没实测 | ◐ 少见 |
| 60 ✅ | `path/BlockMap.java`:1098 `floorIn` | 照 `Foothold.floorHeight` 又写了一份简化的（估计用，只看方块），改一边要想着另一边 | 以后容易出错 |

报了但核对下来不算的：代价图挖一块没算风险价（估计只许偏低，允许）；出岩浆用 `floorHeight` 没用 `footing`（那里就是找能站的岸）；`Guard.breakRiskCost`、`comingDown` 只看上面一块（一个是固定加价，一个还要看正在掉的，问的不是同一件事）；用、装失败只记日志不说（还会重试，最后放弃时会说）。
