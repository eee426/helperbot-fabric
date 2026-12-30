# 测试和详细记录的类

总图和“每件事只问谁”在 `../ARCHITECTURE.md`。

## 测试 `test/`

`scripts\run-scenarios.ps1` 在全新的超平坦世界里自动搭场景、跑完写报告，见 `REGRESSION_TESTS.md`。

| 文件 | 作用 |
|---|---|
| `Scenarios` | 全部场景（340 个），编号和 `REGRESSION_TESTS.md` 对应 |
| `Scenario`, `Arena`, `ScenarioRunner` | 一个场景的定义；它在测试世界里的那块地；一个接一个跑、写报告、关服 |
| `FightExam` | 打架用的数跟游戏对答案（TH1～TH4）：箭会不会中、怪走多快够多远、脚下的地两头查（它说能走的真能走，寻路说能走的它也走得成）、别的飞行物飞到哪 |
| `BodyExam` | 身体的框（`BodyBox`、`Foothold#spot`）跟游戏自己的碰撞对答案：出题考（BB1），真身体站一遍（BB2） |
| `SoakRunner` | 真实世界的批量实测，见 `SOAK.md` |
| `SceneExport` | 把存档里的一块地形导出成 `scenes/` 里的文件（环境变量 `HELPERBOT_EXPORT`） |

写场景时有这些现成的，都在 `Scenarios` 里（除了写明的），先找再写：

| 要做什么 | 用什么 |
|---|---|
| 摆地形 | `Arena` 的 `set`、`fill`、`tree`、`spawn`、`paste`（贴真实存档的一块） |
| 放好机器人；给东西；附魔工具；受伤挨饿；抗火 | `teleport`；`give`；`efficient`；`hungry`；`fireproof` |
| 只走路，不干活 | 走到附近 `farTrip`，走到那一格 `toCell`；先等场景稳了再开始 `first` |
| 判过没过 | `Scenario.has`；`Context` 的 `ended`、`count`、`logHas`、`logCount`；`staysDry`、`roundTheEdge` |
| 直接问寻路一次 | `searched`、`searchFor`；挖某一块站哪 `mineRoute`；量估计准不准 `ruler` |
| 每一步和计划对时间 | `timeSteps`、`timeDoings`、`dugOnTime`；整趟合计 `timeWay`、`onTime`。背后只有一个钩子（`MovementController.stepTap`），后开的会顶掉先开的 |
| 保护区；岩浆池；地窖；瀑布悬崖；水洞；1×1 的深坑（要放工作台）；顶上封死、空气在旁边的水池 | `protect`、`zoneWithDeadEnds`；`lavaPool`；`cellar`；`cliffWithWaterfall`；`airHole`；`pit`；`inRoofedPool` |
| 隔着沟、没方块过不去的小岛；机器人路上挖一格就往它头上倒水（让它挖不了） | `gulf`；`waterOnItsHead` |
| 打架：换成夜里和普通难度；放一只盯着它的怪；让它站着不动；放在自己的柱子上；活着做完就过，顺便报血和想了几次路 | `fight`；`foe`；`stuck`；`perched`；`fought` |
| 只看怎么样、不判输赢 | `Scenario#measuredOnly` |
| 把气降到刚好要去换；规划不出来时说原因 | `needsAirNow`；`whyNoPlan` |

改了整个服务器的设置（视距、难度、时间之类）要能自己恢复，场景可能中途就结束：放在 `ScenarioRunner` 的收尾里。

### 详细记录 `trace/`

测试时（场景、实测）每个决定连同它的依据写进一个文件，一行一条 JSON：场景是 `run\scenario-trace.jsonl`（每行带场景编号 `ctx`），实测是每份工作的 `soak\trace.jsonl`。别处不开，`Trace.on()` 为假时什么都不做。它只记录，没有任何地方读它来做决定。

| 记在哪 | 类型 | 内容 |
|---|---|---|
| `BotPlayer` | `log`、`body`（每秒）、`bag`（每 5 秒）、`layer`、`breath.*`、`pickup` | 说明日志的每一句；位置、血、气、谁在控制、任务和移动在干什么 |
| `PathJob` / `LocalPathfinder#traceStart`、`#traceEnd` | `search.start`、`search.end` | 每次搜路：从哪、到哪、窗口、气、方块；搜了多少格、到上限还是搜完、离目标最近到过哪、还差多少、路线 |
| `Fight` | `fight.*` | 去清谁、多远、剩多少血（`start`、`end`）；让开了一步（`aside`，不写进日志） |
| `MovementController` | `move.*` | 去哪、找到的路线、借走和还回（`borrow`、`giveBack`）、离开路线和接回去（`off`、`rejoin`）、每一步用了多少刻（和计划的比）、气剩多少（和计划的比）、对账对不上的（`off`）、到了、失败（连同这一趟的计数）、重新规划 |
| `AcquireTask` / `CraftPlanner#traceOptions` | `plan` | 计划；每个物品考虑过的每种做法和估价，没选的为什么（`skipped` 是下限已经比最好的贵） |
| `BotPlayer#leaveLava` | `lava.look`、`lava.end` | 泡在岩浆里：看到的岸在哪、要游多久；出来时过了多久、剩多少血 |
| `HuntTask`、`GatherTask` | `hunt.*`、`gather.*` | 挑目标时看到的每个候选、估价或被排除的原因、选了谁；一次找所有目标的路，结果 |
| `Expedition` | `expedition.givenUp` | 去远处群系或结构，半路受阻几次以后放弃：去哪、为什么 |
| `Trace.remember`（各处） | `memory` | 往 `memory/` 的清单里放了什么、在哪、为什么 |

筛选：`scripts\trace.ps1`（按类型、场景、时间、字段值，原样打印）。新加一个“做决定的地方”，就在那里记一条，依据写全。
