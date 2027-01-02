# HelperBot 架构

> 最后更新：2027-01-01（对着当天的代码核过；各类的职责表随改动更新）。开发时怎么做、为什么，见 `DEV_GUIDELINES.md`；这份只讲**东西在哪、问谁**。

服务端约 3.93 万行（179 个文件，其中测试 `test/` 约 8,800 行），客户端遥控器约 1,300 行。服务端分 5 层。**上层只调用下层，下层不知道上层的存在。**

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

下层要用上层的东西时，把它放到下层：`bot/BotTask` 是身体层定的接口，任务层来实现；`guard/InDimension` 是规则层定的接口，`path/Snapshot` 来实现；`path/moves/Recipe` 是动作用的词（要什么、做什么），`path/Doings`（规划）和 `moves/AtLeast`（估计）各实现一份。各层都可以用 `HelperBot.LOGGER`，它只是日志，不算依赖。

### 三个内核

能不能到、怎么做最省、现在保不保命，各只有一个地方回答（见行为图的“寻路内核”“规划内核”和“换气”）：

| 内核 | 回答 | 在哪 |
|---|---|---|
| 寻路 | 能不能到、走哪条路 | `path/LocalPathfinder`（A*），`bot/RouteSearch` 选搜索方式、读结果 |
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

这是单一事实来源（single source of truth）的索引。写代码前先查：下面每件事只有一处回答，直接问它，**别自己另写、别在外面再加减一点**。表里没有的，看后面的类表，再按关键词搜代码。

这些函数按职责分在各自的类里，不集中成一个工具类；什么能放进一个类，写在那个类开头的注释里。什么时候该把一个函数提升成公共的，见 `DEV_GUIDELINES.md` 第 1 节；提升以后在这里加一行。

| 想知道什么 | 问谁 |
|---|---|
| **站位和目标** | |
| 站在哪能挖到这一块；手多长 | `MineSpot.reachGoal`；`MineSpot.reach` |
| 这一块有没有一面露着（挨着空气或水），还是埋死在石头里 | `MineSpot.exposed` |
| 站在这一格够不够得着某样东西（挖、装、打、捡都是） | `InReach`：只描述机器人这边是什么、目标在哪、距离多少，判断、范围、代价图从哪些格子算起都由它推出来 |
| 挖掉一块，掉的东西落在哪（落进岩浆、虚空就拿不到）；从站的那格走过去捡还要多久 | `DropFetch#landsAt`；`DropFetch#toDropOf` |
| 不挖不放，从这格走得到旁边那一列吗、落在哪一格（走、上半格、跳、落） | `path/moves/OnFoot#into`，连脚多高一起给：寻路、打架的脚下（`bot/Ground`）都问它。能不能站、多高它去问 `Foothold`；另外不肯进哪些格、肯往下多深，由来问的说 |
| 规划落脚点时机器人多高多宽；站哪能打到它；从现在站的地方打不打得到 | `MineSpot#standing`；`Sight.attackSpot`；`Sight.canHit` |
| 给目标加条件，或者“或”上别的地方，或者说到了还要多久（都一样的，或按站在哪一格算），或者说它哪儿都可能成立 | `PathGoal.and`、`orAlso`、`withReach`、`withLeft`、`anywhere`、`anywhereFrom`：没说的都照原来那个目标（背后是 `GoalLike`），范围、“别处多远”、“到这算不算完”会一起带过去；手写新的 lambda 就全丢了 |
| 一堆目标里去哪个：哪个最快拿到 | 任务里用 `WhichOne.soonest`：方块、怪或能装水装岩浆的地方，和地上的东西一起，水里岸上不分，一次搜完挑最快的，别一个一个试。背后是 `MovementController#goToAny`（会挖会搭，走过去加到了以后要多久，挑最省的），配 `PathGoal.anyOf`；走通的是哪个问 `#wayReaches`，认出来就 `#settle`，以后只去它；一个都到不了，`WhichOne#noWayTo` 全记成去不了。**一次最多交最近的 64 个**（`Budgets.Steps.SOONEST_OF`，地上的东西另算，全交），挖方块、打怪、装水、在水里找地方放工作台共用这一个数，别另定 |
| 这个地方够不够近，能一次搜到底（能，没有整条路就不出发；不能，就一段一段走） | `MovementController#inSight` |
| 目标在哪成立（估计要靠它） | `PathGoal` 的 `reach`（目标周围多远都算）、`places`（一堆目标时每一处各在哪、各多远、到了至少还要多久，框和代价图都看它）、`inReach`（靠够得着才成立的，够的是什么，上面两个和代价图的起点都从它来）、`elsewhere`（别处至少多远，0 是哪儿都行）、`done`（到这里这一趟算不算完） |
| 手上的路线是不是去现在这个目标的 | `MovementController#routeReachesGoal` |
| 离开了手上的路（被推开、掉下去、打完架），能从哪几格接着走 | `Route#joins`；接回去是移动自己的事（`offRoute`），别处不用管 |
| 这里是不是保护区；走出去往哪走 | `ProtectionZones.isProtected`；`ZoneExit` |
| 附近没有，去远处找：去哪，半路走不动怎么办 | `Expedition`，三种步骤都用它；工作台找陆地是自己的（`Station`，只有探索点这一种） |
| 去远处，走到哪、怎样算到 | `Habitat`：走到哪 `target`，怎样算到了 `arrived`，高度准不准 `heightKnown`；到没到地面上 `onSurface` |
| 要暂时绕开一格 | `Headway#learnObstacle`（撞上了规划没想到的东西）、`giveUpOn`（同一步反复失败），名单只有这两处写 |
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
| 附近哪里有某种方块 | `BlockScanner.find`，由近到远，不加载区块。任务要去的，问 `WhichOne#blocks`（去不了的已经去掉） |
| 这一格加载了没有；有没有顶（地狱）；地面多高 | `Worlds.loaded`；`Worlds.hasCeiling`；`Worlds.surfaceY`（没加载的也能问） |
| 这格进不进得去（空的或者能游的水）；是不是能游的水 | `Foothold.canBeIn`；`Foothold.isOpenWater` |
| 有没有东西托着脚（能不能搭方块、往下挖、挖多快、落没落到底，都由它推出来） | `BodyBox.stands`：脚在这个高度；`Foothold.groundIn`：这格里能踩到的地面有多高；`Foothold.isSupport`：这块方块能不能当上面那格的地 |
| 机器人自己在哪一格、到正中间脚多高（从现在的位置规划，就从这出发） | `MovementController#feet`、`#floor`，背后是 `Foothold.spot`。别拿脚底下那一点取整：贴着栅栏、站在楼梯矮半边、踩在悬崖边上时，那一点不在它能待的格子里。只量大概远近的，用原版的 `blockPosition`；脚泡没泡在水里、岩浆里，看脚底下那一点（`Body#isInWater`） |
| 站得住吗、脚在多高 | 只看一格 `Foothold.floorHeight`；真身体在某一点（不在格子正中间）`Foothold.feetAt`；在水里 `Foothold.swimHeight`（有底就站底上，没底才浮着；真身体要带上自己的位置）；路线要去的那格 `Foothold.footing`（多一种“水还没流到，等等”）；判断目标时 `PathGoal.floorAt`（先用规划给的高度） |
| 挖掉一块以后世界变成什么样；上面会掉下来几块沙砾 | `AfterRoute#dug`；`AfterRoute.topFalling` |
| **要多久** | |
| 挖一块；浮着挖慢多少；头在水里再慢多少 | `BreakTimes`（背后是 `game/Digging`）；`Air.digPenalty`；`Digging#under` |
| 去挖这一块（还没规划）：挖不挖得了、要多久；一路上要挖开多少；连走带挖一共 | `path/MineCost` 的 `work`、`wayIn`：规划和真去采集都问它，埋着的、旁边有空地的一样算；`way`（任务用：一个都不在 128 格以内、没法一次搜完时，靠它挑一块走近，直线多远 `Mode#ticks` 加上挖开挡着的），规划走的那段按走法算 |
| 摔下去掉几点血；这点血一趟路一共摔得起多少、一次最多跳几格 | `MoveRules.hurt`，身体和规划都按它；`Mode.spareHealth`、`Mode#maxDropFor` |
| 跳、落、垫、放各几刻；起落每刻多快 | `MoveTimes`；`GameFacts.inAir`，身体和规划都按它 |
| 游一格；游好几格最少要多久 | `Stroke.ticks`；`Stroke.between` |
| 横着走一格最少要多久（粗估远近） | 只算地面 `Moves.acrossOpenGround`；连水里也算 `LocalPathfinder.leastAcross` |
| 一步按先后做下来，能不能做、要多久、多少气、掉多少血 | `Doings`（步子用 `Recipe` 说） |
| 现在能不能跑；上这一格是不是走楼梯、不用跳 | `Mode#runs`；`MoveRules.stairStep`、`climbsStair` |
| **物品和生物** | |
| 挖它掉不掉要的东西、掉几成；用包里哪件工具 | `DropAnalysis.dropsFrom`、`rate`；`DropAnalysis.toolSlotFor` |
| 这种方块要不要合适的工具才掉东西，手里这件算不算 | `Digging.rightTool` |
| 要做出几个，得合成几次、烧几个 | `RecipeIndex.Craft#times`、`RecipeIndex.Smelt#times` |
| 挖得最快的工具；是不是快坏了、不能再用 | `BreakTimes.bestToolSlot`；`BreakTimes.usedUp` |
| 包里有几个 | 原版的 `Inventory#countItem`，别自己数 |
| 这种物品叫什么 | 原版的 `Item#getName`，别现造一个来问；手里、地上的那一件（玩家可能改过名）才用 `ItemStack#getHoverName` |
| 这东西生存能不能拿到、服务器让不让 | `Obtainability.refusal` |
| 有了这些东西，还能做出什么（合成、熔炼、对方块或生物用） | `WhereFrom.made`；一轮轮推到底，`WhereFrom.spread` |
| 这一只能不能打（宠物、有名字的、幼崽……不打）；哪件武器最疼、打一下多疼多久；打死这一只要多久；拿上它；动手打一下，什么时候打才算数 | `MobDrops.mayHunt`；`Attacks.best`，规划和动手都用它；`Attacks.Weapon#kills`，按它现在的血量，规划和打猎都问它（护甲、还手不算，怪物真的要两倍左右）；`Fight#holdWeapon`；`Fight#strike`，自卫和打猎都用它（还要几刻才蓄满问 `Attacks.chargedIn`） |
| 怪够得着多远、多久打一下、走多快、什么时候放箭；射来的东西往后飞到哪、打中没有 | `game/Attacks`（只答数） |
| 接下来这样走会不会挨打、掉多少血 | `bot/Threats`，只有打架用 |
| 四周哪里能落脚；从现在的位置（不一定在格子正中间）往那边走一刻到哪，跳起、落下算在里面 | `bot/Ground`，打架走位用，记着这一刻四周的地。走不走得到旁边那列问 `OnFoot`；能不能站、脚多高问 `Foothold`：整格一样高的地一列问一次，楼梯、栅栏、箱子旁边按身体在的那一点问（`feetAt`） |
| 群系里有多少某种方块；刷什么怪 | `BiomeHints.perChunk`、`biomesFor`；`Spawning.spawns` |
| 哪些结构有它；去哪一个 | `StructureIndex.holding`（方块）、`spawning`（生物）；找方块 `StructureOdds.nearestWorthIt`，找生物只比距离 `StructureIndex.nearest` |
| **任务** | |
| 附近这些里，先去哪一个（挖的、打的、接奶装鱼的、地上捡的、装水的、补方块的、人在水里时放工作台熔炉的） | `task/WhichOne`。各步骤只说要什么样的、到了还要多久、能拿几个。还有哪些能去，也问它（`blocks`、`around`、`items`、`lying`）。以后新加的对方块、对生物的交互，只要是从几个里挑一个走过去，都走它，别在任务里另写。规划器还没接进来（`MODULES_2026-12.md` 第三节第 3 步） |
| 下单的玩家现在在哪 | `BotPlayer#current`：死过、重进过以后，原来那个玩家对象就停在老地方了；跟玩家说话 `BotPlayer#say` 已经用它 |
| 这件东西是不是任务要的；路过捡不捡 | `BotPlayer#taskWants`；`BotPlayer#wantsPickup`（多一样：存一些搭路的方块） |
| 一趟路为什么没走成 | `MovementController#whyFailed`，只有三种（`Why`）：没有路（全搜过了，搜到上限也算；一堆一起搜、挑最快的那种，搜到上限不算）、缺方块、这次没走成（没找到、绕圈、卡住、半路挖不了）。别看失败的那句话猜 |
| 没走成的那个目标，还去不去、什么时候再去 | 走不成就告诉 `OutOfReach#tripFailed`，去之前问 `OutOfReach#covers`；方块、地方、怪、掉落物都是它 |
| 走不出去，是不是被困住了 | `Stuck.here`，只在“去哪都行”的路上问（去远处、找地方放工作台）：近处几个目标都到不了，不等于被困。要说的话在 `Stuck.say` |
| 失败时人在保护区里怎么办 | `AcquireTask#tryLeavingZone` 统一管：走出去重来。各步骤只管报失败 |
| **往哪放** | |
| 数字和清单 | `rules/` 里对应的一份，代码里用名字引用 |
| 运行时要记住的东西（名单、失败几次、试过没有） | `memory/Memory.java` 里按它活多久对应的那一层，不在各个类里另开字段；一趟路的计数进 `Memory.Trip` |
| 任务的移动状态，借出去（出岩浆、换气、打架、补方块）再还回来 | `MovementController#borrow`、`giveBack`：整份收起、整份还回，手上的路和找到一半的路都在里面。移动的状态全在 `bot/Going`，新的加进它 |
| 要问游戏要东西、让游戏做事，用到的又不是稳定的游戏类型 | `game/`：有的先用，没有就在那里加一个我们起名的方法。改完跑 `scripts\check-game-layer.ps1` |

## ① 入口层：听玩家说什么

| 文件 | 作用 |
|---|---|
| `HelperBot` | 模组启动：注册指令、右键事件；打开存档和 `/reload` 时把从游戏数据里读来的表全部扔掉重读（`readGame`）。新加的这类表，也在那里清 |
| `command/BotCommands` | 所有 `/bot ...` 指令，把玩家的话翻译成一个任务（见下表） |
| `bot/BotManager` | 生成、删除机器人，加载它的存档数据 |
| `game/BotInventoryMenu` | 右键打开的背包界面 |
| `game/Players`, `game/FakeConnection` | 造假玩家、读存档、登录登出，假的网络连接（机器人没有客户端） |
| `bot/NameGuard`, `bot/ZoneReminder` | 每秒看一次：有人冒用机器人的名字；机器人在场但一个保护区块都没有 |

指令：`spawn` `remove` `status` `perf` `log` `cancel` `come` `get <物品> [数量] [模式]` `debug path` `restrict block|portals` `where` `protect`（`list` `chunks` `query` `remove` `show`）。

### 客户端遥控器（`client/`，可选）

服务端不依赖它；装了的玩家按 H 用按钮拼出 `/bot` 指令发出去，不用打字（手机启动器也能用）。

| 文件 | 作用 |
|---|---|
| `HelperBotClient` | 注册 H 键；发指令都走 `send`（发完关菜单）、`sendQuietly`（留在界面上） |
| `BotMenuScreen` | 第一级菜单 |
| `ItemPickerScreen` | 选物品：先按维度（数据来自 `/bot where`，见 `ClientWhere`），再按创造模式物品栏分类 |
| `AmountScreen` | 选数量和模式，发出 `/bot get` |
| `ChunkMapScreen`, `ClientZones` | 俯视地图上选区块保护（数据来自 `/bot protect query`） |
| `TouchScreen` | 手指和鼠标都能用的界面基类；是点一下还是拖动，问它的 `Press` |

## ② 任务层：要做什么

每个任务每刻被调用一次，返回"还在做 / 做完了 / 失败了"。

| 文件 | 作用 |
|---|---|
| `AcquireTask` | **总指挥**。`/bot get` 用它：问规划内核要一份计划，只执行第一步，做完一步重新规划。一单最多 80 步；同一物品失败 3 次就从计划里去掉这个来源 |
| `GatherTask` | 找到某种方块，附近的一起问寻路先去哪一块（`goToSoonest`），内核确认能到才出发，挖之前核对手里的东西，挖。挡在前面的方块也由内核和路线一起检查好、列成清单，交给它原地挖；不在清单里的就重新问内核。附近没有时交给 `Expedition`；没有群系长它，就挑一个用它建的结构让 `Expedition` 去，最多 3 处，去过没找到的这一单里不再去 |
| `HuntTask` | 找到会掉这种东西的生物，追上去打死，或者对它用桶、碗。先去哪一只、还是先捡地上的，问 `WhichOne#soonest`；附近没有时交给 `Expedition`；怪物会比“原地等刷新”和“去别处”哪个快（白天在露天要先等天黑）；只在结构里刷的去结构里找，最多 3 处 |
| `WhichOne` | **附近这些里，先去哪一个，只有这一份**：列出附近能去的（`OutOfReach` 说去不了的、保护区里的先去掉），算拿到一个要多久，挑一个。附近的方块（或者怪）和地上的东西一起交给寻路，哪个最快拿到手就去哪个（`soonest`，采集、打猎、装水、在水里找地方放工作台都用，水里岸上不分；方块算上挖和走过去捡，怪算上打死它，地上一堆按堆叠的数量算，多一个就少挖一块、少打一只；装水到了就装，只比路）；附近一个都没有、只有更远的时（方块 128 格外，怪 64 格外），方块按估计挑最省的，怪挑最近的（去过没成的排后面）；补方块挑最近的。往哪个方向找、去哪个结构、先打谁，不归它 |
| `DropFetch` | 去捡地上的一件：走过去，物品动了就跟着重新规划。采集、打猎时是挑的时候就有了路的（`startOnTheWay`），路上不再跟别处比，东西落定在那条路够不着的地方才回去重新挑；收回工作台时就那一个，直接去（`start`）。捡哪一件、跟方块和生物怎么比，`WhichOne` 说 |
| `Expedition` | 附近没有时出远门：去哪、怎么走、半路走不动怎么办，采集、打猎、装东西共用这一份；路上看什么、到了干什么是各步骤自己的。半路走不动：① 先问 `Stuck`，被困住了这一步就失败，要方块；② 去的是探索点，直接换下一处；③ 去的是远处群系或结构，从走到的地方再走，最多 3 次；④ 还不行就放弃那里，群系就从走到的地方重新找一圈，结构让步骤换下一个 |
| `Explorer` | 2000 格内去哪找：用种子算 2000 格内的群系地图（每 48 格一个点，不加载区块），选最快拿够数的地方。去过、看过的不再去；看过多远由来看的人说（`look`） |
| `FarBiome` | 2000 格内一处都没有时，让游戏在 1 万格内找最近的那种群系（后台算）。出错和“没有”分开说 |
| `OutOfReach` | **这一单里没走成的目标，还去不去，只有这一份**：方块、地方、怪、掉落物都记在这。怎么办看为什么没走成：没有路，不再去，条件变了才再看（方块：走出 100 格外、或气更多了，连周围 2 格一起记；怪和掉落物：离它近一半、又近了 8 格）；缺方块，补够一份（`BuildingBlocks.stocked`）再去；这次没走成，同一个最多 3 趟（先去没失败过的，是 `WhichOne` 挑的时候看的）；一堆一起搜，搜满上限还没到，也只算每个这次没走成。走出保护区重来时全忘 |
| `CraftStep` / `SmeltStep` / `Station` | 合成、熔炼；需要时自己放工作台/熔炉，用完收回。身边放不下就找能放的地方（`Station`）：人在水里，把最近的 64 处（每列地面上的，加上头顶水面上下 8 格的）交给 `WhichOne#soonest`，都到不了就去找陆地；人在岸上，哪儿能放都行（`PathGoal.anywhere`），走几步就有；看得见的范围里一处都没有，也去找陆地（用 `Explorer` 往不是水的群系走） |
| `UseStep` | 用东西做出来：斧子去皮、混凝土粉末浇水、空地图 |
| `ScoopStep` | 用容器装：桶装水、岩浆和细雪，玻璃瓶装水。先去哪一处问 `WhichOne.soonest`；附近没有时交给 `Expedition` |
| `Stuck` | 被困在原地：去哪都行的那种路失败时问它。没走出 4 格算一次，同一个地方连着 3 次就是被困，这一单结束，要方块或挖路 |
| `ComeTask` | `/bot come`，也是一单结束后的回程：走到玩家身边。没有路、缺方块，说一声，原地等，每 30 秒再看；这次没走成就再走，满 3 趟才说回不去 |
| `RestockStep` | 补方块反射层的活：用采集任务在附近、只从地面挖，补到够数 |

## ③ 知识层：东西从哪来（不动世界，只读游戏数据）

标 ★ 的直接读游戏内部数据，放在 `game/`（见下面“游戏接口层”），其余在 `knowledge/`。

| 文件 | 回答的问题 |
|---|---|
| `DropAnalysis` ★ | 挖哪种方块会掉这个东西？用什么工具？ |
| `MobDrops` ★ | 打哪种生物会掉这个东西？它在哪些群系出生？ |
| `RecipeIndex` ★ | 哪些配方能做出这个东西？ |
| `CraftPlanner` | 综合以上，**算出最省时间的计划**（挖/打/合成/熔炼/使用/装水），按真实游戏刻算，带下界剪枝。只管往下搜和挑；每种办法行不行、要多久，问下面四个，先试哪个问 `PlanEstimate`，哪个不用试问 `PlanFloor` |
| `ByMining`, `ByHunting`, `ByUsing`, `ByMaking` | 规划里弄到手的四种办法，各答：从这里行不行，要多久。挖（附近哪里有、要什么工具、走过去连挖、是不是只在结构里有）；打（有没有这种怪、多远、打几下、等不等天黑，打不到的为什么）；对方块或生物用东西；合成和烧（只算那一下，加上放台子）。只给规划内核用，外面问 `CraftPlanner` |
| `Given` | 一次规划的已知条件：世界、机器人、包、模式、这一单哪些来源失败过；直着过去（连挖进去）几刻 |
| `PlanEstimate`, `PlanFloor` | 细搜之前先看一眼：大概要多久（平均，可高可低，只用来排先后，不排除谁）；最少也要多久（只会说少，比手上最好的还贵就不试） |
| `PlanState` | 规划到一半的样子：那时包里会有什么、已经做了哪几步、花了多久。要做的那样东西不算材料 |
| `BiomeHints` ★ | 每个群系每个区块平均有多少某种方块：从地物、地表规则、低温结冰、海平面推出来。只算“放下的方块”，不算“作为条件的方块” |
| `Habitat` | 东西在世界的哪一层（地表、地下、水下）：所有“去远处”都经过它，走到对的高度，不只是对的 x/z |
| `BlockScanner` | 附近已加载的区块里有没有 |
| `BuildingSources` | 哪些方块能拿来搭路：地面本身和挖它掉的东西，全部从方块标签、掉落表、维度的生成设置推出来 |
| `Obtainability` | 这东西生存模式能拿到吗？（基岩、命令方块直接拒绝） |
| `Interactions` ★ | 对方块或生物用东西能得到什么：去皮、混凝土粉末遇水、桶能装的方块和流体、拿桶和碗对生物用。都是问游戏要的答案；只有玻璃瓶装水和空地图写在游戏代码里问不到，单独写明 |
| `WhereFrom` | 每个物品从哪来：只靠主世界、要去地狱、要去末地、拿不到。给遥控器的选物品界面用（`/bot where`） |
| `StructureIndex` ★ | 哪些结构里有什么方块和生物：结构 → 模板池 → 模板。规划器只在别处拿不到时才去结构里找 |
| `StructureOdds` ★ | 结构里**有它的机会**：开服后在后台让游戏在内存里把每种结构拼 100 次，数出来的。结果存进存档，下次开服对得上就直接读。只数方块，不数生物：采集去哪个结构按“距离 ÷ 机会”比，打猎只比距离。它没算好之前不接 spawn / come / get / where |
| `PlanBench` | 开发工具：设了环境变量 `HELPERBOT_BENCH`，开服时规划几样东西、记下用时，然后关服 |

## ④ 身体层：怎么做

### BotPlayer：每刻的优先级（最重要的一张表）

每刻从上往下问，**谁说"我在忙"，下面的就都不执行**：

| 顺序 | 层 | 什么时候接管 |
|---|---|---|
| 1 | 出岩浆 `leaveLava` | 泡在岩浆里，而且看得到能上去的岸（`path/LavaExit`）；看不到就不接管 |
| 2 | 换气 `breathe` | 水下气只够游上去；游不出去时才能在水下挖（还是用寻路，哪边快往哪边） |
| 3 | 自卫 `fight.tick` | 照原来的走法会挨打，就让开一步；手上的事 2 秒没往前 1 格（停着，或被逼得往后退），又有怪盯着它，就去清最近的那只 |
| 4 | 吃东西 `tryEat` | 吃了能用上至少 75% 的东西才吃（边走边吃，走着就能开始） |
| 5 | 补方块 `restock` | 搭路的方块用到少于 32 个（一开始就没带的不算），或者寻路说“要搭路、方块不够”，而且附近有能挖的地面：补到 64 个。只在两步之间、站稳的时候接管 |
| 6 | 任务 `task.tick` | 以上都没事。背包快满时先整理 `tidyInventory` |
| — | 移动 `movement.tick` | 每刻最后执行，真正挪动身体（出岩浆、换气、打架这三层自己挪，那一刻就不再执行） |

捡掉落物不在这张表里：地上的东西是任务的一个来源（去不去捡、捡哪一件 `task/WhichOne`，去捡 `task/DropFetch`）。`bot/Loot` 只在方块挖掉的那一刻记下掉了什么，给 `GatherTask.checkDrop` 核对掉落表。

上面几层要用身体时，都用 `MovementController#borrow` 把移动借走，用完 `giveBack`，任务不知道被打断过。借走时原来的整份放在一边（`bot/Going`），更急的可以从正借着的手里再借，后借的先还。还回来以后，人在原来那条路上就接着走；不在，就在四周 16 格里找一条路接回去，接不上才从头找。只有换气例外：气变了，路要重新想。打架借走时人要是站着干活（挖、烧、等），打完先走回原地再还。

### 打架：走着就躲，停下就清，够得着的顺手打

规矩只在 `bot/Fight` 一处，不看在干什么活，只看身体：

- **走着**（2 秒里手上的事往前了 1 格以上：在路上走，或者让开、打完往回走时离该去的地方近了；被逼着往后退不算，退多远都不算）：不管怪，照走，只在会挨打时让开，让完接着走。
- **停着**（挖、烧、等、想路、被堵）：去清盯着它的、看得见的、最近的那只（那只还够不着、别的已经够得着时，先打够得着的），打死、跟丢、满 15 秒、被引到离干活的地方 32 格外（比机器人离那儿近的不算引，是挡在回去的路上），或者够不着（四周 16 格没有路，或追了 10 秒；15 秒不理）为止，再回原地。
- **顺手打**：怪进了够得着的范围，手又空着，就打一下，脚不停。
- 只管盯上它的（`Mob#getTarget`）、刚打过它的，和会打中它的飞行物。没理它的、驯服的宠物不碰。水里不追，只躲和顺手打；追到水边就 15 秒不理它。会挨打的时候不开始吃东西。换气永远先，露出头等气满的时候照样会让开。

每刻怎么算：`Threats` 收集威胁（射来的箭、三叉戟、火球、药水，正在拉弓的，走过来的），`Footwork` 从“接着干”和近 300 种走法（水里几十种）里往后推 14 刻，挑挨打最少的，只走第一刻，下一刻重算。走得直的它自己挪，走不直的（要爬两格以上、要挖、要搭）用寻路（`MovementController#errand`），规矩跟挖矿走路一样。没有威胁时一次也不算。来历和数在 `docs/archive/FIGHT_PLAN_2026-12.md`、`docs/data/fight-baseline-2026-12-28.txt`。

### 在保护区里：灵魂状态

身体只要有一点在保护区块里，机器人就是“灵魂”（`BotPlayer#isGhost`，每次问都现算，不存）：服务器当它是旁观者，所以不挖、不放、不捡、不打，不触发机关，怪不盯它；玩家照样看得见它，它照样按自己的碰撞走路，不穿墙。改挖、放、打、捡的代码，都要想到它在里面时什么都碰不了。

### 搭路的方块

| 档 | 数量 | 谁管 |
|---|---|---|
| 上限 | 120 | 路过时顺手捡（`BotPlayer.wantsPickup`），到 120 不再捡 |
| 补货线 | 少于 32 | 补方块反射层接管 |
| 补到 | 64 | 补方块反射层停手 |

数量线在 `rules/Conduct.Building`。哪些方块能拿来搭路由 `knowledge/BuildingSources` 从游戏数据推出来：地面本身和挖它掉的东西，只要完整、不受重力、没有方块实体的；木板也可以用。

补方块本身是任务层的 `task/RestockStep`：用采集任务（只在附近、只从地面挖），最近的一种先采，不够再换下一种，附近挖完了有多少算多少。身体层不能调用任务层，所以由身体层定接口 `bot/Restock`，任务层开服时注册上来。

### 移动的模块

| 文件 | 只负责 |
|---|---|
| `MovementController` | 跟着路线走：对外的 `goTo`、`status`、`follow`；每刻往下走，走完一步接下一步（`goOn`）；借出和还回（`borrow`、`giveBack`）；离开了路线怎么接回去（`offRoute`） |
| `StepInHand` | 手上这一步怎么做完：照清单一件件做（`executeStep`），正做着哪件（`doing`）、用了几刻；这一刻剩下的时间留给下一步（`tickLeft`，只有走和游能接）。每做完一步，拿规划以为的世界跟真实的对一次账（`checkStep`），对不上只记一条，不管 |
| `Steering` | 打架时一刻一刻地指挥身体，只有 `Fight` 用：现在能怎么动（`legs`），走一步（`step`），接着干的话接下来 14 刻在哪（`ahead`、`back`），还差多远（`toGo`），回到原来的路上没有（`isBack`）。自己不存东西 |
| `Headway` | 走得对不对劲，每刻看一遍：多久没靠近目标（`checkProgress`；还差多远按赶路估计算，不按直线，`remaining`，`RouteSearch` 也问它）、站着不动（`watchdog`）、这一步太慢（`stepTimedOut`）、同一步老出错（`wentWrong`）、前面几步变了没有（`aheadChanged`）；撞上规划没想到的东西就记下来绕开（`learnObstacle`）。不对劲就重新规划、放大范围，或者这一趟算没走成 |
| `Going` | 移动正在做的一切，只存不做：去哪、怎么去、手上的路、正在找的路。借走时整份放一边 |
| `Route` | 手上的一条路：规划给的步子、时间、气、摔多少血，走到第几步，哪几格能接着走（`joins`） |
| `Fight` | 打架的规矩：什么时候躲、什么时候去清、打谁、什么时候出手；打猎动手也问它 |
| `Threats` | 有什么要伤它，照某条走法走会不会挨打、掉多少血。只答，不决定 |
| `Footwork` | 下一刻往哪挪：试各种走法，挑挨打最少的。岸上和水里各一种走法（`Legs`） |
| `Ground` | 四周 8 格内走得到的地面多高，哪里挡路、伤人；身体在上面走一刻、跳一刻、落一刻到哪（`go`） |
| `RouteSearch` | 选哪种搜索、怎么看结果：全量搜索、窗口、保护区、边走边算下一段、接回原来的路（`startRejoin`）。这几件事都只在这里定：全量搜索的框多大（`box`：一堆目标就全围住，代价图装不下，`Limits#fitsMap`，才从最远的丢），没找到路要不要放大再看（`lookWider`、`endsWhereItHasBeen`），算不算真没路（`nothingLeft`），一段路值不值得走（`worthIt`），换气时看多远（`window`） |
| `Doer` 和 `WalkStep` / `FallStep` / `PillarStep` / `BreatheStep` | 一步里的每件事（`path/Doing`）怎么一刻一刻做，每种一个，登记在 `StepInHand.DOERS`。走和游都是 `WalkStep`；挖、放、等水下来写在 `StepInHand` 里 |
| `Hands` | 挖和放，全局总闸的执行层，工具选择。头在水下不许挖，只有封在水里时例外（`digOut`，只有换气层开关） |
| `Body` | 碰撞、重力、摔伤、浮沉；被挡住时沿没挡的方向滑只有 `slide` 一处；打架时一刻一刻地走和游（`walk`、`swim`） |
| `Sight` | 能不能打到一个实体：够得着且看得见；当作寻路目标用，也答现在打不打得到 |
| `Perf` | 只测量：每刻时间花在哪（`/bot perf`） |

加一种新的移动方式：`path/moves` 里加一个动作，用 `Recipe` 的词把它的步子按先后说一遍（`Move#tell`），在 `Moves.ALL` 登记一行，寻路和估计就都会用它。缺一个词，就在 `Recipe` 加，三处各说它是什么：`path/Doings`（真做要多久、之后世界什么样）、`moves/AtLeast`（最少多少）、`StepInHand.DOERS`（谁来做，漏了一启动就报错）。

写步子时记住：条件用 `Recipe` 的词说，不用 `if` 另问；新词在 `AtLeast` 里的说法不能比实际贵；每一步要能拆成“走进相邻的 26 格之一”，一步跨两格的用 `through` 说路过哪格，不跨的用 `by`，不拆。

## ⑤ 底层

### 寻路 `path/`

每个类怎么算、为什么这样算，写在它自己开头的说明里；这里只写它管什么。

| 文件 | 管什么 |
|---|---|
| `LocalPathfinder` | A* 寻路：在一块范围内找一串步骤，代价按真实刻数，再加一点偏好（`Estimates.Moves`）。差不多就行：找到的路最多比最省的贵三成（`Budgets.Search#HEURISTIC_WEIGHT`）。水下每个节点还带着剩余的气，同一格留哪几种走法只由 `arrive` 说。到了目标旁边要原地挖开什么，也按路上挖掘的规矩一起检查（`workHere`），随路线交给任务去挖（`Result.work`）；走通的是哪个目标，看这些都挖掉以后的世界（`Result.end`） |
| `Node`, `NodeHeap`, `Cells` | 搜索自己记的东西，只有 `LocalPathfinder` 用：走到过的一格（怎么来的、花了多少、还剩多少气和方块）；等着看的那些，估计最近的先拿；每一格记着的（问过的结果：能不能进、地面多高、挖多久、近不近岩浆，问过就不再问；还有走到这一格的几种走法，留哪几种由 `arrive` 说） |
| `Doings` | **一步按先后做下来，能不能做、几刻、多少价钱、多少气、掉多少血、之后世界什么样，只有这一份**：听动作用 `Recipe` 的词说，一件件算，每件都看前一件做完以后的世界。先由 `stance` 说清机器人在那一格能干什么（站着还是漂着、头在不在水里、是不是在保护区里）。开着 `-Hcheck` 时，每一步还拿去跟代价图说的对（`checkStep`）。只有 `LocalPathfinder` 用；某一格能不能进、地面多高、挖多久，它反过来问 `LocalPathfinder` |
| `moves/*` | 搜索会的动作：走、游、挖、往下挖、搭桥和往上垫，`Moves.ALL` 是全部。每个动作只说一件事（`tell`）：从这一格出发的每种步子，用 `Recipe` 的词按先后说一遍 |
| `moves/Recipe` | **一步按先后说**：要什么条件、先干什么、再干什么，例如挖隧道是 `r.step().onto(t).dig(t).dig(up).walk(t)`。有两个读法：`Doings` 照真实世界一件件算（能不能做、时间、气、走完的世界，每件都看前一件做完以后的世界）；`moves/AtLeast` 只算最少要多少 |
| `moves/AtLeast` | 同一份配方，估计那边怎么读：只看得见进的那格和它上面一格（横着又上下的步子多看一格），看得见的照实算，看不见的按最好的算，所以只会说少。跟规划对不上时 `-Hcheck` 报 `HCHECK step over` |
| `moves/Least` | 估计给一步定价时知道的那点东西：从哪边进那一格，那格和它上面一格里是什么 |
| `moves/Stroke` | **怎么游一格，只有这一份**。`SwimMove` 用它生成步骤，换气表和“原路游回去”（`LocalPathfinder#wayBack`）用它算时间；加一种游法只改这里 |
| `moves/MoveTimes` | **跳上、走下、直着落、垫高、放一块各几刻，只有这一份**，规划和估计都查它。它是把身体的做法另说一遍，改了 `WalkStep`、`FallStep`、`PillarStep` 要跟着改，场景 MT1 会报 |
| `moves/MoveRules` | **动作的规矩，只有这一份**：能掉多高、摔掉几点血、水里怎么走、什么时候能冲刺游泳、头在水下能挖什么、上楼梯不用跳 |
| `moves/OnFoot` | **不挖不放，从一格走得到旁边哪一格，只有这一份**：往旁边那一列从上往下找第一处落脚的，最高跳 1.25 格，斜着走两边都要空、不许上下。估计那边 `AtLeast` 另有一种读法（同一步最少要多少，只许估低） |
| `BlockMap` | 估计（A* 先看哪里）在窗口里的部分：从目标往回，逐块算每一格到目标最少还要多少，每一步问 `Moves.least`，自己没有规矩。从哪些格子算起：真能够得着的（`InReach#couldFrom`），没有方块可垫时半空的不算。只排顺序，不加进路的代价，只许估低（`-Hcheck` 验证，场景 TE1～TE27）。头在水下的格子按“已经憋了多久”记几条。上一条路没走完的部分打五折（`Budgets.Search#FAVOR_PREVIOUS`） |
| `KeptMaps` | 每个机器人一份：下一次搜索问的和看到的全都一样时，接着用上一张 `BlockMap`，不重算。要画新的，先把旧的扔到够地方（大的一张约 290 MB，不许同时有两张） |
| `TravelEstimate` | 估计在窗口外的部分（`BlockMap` 在窗口边上从它起算），还有走路时“有没有在靠近”的检查：读得到的方块读真的，读不到的按世界生成的地面和海床猜。一路挖过去、先上地面再跑，取便宜的。每一格也问 `Moves.least`，自己没有价格和规矩 |
| `Seen` | 一趟远路上，搜索走得到的地方：看过去了的，和还没看过去的口子。看过去的窗口边不再算出口，免得来回打转。挂在 `Memory.Trip` 上，目标换了才重新记 |
| `Asked` | 一次搜索问的是什么。没搜到路时比一比：再问还是同一个题目，就不搜第二遍（`RouteSearch#sameAgain`） |
| `Changes`, `AfterRoute` | 路线走到这里，把世界改成了什么样。`Changes` 只记“哪一格现在是什么方块”；`AfterRoute` 是原世界叠上它，和真实世界同一种问法（`getBlockState`）。走法、终点判断、回空气的时间都问它 |
| `Avoided` | 搜索暂时绕开的格子（同一步失败 3 次或超时，绕开 30 秒），分两种：“其实是实心的”，里面有方块的照样可以挖过去；“别再去的终点”，挖也不往那里挖 |
| `PathStep`, `Doing`, `Candidate`, `PathGoal` | 一步和它的清单（`Doing`：每件事带计划几刻，规划记下，身体照着做）、一个候选（代价和真实刻数分开记）、路线可以在哪结束（`toClear`：到那里还要原地挖掉什么，一堆目标就每个都说，由搜索挑最省的；`extraWork`：在那里干活比最好的地方多花多久） |
| `GoalLike` | 从别的目标改出来的目标的底子：自己没说的都照原来那个（`PathGoal.and` 那几个用它） |
| `PathJob`, `Snapshot`, `Worlds` | 后台线程：主线程复制附近的区块（`Snapshot`），所有机器人共用 1 个后台线程在副本上算，换气的路、打架追怪的路不排队；取消了的马上停（正画着代价图也停，`PathJob#calledOff`），不让后面的等；等结果有两种：`await` 真游戏用，最多 1 毫秒，原地等；`paceForTests` 只在测试时用，睡着等；`Worlds` 让同一段代码在真实世界和副本上都能跑 |
| `Air`, `Escape`, `EscapeAfter` | **水下的气量规则**：气的预算（剩余空气 + 允许扣的血）必须够它从当前位置出水。`Escape` 答“从这格游到能呼吸要多少刻”，不算挖；`EscapeAfter` 是路线改过的世界里的同一张表。寻路、换气、选目标都用它们 |
| `AirField` | `Escape` 背后的那张表：整片水共用一张，从水和空气挨着的地方往水里算，问到哪算到哪，最远到一口气够得着的地方（`Air#mostUp`，平常约 53 格）；一口气够不着、正在逃命时，按还能活多久看（`Air#life`） |
| `LavaExit` | **从岩浆里怎么出去**：人已经泡在里面时，找最快能上的岸。只有 `BotPlayer#leaveLava` 问它；平时的寻路不进岩浆，也不知道有它 |
| `Flood` | **挖开一格，水或岩浆会从哪进来，只有这一份**。水进来是气够不够的事，还能挖（`Air`、`AfterRoute`）；岩浆会进来的一律不挖（`Guard#canBreak`） |
| `BodyBox` | **身体就是一个框**（宽 0.6、高 1.8），拿方块真实的碰撞箱算，不看是哪种方块：有没有东西托着脚（`stands`）、落下来脚多高（`legsRest`、`rest`）、放不放得下（`fits`）、压着哪几格（`first`、`last`）。规划问的是格子正中间，查表（`BlockTable#middle`）；真身体拿自己的位置问。中间有坑但走过去掉不进去的（漏斗、炼药锅、堆肥桶）当平顶。能不能踩、算在哪一格是 `Foothold` 的规矩，不归它 |
| `MineSpot` | **站在哪能挖到这一块**：估价（`MineCost`）、走过去都问它。要挖的正好是自己脚下那块时，挖掉以后还得有地方落脚（`holdsAfter`） |
| `MineCost` | **去挖这一块要花多少，只有这一份**（还没规划时的估计，给来源排先后）：站最好的位置挖要多久、挖不挖得了（头在水下只挖海里才有的，气要够）；一路上要挖开多少，直着过去、从地面往下挖，取少的 |
| `InReach` | **站在这一格够不够得着某样东西，只有这一份**：挖矿、装水、打怪、捡东西都用它，范围多远、从哪量起、哪些格子有可能够得着（只许多说，不许漏）也由它交给估计。内容一样的就相等，`KeptMaps` 靠这个接着用上一张图 |
| `Mode` | 安全 / 普通 / 激进三种移动模式的参数：往下能跳多高、一趟路摔得起多少血、跑不跑、挖东西的顾虑、离岩浆多远 |
| `Foothold` | **机器人能不能待在这一格、脚在多高，只有这一份**：进不进得去、站不站得住、浮在水面多高。真身体现在算在哪一格也问它（`spot`）：身子压着的几格里能待的，挑地面跟脚最齐的那格，上下最多差一级台阶（0.6 格）；一样齐挑最近的；没有就算脚底下那格。真实世界、副本、路线改过的世界都能问，自己什么都不记。只收回答这个问题的函数，方块本身是什么归 `BlockTable`，加载了没有归 `Worlds`，能不能挖归 `Guard`，一步怎么走归 `MoveRules` |
| `BlockTable` | 开服和 `/reload` 时给每种方块状态算好“空不空、多高、碰撞箱是哪几块、格子正中间碰得到哪些、有没有水、危不危险、是不是海里的”，寻路查表。只看是什么方块，不看周围 |
| `BreakTimes`, `BuildingBlocks` | 挖一块要多久、用哪把工具最快（按游戏自己的公式 `game/Digging`）；背包里哪些方块可以拿来搭路、留多少 |

能攀爬的方块（梯子、藤蔓）踩不住：站在格子正中间，身体压不到贴墙那一薄片（`BodyBox`），不用另写规矩。也不走进去，从哪一面能过还没算；做爬梯子时要重新看（`PERF_BACKLOG.md` 新动作表第 8 行）。

### 规则 `guard/`

| 文件 | 作用 |
|---|---|
| `Guard` | **能不能挖**（所有挖都要先问它）。`ofTheSea` 是全局总闸的判断：头在水下只能挖这些，见 `DESIGN.md` 第 8 节 |
| `Placement` | **能不能放**：规划搭桥和真正放下问的是同一个，拒绝都带原因 |
| `Restrictions` | 服务器可以临时打开的限制：不挖不放某些方块、不过传送门。默认全关 |
| `ProtectionZones`, `ZoneExit`, `ZoneDisplay` | 保护区块；只靠区块表算出走出保护区的路；用粒子给玩家标出边界 |

### 数据 `rules/`

规则和清单放在这里，按多久会变分开。算法自己的内部常数（位标志、格子尺寸、哨兵值）不算数据，留在原处。

| 文件 | 作用 |
|---|---|
| `GameFacts` | **游戏本身的数字和清单，只有这一份**（怪和飞行物的在 `game/Attacks`）：台阶和跳的高度、身高、走路和冲刺速度、重力、游泳速度、气、溺水、饥饿、安全掉落高度、右键间隔、掉落用时；白天黑夜的时刻、结冰温度、创造专属物品、下界要塞各段的方块、恶地陶瓦。只在游戏升级时变。其中坏食物、燃料候选两个清单以后应改成从游戏里读 |
| `Conduct` | **我们定的该不该**：不踩的方块、危险方块、不打的生物、搭路方块的数量线、背包多满算满、潜水、往下跳最少留多少血、到玩家身边多近算到 |
| `Budgets` | **预算和耐心**：寻路节点数、时间片、扫描半径、各种“连续几次就放弃”、超时、看门狗。按模块分小节，每节注明从哪个文件来 |
| `Estimates` | **估算里游戏没给的数字**：规划器的捡起、合成、放置用时，打猎的刷怪猜测，动作的额外刻数，挖掘的风险代价。放在一起好看清哪些还是猜的，以后逐个换成游戏数据 |

移动模式的数字在 `path/Mode`。

### 清单和寿命 `memory/`

运行时记住的东西（没走成的目标、暂时绕开的格子、各种“失败几次”）都在 `memory/Memory.java` 一个文件里，按寿命从长到短分层。每层写着装什么、谁往里加、什么时候重来；上一层结束，下面的跟着没了。用它的代码只管逻辑，清单本身放在这里。

| 层 | 寿命 | 类 | 谁持有 |
|---|---|---|---|
| 世界 | 跟着世界，存档里 | （不在这里：`guard/ProtectionZones`、`guard/Restrictions`） | |
| 机器人 | 召唤到移除 | `Memory.Bot`：自己捡过什么、日志 | `BotPlayer#memory` |
| 　定时 | 每条到点就丢 | `Memory.Timed`：暂时绕开的格子、同一步连续失败、暂时不理的怪、刚掉的东西 | `Memory.Bot` 里 |
| 一单 | `/bot get` 下单到结束 | `Memory.Order`：探索地图、计划要的物品、规划超时、走出保护区几次、在同一个地方连着几趟没走出去（`task/Stuck`） | `AcquireTask` |
| 　这一回 | 一单里从上次重新开始算起（走出保护区就全忘） | `Memory.Attempt`：每样失败几次、不采集/不打猎、没走成的目标（`OutOfReach`）、去过的结构、同一步重复几次 | `Memory.Order` 里 |
| 一步 | 一个采集/打猎/装水/补方块/捡东西的步骤 | `Memory.Gathering`、`Hunting`、`Scooping`、`Restocking`、`Fetching`、`Expedition`（出远门：查过远处群系没有、这一趟受阻几次） | 各步骤 |
| 　一个目标 | 采集正要挖的那一块 | `Memory.Target`：到了却够不着几次 | `GatherTask` |
| 一趟路 | 定目标到走到 | `Memory.Trip`：从哪出发、找不到路几次、最后一次没搜到时问的是什么（`path/Asked`）、路上挖不了几次、救急几次、多久没靠近、搜索从哪级起、节点上限、为什么失败、去过哪、看过哪（`path/Seen`，换气、打架、补方块都不清） | `bot/Going`；移动被借走时跟着整份放一边 |
| 一次搜索 | 一次 A* | （不在这里：`path/Node`、`path/Cells`，和挂在每个 `Node` 上的 `path/Changes`） | |

缓存（知识层的表、`Escape.Kept`、`path/KeptMaps`、`Worlds#generated`、`path/BlockChanges`）只是把游戏数据算好存起来，不做决定，不在这里。

几个小记号也没搬过来，留在用它的类里：打猎等过刷怪没有、等了多久、追了多久（`HuntTask`），采集看过一眼没有（`GatherTask`），打架正打着谁、追了多久、最近 2 秒往前了多少（`Fight`）。只有那一个类自己用，活不过这一步或这一架，搬了行为也不变。

### 游戏接口层 `game/`

跟游戏版本绑死的写法都在这里：换版本时要动脑子改的只有这个包。其他地方只用稳定的游戏类型（位置、方块、物品、实体、世界、文字），名单在 `scripts/game-layer-allowed.txt`，`scripts\check-game-layer.ps1` 检查（入口 `HelperBot`、`command/` 和测试不查）。数据类型（`BlockPos`、`BlockState`、`ItemStack`……）不换成自己的，机器人身体（`BotPlayer` 继承 `ServerPlayer`）也不包：用得太广、名字多年不变，包一层只会慢。任何时候只对一个版本，所以不做“接口 + 工厂”。

| 文件 | 作用 |
|---|---|
| `Players`, `FakeConnection` | 造假玩家、读存档、登录登出、给测试造假人。假连接没有网络通道，其余照原版，登出也要照真实客户端掉线的顺序走，不然移除的机器人放不掉、占着内存 |
| `Internals` | 游戏不公开的东西（经 `mixin/` 里的 accessor）：去皮表、混凝土粉末变成什么、饥饿消耗；方块状态在 `BlockTable` 里的位置；玩家的连接、连接的监听器（只给 `game/` 自己用） |
| `Hand` | 客户端的手会发给服务器的动作：开始 / 完成 / 放弃挖、右键方块、右键空气、裂纹 |
| `Digging` | 挖一块要几刻：游戏自己的公式（工具、附魔、急迫、挖掘疲劳、头在水里；脚不着地由 `Air.digPenalty` 说），`path/BreakTimes` 问它；后台搜索用的背包副本也在这里抄 |
| `Rays` | 视线：碰撞箱挡不挡、准星先碰到哪块、桶能对准哪格水 |
| `CraftingGrid`, `Furnace` | 合成格子（背包 2×2、工作台 3×3），熔炉的三个槽、点没点着、燃料值 |
| `Vitals` | 药水效果、属性（呼吸、攻击、生物默认血量）、物品带的数据（食物、附魔、是不是工具） |
| `Terrain` | 高度图（`Height`：地面、带树叶、海底）、世界生成的地面高度和群系（`Generation`，可在后台线程用）、可能的群系、地形的默认方块 |
| `Sections` | 按区块段读方块：复制一片世界（`Snapshot`）、扫区块（`BlockScanner`） |
| `Spawning` | 群系的刷怪表、刷在地上的生物 |
| `Attacks` | 怪够得着多远、多久打一下、走多快、拉弓还要多久；飞行物怎么飞、打不打得中、炸多远；哪件武器最疼 |
| 知识层表里标 ★ 的 7 个 | 见上面“③ 知识层” |

#### 改原版 `game/mixin/`

| 文件 | 作用 |
|---|---|
| `MobMixin` | 苦力怕不把它当目标 |
| `SleepStatusMixin` | 睡觉不算它 |
| `ItemEntityMixin` | 捡东西前问它要不要；捡了什么记下来，整理背包只扔它自己捡的 |
| `LevelChunkMixin` | 每次方块真的改变都记一笔（给 `path/BlockChanges`） |
| `AxeItemAccessor`, `ConcretePowderBlockAccessor`, `FoodDataAccessor` | 读去皮表、混凝土粉末变成什么、饥饿消耗（经 `Internals`） |
| `ConnectionAccessor`, `ServerCommonPacketListenerImplAccessor` | 给假连接记下监听器、拿到玩家的连接（经 `Internals`，见 `FakeConnection`） |
| `BlockStateSlotMixin` | 每个方块状态记住自己在 `path/BlockTable` 里的位置（`StateSlot`，经 `Internals.slot`），寻路查表才快 |

## 测试 `test/`

`scripts\run-scenarios.ps1` 在全新的超平坦世界里自动搭场景、跑完写报告，见 `REGRESSION_TESTS.md`。

| 文件 | 作用 |
|---|---|
| `Scenarios` | 全部场景（361 个）的总表，把下面十份拼起来；编号和 `REGRESSION_TESTS.md` 对应 |
| `WalkScenes`, `NoWayScenes`, `KernelScenes`, `SwimScenes`, `DiveScenes`, `DigScenes`, `TaskScenes`, `HuntScenes`, `FightScenes`, `RuleScenes` | 场景本身，一类一份；哪份考什么见 `SCENES.md` 第 6 节 |
| `RetiredScenes` | 退役的场景：平时不跑、不算进总数，写全编号才跑；为什么退役见 `RETIRED_SCENES.md` |
| `SceneKit` | 不止一类场景要用的帮手；只有一类用的，在那一类自己的文件里 |
| `Scenario`, `Arena`, `ScenarioRunner` | 一个场景的定义；它在测试世界里的那块地；一个接一个跑（跑这一场时就铺好下一场的地）、写报告、关服 |
| `SceneGround`, `mixin/FlatLevelSourceMixin` | 测试世界的地：第一个区块由游戏一格一格摆，后面的照抄，快得多。只在跑场景时起作用，真游戏的超平坦世界不碰（登记在 `helperbot.test.mixins.json`，跟正式的分开） |
| `FightExam` | 打架用的数跟游戏对答案（TH1～TH4）：箭会不会中、怪走多快够多远、脚下的地两头查（它说能走的真能走，寻路说能走的它也走得成）、别的飞行物飞到哪 |
| `BodyExam` | 身体的框（`BodyBox`、`Foothold#spot`）跟游戏自己的碰撞对答案：出题考（BB1），真身体站一遍（BB2） |
| `SoakRunner` | 真实世界的批量实测，见 `SOAK.md` |
| `SceneExport` | 把存档里的一块地形导出成 `scenes/` 里的文件（环境变量 `HELPERBOT_EXPORT`） |

怎么搭场景、有哪些现成的工具，见 `SCENES.md`。

### 详细记录 `trace/`

测试时（场景、实测）每个决定连同它的依据写进一个文件，一行一条 JSON：场景是 `run\scenario-trace.jsonl`（每行带场景编号 `ctx`），实测是每份工作的 `soak\trace.jsonl`。别处不开，`Trace.on()` 为假时什么都不做。它只记录，没有任何地方读它来做决定。

| 记在哪 | 类型 | 内容 |
|---|---|---|
| `BotPlayer` | `log`、`body`（每秒）、`bag`（每 5 秒）、`layer`、`breath.*`、`pickup` | 说明日志的每一句；位置、血、气、谁在控制、任务和移动在干什么 |
| `PathJob` / `LocalPathfinder#traceStart`、`#traceEnd` | `search.start`、`search.end` | 每次搜路：从哪、到哪、窗口、气、方块；搜了多少格、到上限还是搜完、离目标最近到过哪、还差多少、路线 |
| `Fight` | `fight.*` | 去清谁、多远、剩多少血（`start`、`end`）；让开了一步（`aside`，不写进日志） |
| `MovementController` | `move.*` | 去哪、找到的路线、借走和还回（`borrow`、`giveBack`）、离开路线和接回去（`off`、`rejoin`）、到了、失败（连同这一趟的计数）、重新规划 |
| `StepInHand` | `move.step` | 做完的每一步：用了多少刻、气剩多少，都和计划的比；对账对不上的（`off`） |
| `AcquireTask` / `CraftPlanner#traceOptions` | `plan` | 计划；每个物品考虑过的每种做法和估价，没选的为什么（`skipped` 是下限已经比最好的贵） |
| `BotPlayer#leaveLava` | `lava.look`、`lava.end` | 泡在岩浆里：看到的岸在哪、要游多久；出来时过了多久、剩多少血 |
| `HuntTask`、`GatherTask` | `hunt.*`、`gather.*` | 挑目标时看到的每个候选、估价或被排除的原因、选了谁；一次找所有目标的路，结果 |
| `Expedition` | `expedition.givenUp` | 去远处群系或结构，半路受阻几次以后放弃：去哪、为什么 |
| `Trace.remember`（各处） | `memory` | 往 `memory/` 的清单里放了什么、在哪、为什么 |

筛选：`scripts\trace.ps1`（按类型、场景、时间、字段值，原样打印）。新加一个“做决定的地方”，就在那里记一条，依据写全。

## 出 bug 时去哪找

| 现象 | 多半在 |
|---|---|
| 卡住、走歪、悬空、掉坑 | `MovementController`（走路线）、`Headway`（看门狗）、`WalkStep`/`Body`（执行和碰撞）、`LocalPathfinder`（规划）或 `Foothold`（那格能不能站） |
| 水下：憋气、换气 | `BotPlayer.breathe`（什么时候换气，封在水里时开 `digOut`），`LocalPathfinder.forAir`（怎么上去），`Air`/`Escape`（够不够） |
| 泡在岩浆里不出来，或者往外游得不对 | `BotPlayer.leaveLava`（什么时候），`LavaExit`（往哪游），`Body.leaveLava`（身体怎么动） |
| 水下：路线、目标选择 | `LocalPathfinder.airAfter`，`RouteSearch`，`GatherTask.spent` |
| 说到不了，其实到得了（或反过来） | `RouteSearch.endLocked`，`OutOfReach` |
| 打怪不对 | `Fight`（自卫，和动手那一下），`HuntTask.chase`（打猎） |
| 先去的那个挑得不对 | `WhichOne`；依据在 `trace` 的 `gather.pick`（按估计比的，去掉拿不到的）、`gather.way`（交了哪些方块、哪些地上的）、`gather.way.end`（走通哪个）、`hunt.find`（附近有哪些）、`hunt.soonest`、`hunt.soonest.end`、`scoop.soonest`、`scoop.soonest.end`、`station.soonest`、`station.soonest.end`（交了哪些、走通哪个） |
| 东西没捡 | `WhichOne`（当来源来比）、`DropFetch`（去捡）、`ItemEntityMixin`（要不要） |
| 挖了没掉东西 | `GatherTask.mine`（挖之前核对手里的东西）、`GatherTask.checkDrop`（日志里的"异常"） |
| 计划很蠢（舍近求远） | 先看 `trace` 的 `plan`：估错了，看那种办法（`ByMining`、`ByHunting`、`ByUsing`、`ByMaking`）；该试的没试，看 `PlanFloor` |
| 去远处找，方向或高度不对，半路放弃 | `Expedition`、`Explorer`、`FarBiome`、`Habitat` |
| 挖了或放了不该动的 | `Guard`、`Placement` |
| 说"找不到 / 做不了" | 知识层 |
| 卡服 | `/bot perf`，再看 `PERF_BACKLOG.md` |

先看 `/bot log`，里面每条都能对应到上面某一层。测试里出的问题先看详细记录（`scripts\trace.ps1`）：依据都在里面，往往不用补日志重跑。
