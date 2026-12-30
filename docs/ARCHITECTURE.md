# HelperBot 架构

> 最后更新：2026-12-29（对着当天的代码核过；各类的职责表随改动更新）。开发时怎么做、为什么，见 `DEV_GUIDELINES.md`；这份只讲**东西在哪、问谁**。

服务端约 3.79 万行（149 个文件，其中测试 `test/` 约 8,100 行），客户端遥控器约 1,300 行。服务端分 5 层。**上层只调用下层，下层不知道上层的存在。**

**每一层有哪些类、各管什么**，分在四份里，用到哪层读哪份：

| 层 | 看 |
|---|---|
| ① 入口、② 任务、③ 知识 | `arch/TASKS.md` |
| ④ 身体：每刻的优先级、打架、保护区里的灵魂状态、搭路的方块、移动 | `arch/BODY.md` |
| ⑤ 底层：寻路 `path/`、规则 `guard/`、数据 `rules/`、清单 `memory/`、游戏接口 `game/` | `arch/BASE.md` |
| 测试 `test/`、详细记录 `trace/` | `arch/TESTS.md` |

每条任务链实际怎么走、每个函数被测试跑过多少，看 `HelperBot 行为图.html`。

```
 玩家
  │  /bot 指令、右键打开背包、客户端遥控器（H 键）
  ▼
┌──────────────────────────────────────────────────────────┐
│ ① 入口层   HelperBot, command/BotCommands, BotInventoryMenu │  听玩家说什么
└──────────────────────────────────────────────────────────┘
  │ 创建任务
  ▼
┌──────────────────────────────────────────────────────────┐
│ ② 任务层   task/*                                          │  "要做什么"
│   AcquireTask（总指挥）→ GatherTask / HuntTask / CraftStep  │
│     / SmeltStep / UseStep / ScoopStep                      │
└──────────────────────────────────────────────────────────┘
  │ 查资料                          │ "走到那里""挖这块""放这块"
  ▼                                 ▼
┌───────────────────────┐   ┌──────────────────────────────┐
│ ③ 知识层 knowledge/*   │   │ ④ 身体层  bot/*               │  "怎么做"
│ 东西从哪来、怎么做出来 │   │ BotPlayer：生存优先级         │
│ （只读游戏数据）       │   │ MovementController：走/挖/放  │
└───────────────────────┘   │ Hands：挖和放  Body：物理     │
                            └──────────────────────────────┘
                                    │ 找路           │ 能不能挖/放
                                    ▼                ▼
                            ┌──────────────┐  ┌──────────────┐
                            │ ⑤ 寻路 path/* │  │ ⑤ 规则 guard/*│
                            └──────────────┘  └──────────────┘
```

上面几层只能往下用，不能往上用（2026-12-27 按代码核对过，没有违反的）：

| 这一层 | 可以用 | 不能用 |
|---|---|---|
| ② `task` | 下面全部 | |
| ③ `knowledge` | ⑤ | `bot`、`task` |
| ④ `bot` | ⑤、`memory` | `knowledge`、`task` |
| ⑤ `path`、`guard`、`game`、`rules` | 互相可以用，例如 `Guard`（能不能挖）要问 `path/Flood`（岩浆会不会流进来），寻路也要问 `Guard`；`rules` 只放数字和清单，谁也不用 | `knowledge`、`bot`、`task`（下面两个例外） |

- `game` 的例外：背包界面和 `game/mixin` 是游戏反过来找机器人的地方，要认得 `BotPlayer`；`BiomeHints` 用了 `knowledge/Habitat` 的分层名字。
- `memory` 只存东西，所以放得下任务层的 `Explorer`、`OutOfReach` 和身体层的 `Loot`；用它的是 `bot` 和 `task`。
- `trace` 只记录，谁都可以往里记，它不用别的层。

下层要用上层的东西时，把它放到下层：`bot/BotTask` 是身体层定的接口，任务层来实现；`guard/InDimension` 是规则层定的接口，`path/Snapshot` 来实现；`path/moves/Recipe` 是动作用的词（要什么、做什么），`LocalPathfinder.Doings`（规划）和 `moves/AtLeast`（估计）各实现一份。各层都可以用 `HelperBot.LOGGER`，它只是日志，不算依赖。

### 三个内核

能不能到、怎么做最省、现在保不保命，各只有一个地方回答（见行为图的“寻路内核”“规划内核”和“换气”）：

| 内核 | 回答 | 在哪 |
|---|---|---|
| 寻路 | 能不能到、走哪条路 | `path/LocalPathfinder`（A*、洪水），`bot/RouteSearch` 选搜索方式、读结果 |
| 规划 | 拿到 N 个某物最省时间的一串动作 | `knowledge/CraftPlanner` |
| 反射 | 出岩浆、换气、自卫、吃东西 | `bot/BotPlayer` 的 `leaveLava` / `breathe` / `tryEat`，自卫在 `bot/Fight` |

内核外面的代码不自己判断“到不了”“做不出”（`DEV_GUIDELINES.md` 第 3 节）。

### 一趟路谁说了算

**任务只说两样：去哪（`PathGoal`）、哪种模式（`Mode`，下单时选的）。怎么走全归寻路**，挖矿、打猎、捡东西、打架走的是同一套，谁也不另加。觉得哪条不对，改共用的那条。

| 规矩 | 在哪 |
|---|---|
| 能不能挖、能不能放 | `Guard.canBreak`、`Placement` |
| 能不能站、危不危险 | `Foothold`、`Guard.isDangerous` |
| 往下能跳多高、一趟路摔得起多少血 | `Mode#maxDropFor`、`Mode.spareHealth` |
| 跑不跑、多不愿意挖、离岩浆多远 | `Mode` |
| 气够不够 | `Air.enough` |
| 几条路里选哪条：都换算成时间，挑最少的 | 真的时间 `MoveTimes`、`BreakTimes`；不是时间的也折成时间：掉 1 点血、用掉 1 块方块（`Estimates.Moves`）、挖开有风险的地方（`Guard.breakRiskCost`） |
| 没走成，还去不去 | `OutOfReach` |

### 每件事只问谁

这是单一事实来源（single source of truth）的索引。写代码前先查：下面每件事只有一处回答，直接问它，**别自己另写、别在外面再加减一点**。表里没有的，看 `arch/` 里那一层的类表，再按关键词搜代码。

这些函数按职责分在各自的类里，不集中成一个工具类；什么能放进一个类，写在那个类开头的注释里。什么时候该把一个函数提升成公共的，见 `DEV_GUIDELINES.md` 第 1 节；提升以后在这里加一行。

| 想知道什么 | 问谁 |
|---|---|
| **站位和目标** | |
| 站在哪能挖到这一块；手多长 | `MineSpot.reachGoal`；`MineSpot.reach` |
| 站在这一格够不够得着某样东西（挖、装、打、捡都是） | `InReach`：只描述机器人这边是什么、目标在哪、距离多少，判断和范围都由它推出来 |
| 不挖不放，从这格走得到旁边那一列吗、落在哪一格（走、上半格、跳、落） | `path/moves/OnFoot#into`，连脚多高一起给：寻路、打架的脚下（`bot/Ground`）都问它。能不能站、多高它去问 `Foothold`；另外不肯进哪些格、肯往下多深，由来问的说 |
| 规划落脚点时机器人多高多宽；站哪能打到它；从现在站的地方打不打得到 | `MineSpot#standing`；`Sight.attackSpot`；`Sight.canHit` |
| 给目标加条件，或者“或”上别的地方，或者说它哪儿都可能成立 | `PathGoal.and`、`orAlso`、`withReach`、`anywhere`、`anywhereFrom`：没说的都照原来那个目标（背后是 `GoalLike`），范围、“别处多远”、“到这算不算完”会一起带过去；手写新的 lambda 就全丢了 |
| 一堆目标里有没有到得了的、是哪个（不挖） | `MovementController#findWay` 配 `PathGoal.anyOf`，一次搜完，别一个一个试；搜到的路到了哪一个，`wayReaches` |
| 目标在哪成立（估计要靠它） | `PathGoal` 的 `reach`（目标周围多远都算）、`elsewhere`（别处至少多远，0 是哪儿都行）、`done`（到这里这一趟算不算完） |
| 手上的路线是不是去现在这个目标的 | `MovementController#routeReachesGoal` |
| 离开了手上的路（被推开、掉下去、打完架），能从哪几格接着走 | `Route#joins`；接回去是移动自己的事（`offRoute`），别处不用管 |
| 这里是不是保护区；走出去往哪走 | `ProtectionZones.isProtected`；`ZoneExit` |
| 附近没有，去远处找：去哪，半路走不动怎么办 | `Expedition`，三种步骤都用它；工作台找陆地是自己的（`Station`，只有探索点这一种） |
| 去远处，走到哪、怎样算到 | `Habitat`：走到哪 `target`，怎样算到了 `arrived`，高度准不准 `heightKnown`；到没到地面上 `onSurface` |
| 要暂时绕开一格 | `MovementController#learnObstacle`（撞上了规划没想到的东西）、`giveUpOn`（同一步反复失败），名单只有这两处写 |
| **水和岩浆** | |
| 这格头在不在水里；脚和头都在水里（能冲刺游泳）；机器人自己的眼睛在不在水里 | `Air.headUnder`；`Air.submerged`；`Air.eyesUnder` |
| 这格能不能呼吸；头上的空气马上要被水灌满吗 | `Air.breathable`；`Air.waterComing`（`AirField` 为了快照着另有一份，改了要一起改） |
| 从这格游到能呼吸要多久 | `Escape`，路线改过的世界里问 `EscapeAfter`；机器人自己现在的，`MovementController#escapeTicks`、`newEscape` |
| 还有多少气；够不够；在水下干好几份活一共要多久（一趟趟上来换气）；在水下挖几块 | `Air.budget`、`fullBudget`；`Air.enough`；`Air.diving`；`Air.divesToMine` |
| 机器人现在的气和冲刺情况，给搜索用 | `MovementController#airProfile` |
| 头在水下许不许挖 | `MoveRules.mayDig` |
| 挖开会不会灌水；水或岩浆从哪边流进来 | `Air.floodsWhenDug`；`Flood` |
| **方块** | |
| 撞不撞；是不是水；能不能穿过去 | `BlockTable.empty`；`BlockTable.water`；`Foothold.isPassable` |
| 危不危险（岩浆、火……） | `Guard.isDangerous`；搜索里问查表的 `BlockTable.dangerous`，答案一样，快 |
| 能不能挖 | `Guard.canBreak` |
| 能不能放 | 这个地方行不行 `Placement`；这种方块让不让用 `Restrictions.isBlocked`；真动手放走 `Hands`：`placeBlock` 两样都问，`place` 不问地方行不行，得自己先问 |
| 什么方块能搭路；包里有几个能用的；够不够一份 | `BuildingBlocks#layable`；`BuildingBlocks.count`；`BuildingBlocks.stocked` |
| 附近哪里有某种方块 | `BlockScanner.find`，由近到远，不加载区块 |
| 这一格加载了没有；有没有顶（地狱）；地面多高 | `Worlds.loaded`；`Worlds.hasCeiling`；`Worlds.surfaceY`（没加载的也能问） |
| 这格进不进得去（空的或者能游的水）；是不是能游的水 | `Foothold.canBeIn`；`Foothold.isOpenWater` |
| 有没有东西托着脚（能不能搭方块、往下挖、挖多快、落没落到底，都由它推出来） | `BodyBox.stands`：脚在这个高度；`Foothold.groundIn`：这格里能踩到的地面有多高；`Foothold.isSupport`：这块方块能不能当上面那格的地 |
| 机器人自己在哪一格、到正中间脚多高（从现在的位置规划，就从这出发） | `MovementController#feet`、`#floor`，背后是 `Foothold.spot`。别拿脚底下那一点取整：贴着栅栏、站在楼梯矮半边、踩在悬崖边上时，那一点不在它能待的格子里。只量大概远近的，用原版的 `blockPosition`；脚泡没泡在水里、岩浆里，看脚底下那一点（`Body#isInWater`） |
| 站得住吗、脚在多高 | 只看一格 `Foothold.floorHeight`；真身体在某一点（不在格子正中间）`Foothold.feetAt`；在水里 `Foothold.swimHeight`（有底就站底上，没底才浮着；真身体要带上自己的位置）；路线要去的那格 `Foothold.footing`（多一种“水还没流到，等等”）；判断目标时 `PathGoal.floorAt`（先用规划给的高度） |
| 挖掉一块以后世界变成什么样；上面会掉下来几块沙砾 | `AfterRoute#dug`；`AfterRoute.topFalling` |
| **要多久** | |
| 挖一块；浮着挖慢多少；头在水里再慢多少 | `BreakTimes`（背后是 `game/Digging`）；`Air.digPenalty`；`Digging#under` |
| 去挖这一块（还没规划）：挖不挖得了、要多久；一路上要挖开多少；连走带挖一共 | `path/MineCost` 的 `work`、`wayIn`：规划和真去采集都问它，埋着的、旁边有空地的一样算；`way`（任务用，见下面“任务挑来源时”），规划走的那段按走法算 |
| 摔下去掉几点血；这点血一趟路一共摔得起多少、一次最多跳几格 | `MoveRules.hurt`，身体和规划都按它；`Mode.spareHealth`、`Mode#maxDropFor` |
| 跳、落、垫、放各几刻；起落每刻多快 | `MoveTimes`；`GameFacts.inAir`，身体和规划都按它 |
| 游一格；游好几格最少要多久 | `Stroke.ticks`；`Stroke.between` |
| 横着走一格最少要多久（粗估远近） | 只算地面 `Moves.acrossOpenGround`；连水里也算 `LocalPathfinder.leastAcross` |
| 任务挑来源时，去方块、掉落物、生物那里大概要多久 | `MineCost.way`，三样都用它，才比得准（直线多远 `Mode#ticks`，加上挖开挡着的；规划内核的直线按走法算，见上面“横着走一格”） |
| 一步按先后做下来要多久、多少气 | `LocalPathfinder.Doings`（步子用 `Recipe` 说） |
| 现在能不能跑；上这一格是不是走楼梯、不用跳 | `Mode#runs`；`MoveRules.stairStep`、`climbsStair` |
| **物品和生物** | |
| 挖它掉不掉要的东西、掉几成；用包里哪件工具 | `DropAnalysis.dropsFrom`、`rate`；`DropAnalysis.toolSlotFor` |
| 这种方块要不要合适的工具才掉东西，手里这件算不算 | `Digging.rightTool` |
| 要做出几个，得合成几次、烧几个 | `RecipeIndex.Craft#times`、`RecipeIndex.Smelt#times` |
| 挖得最快的工具；是不是快坏了、不能再用 | `BreakTimes.bestToolSlot`；`BreakTimes.usedUp` |
| 包里有几个 | 原版的 `Inventory#countItem`，别自己数 |
| 这东西生存能不能拿到、服务器让不让 | `Obtainability.refusal` |
| 有了这些东西，还能做出什么（合成、熔炼、对方块或生物用） | `WhereFrom.made`；一轮轮推到底，`WhereFrom.spread` |
| 这一只能不能打（宠物、有名字的、幼崽……不打）；哪件武器最疼、打一下多疼多久；拿上它；动手打一下，什么时候打才算数 | `MobDrops.mayHunt`；`Attacks.best`，规划和动手都用它；`Fight#holdWeapon`；`Fight#strike`，自卫和打猎都用它（还要几刻才蓄满问 `Attacks.chargedIn`） |
| 怪够得着多远、多久打一下、走多快、什么时候放箭；射来的东西往后飞到哪、打中没有 | `game/Attacks`（只答数） |
| 接下来这样走会不会挨打、掉多少血 | `bot/Threats`，只有打架用 |
| 四周哪里能落脚；从现在的位置（不一定在格子正中间）往那边走一刻到哪，跳起、落下算在里面 | `bot/Ground`，打架走位用，记着这一刻四周的地。走不走得到旁边那列问 `OnFoot`；能不能站、脚多高问 `Foothold`：整格一样高的地一列问一次，楼梯、栅栏、箱子旁边按身体在的那一点问（`feetAt`） |
| 群系里有多少某种方块；刷什么怪 | `BiomeHints.perChunk`、`biomesFor`；`Spawning.spawns` |
| 哪些结构有它；去哪一个 | `StructureIndex.holding`（方块）、`spawning`（生物）；找方块 `StructureOdds.nearestWorthIt`，找生物只比距离 `StructureIndex.nearest` |
| **任务** | |
| 下单的玩家现在在哪 | `BotPlayer#current`：死过、重进过以后，原来那个玩家对象就停在老地方了；跟玩家说话 `BotPlayer#say` 已经用它 |
| 这件东西是不是任务要的；路过捡不捡 | `BotPlayer#taskWants`；`BotPlayer#wantsPickup`（多一样：存一些搭路的方块） |
| 一趟路为什么没走成 | `MovementController#whyFailed`，只有三种（`Why`）：没有路（全搜过了，搜到上限也算）、缺方块、这次没走成（没找到、绕圈、卡住、半路挖不了）。别看失败的那句话猜 |
| 没走成的那个目标，还去不去、什么时候再去 | 走不成就告诉 `OutOfReach#tripFailed`，去之前问 `OutOfReach#covers`；方块、地方、怪、掉落物都是它 |
| 走不出去，是不是被困住了 | `Stuck.here`，只在“去哪都行”的路上问（去远处、找地方放工作台）：近处几个目标都到不了，不等于被困。要说的话在 `Stuck.say` |
| 失败时人在保护区里怎么办 | `AcquireTask#tryLeavingZone` 统一管：走出去重来。各步骤只管报失败 |
| **往哪放** | |
| 数字和清单 | `rules/` 里对应的一份，代码里用名字引用 |
| 运行时要记住的东西（名单、失败几次、试过没有） | `memory/Memory.java` 里按它活多久对应的那一层，不在各个类里另开字段；一趟路的计数进 `Memory.Trip` |
| 任务的移动状态，借出去（出岩浆、换气、打架、补方块）再还回来 | `MovementController#borrow`、`giveBack`：整份收起、整份还回，手上的路和找到一半的路都在里面。移动的状态全在 `bot/Going`，新的加进它 |
| 要问游戏要东西、让游戏做事，用到的又不是稳定的游戏类型 | `game/`：有的先用，没有就在那里加一个我们起名的方法。改完跑 `scripts\check-game-layer.ps1` |

## 出 bug 时去哪找

| 现象 | 多半在 |
|---|---|
| 卡住、走歪、悬空、掉坑 | `MovementController`（走路线、看门狗）、`WalkStep`/`Body`（执行和碰撞）、`LocalPathfinder`（规划）或 `Foothold`（那格能不能站） |
| 水下：憋气、换气 | `BotPlayer.breathe`（什么时候换气，封在水里时开 `digOut`），`LocalPathfinder.forAir`（怎么上去），`Air`/`Escape`（够不够） |
| 泡在岩浆里不出来，或者往外游得不对 | `BotPlayer.leaveLava`（什么时候），`LavaExit`（往哪游），`Body.leaveLava`（身体怎么动） |
| 水下：路线、目标选择 | `LocalPathfinder.airAfter`，`RouteSearch`，`GatherTask.spent` |
| 说到不了，其实到得了（或反过来） | `RouteSearch.endLocked` / `endWay`，`OutOfReach` |
| 打怪不对 | `Fight`（自卫，和动手那一下），`HuntTask.chase`（打猎） |
| 东西没捡 | `DropFetch`（地上的东西当来源）、`ItemEntityMixin`（要不要） |
| 挖了没掉东西 | `GatherTask.mine`（挖之前核对手里的东西）、`GatherTask.checkDrop`（日志里的"异常"） |
| 计划很蠢（舍近求远） | `CraftPlanner` 的成本 |
| 去远处找，方向或高度不对，半路放弃 | `Expedition`、`Explorer`、`FarBiome`、`Habitat` |
| 挖了或放了不该动的 | `Guard`、`Placement` |
| 说"找不到 / 做不了" | 知识层 |
| 卡服 | `/bot perf`，再看 `PERF_BACKLOG.md` |

先看 `/bot log`，里面每条都能对应到上面某一层。测试里出的问题先看详细记录（`scripts\trace.ps1`）：依据都在里面，往往不用补日志重跑。
