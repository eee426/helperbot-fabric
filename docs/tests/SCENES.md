# 怎么搭测试场景

一个场景就是一道考题：搭一小块地，给机器人派个活，每刻看它过没过。照这份就能搭，不用先翻代码。

| 想知道 | 看 |
|---|---|
| 怎么跑 | `DEV_GUIDELINES.md` 第 6 节 |
| 每个编号考什么、怎么来的 | `REGRESSION_TESTS.md` |
| 哪个会偶尔挂、场景自己的毛病 | `SCENE_ISSUES.md` |
| 退役的：平时不跑，代码和来历都留着 | `RETIRED_SCENES.md` |

## 1. 先问要不要新加

- 修一个 bug，就要有一个场景看着它。先写场景，看它挂了，再去修。
- 先找有没有像的。能在旧场景里多查一条的，就加在那儿；真是另一回事才新开。场景越多，跑一遍越久。

## 2. 场地长什么样

坐标都是相对的：`a` 是这个场景自己的地，x、z 从场地中间数起，y 是世界的真高度。

| 什么 | 是多少 |
|---|---|
| 站在地面上 | y=41（`Arena.SURFACE`） |
| 往下 | y=40 草，37～39 泥土，36 以下全是石头，-64 基岩 |
| 有什么 | 什么都没有：没树、没矿、没结构、不刷怪、没别的动物。要什么自己放 |
| 时间、天气、难度 | 一直是白天、晴天、简单难度。打架的用 `fight`，换成夜里和普通难度 |
| 开场时谁在哪 | 你和机器人都站在正中间的地面上，机器人包是空的（手里选中第几格是上一场留下的，见 `SCENE_ISSUES.md`） |
| 加载多远 | 前后左右各 6 个区块（约 100 格）一直加载着，上一场还在跑就开始铺了。规划只看 4 个区块以内有什么，要用的东西放近点 |
| 什么时候开始干活 | 搭完等 120 刻再开始，让水流完、方块落定。机器人这时已经在场上了，放在水里会先憋掉 120 刻的气，放在岩浆里会先烧着 |
| 时限 | 按游戏时间算，从开始干活算起。另外真实时间最多 3 分钟 |

服务器是全速跑的，机器人不想路的时候，比真实时间快二十来倍。它在后台想路时，服务器每刻停下来等，最多 40 毫秒：想 5 秒，场景里过去 6 秒左右。四份一起跑、开着 `-Hcheck` 时想得更慢。**要搜一大片的场景，时限给宽一点。**

## 3. 样板

S1，跨过一道沟走到你身边：

```java
new Scenario("S1", "跨过沟走到你身边", 2 * MINUTE, (a, bot, me) -> {
	a.fill(10, 20, -6, 13, 40, 6, Blocks.AIR); // 搭地：4 格宽、20 格深的沟
	me.teleportTo(a.level, a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
	give(bot, Items.BREAD, 16);                // 准备机器人
	return new ComeTask(me, Mode.NORMAL);      // 派活；返回 null 就是不派，只看
}, c -> c.bot().position().distanceTo(c.arena().at(25, Arena.SURFACE, 0).getBottomCenter()) <= 3
		? Scenario.Outcome.pass("到了")
		: c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null), // null：还没定，下一刻再看
```

- 四样东西：编号、一句话说清考什么、时限、搭地派活，最后是每刻看一眼的判法。
- “拿到几个东西就算过”不用自己写判法，用 `Scenario.has(Items.X, 数量)`，后面还能再加一条“不许怎样”。
- 机器人死了自动算挂，超时也自动算挂，不用写。

## 4. 现成的工具，先找再写

没有的才自己写。只有一类场景用的，写在那一类自己的文件里；第二类也要用了，就搬到 `SceneKit`，别抄一份。写了别人也用得上的，在这张表里补一行。

| 要做什么 | 用什么 | 在哪 |
|---|---|---|
| 摆地形；相对坐标换成世界坐标 | `set`、`fill`、`tree`、`spawn`、`paste`（贴真实存档的一块）；`at` | `Arena` |
| 判过没过 | `Scenario.has`；`Context` 的 `ended`、`count`、`logHas`、`logCount` | `Scenario` |
| 只看怎么样、不判输赢 | `measuredOnly` | `Scenario` |
| 放好机器人；给东西；附魔工具；受伤挨饿 | `teleport`；`give`；`efficient`；`hungry` | `SceneKit` |
| 地上放一堆东西，不动的 | `drop` | `SceneKit` |
| 只走路，不干活 | 走到附近 `farTrip`，走到那一格 `toCell`，走到几块里随便哪块挖得到的地方 `tripToMine`（只要那个目标：`anyToMine`）；先等场景稳了再开始 `first` | `SceneKit` |
| 直接问寻路一次 | `searched`、`searchFor` | `SceneKit` |
| 每一步和计划对时间 | `timeSteps`、`timeDoings`。背后只有一个钩子（`StepInHand.stepTap`），后开的会顶掉先开的；`DigScenes` 的 `timeWay` 用的也是它 | `SceneKit` |
| 把一个区块设成保护区；瀑布悬崖 | `protect`；`cliffWithWaterfall` | `SceneKit` |
| 机器人路上挖一格就往它头上倒水（让它挖不了） | `waterOnItsHead` | `SceneKit` |
| 地窖；1×1 的深坑里要放工作台（一次给出一整个场景） | `cellar`；`pit` | `WalkScenes` |
| 一大片沟或岩浆挡着：绕过去了，没在边上来回走 | `roundTheEdge` | `NoWayScenes` |
| 挖某一块（或者几块里的一块）站哪；量估计准不准 | `mineRoute`；`ruler` | `KernelScenes` |
| 水洞；顶上封死、空气在旁边的水池；把气降到刚好要去换；挖着走的路对时间 | `airHole`；`inRoofedPool`；`needsAirNow`；`dugOnTime` | `SwimScenes` |
| 头一直没进水，去别处找了 | `staysDry` | `DiveScenes` |
| 岩浆池；抗火；整趟路合计对时间 | `lavaPool`；`fireproof`；`timeWay`、`onTime` | `DigScenes` |
| 隔着沟、没方块过不去的小岛；规划不出来时说原因 | `gulf`；`whyNoPlan` | `TaskScenes` |
| 打架：换成夜里和普通难度；放一只盯着它的怪；让它站着不动；放在自己的柱子上；活着做完就过，顺便报血和想了几次路 | `fight`；`foe`；`stuck`；`perched`；`fought` | `FightScenes` |
| 带死胡同的大保护区 | `zoneWithDeadEnds` | `RuleScenes` |

## 5. 怎样才算搭得好

1. **旧代码上要挂，新代码上要过，两边都真跑一遍。** 旧代码也能过，就是没考到，换个搭法。例子：GP1、GP2 头一版旧代码照样过，重搭了才行。旧代码的副本用 `work/cpold.sh` 做，`work/run1.sh` 跑（草稿脚本，不进 git）。
2. **既查“做到没有”，也查“是不是用合理的办法做到的”**：挖了几块、放了几块、掉了多少血、换了几次气、花了多久。只看到没到，抓不住“走法很蠢”。
3. **没考到要自己说出来，不能算过。** 场景靠某件事先发生（第一次规划要超时，方块要先掉进井里），没发生就判挂，写明“没测到”。例子：C41。
4. **尽量不靠运气。** 动物关起来或者用 `stuck` 定住；怪用 `foe` 放，别用 `Arena#spawn`，那是按自然刷新放的，尸壳有时会带一个弓手来（X1）；要靠掉落的，算一算一个都不掉的机会有多大（HU7）。躲不开运气的，多跑几遍再信，并记进 `SCENE_ISSUES.md`。
5. **少认日志里的话。** 能看位置、背包、方块、血的，就看这些。日志换个说法，场景就跟着挂（W46、WB2）。非认不可的，认一个不容易改的短词。
6. **自己放的变量，开场时自己清。** 场景用静态数组记东西，同一个场景会连着跑好几遍，不清就带着上一遍的数。
7. **改了整个服务器的设置（视距、难度、时间之类），要能自己恢复。** 场景可能中途就结束，所以恢复写在 `ScenarioRunner` 的收尾里，不写在场景里。

## 6. 加完做什么

1. **编号**：同一类接着往下排（`FT19` 后面是 `FT20`），真是新的一类才起新字母。只跑一部分时按开头匹配，写 `W2` 会把 `W20`～`W28` 也跑了。
2. **放哪**：看它考的是哪件事，放进下面十份里的一份，挨着像的。`Scenarios` 只把十份拼成一张总表，不往里写场景。

   | 文件 | 考什么 |
   |---|---|
   | `WalkScenes` | 走路：爬坑、下悬崖、过沟、走远路 |
   | `NoWayScenes` | 死胡同、路不通、方块不够：绕过去、去补，或者说清楚走不了 |
   | `KernelScenes` | 只问寻路，不真走：找没找到、路选得对不对、估得准不准 |
   | `SwimScenes` | 在水里怎么动：游、换气、被封在水里怎么出来、水灌进来 |
   | `DiveScenes` | 要在水里干的活：该不该下去，拿没拿到（海带、黏土、水底的矿、鱼、鱿鱼）；人在水里去哪放工作台 |
   | `DigScenes` | 跟方块打交道：挖穿、沙砾掉下来、岩浆、挖多久、身体放不放得下 |
   | `TaskScenes` | 弄东西：规划、合成、装桶，附近没有去哪找 |
   | `HuntScenes` | 打猎，还有一边干活一边吃 |
   | `FightScenes` | 挨打的时候：活没活下来、手上的活干没干完 |
   | `RuleScenes` | 不许做的和听指挥的：保护区、限制、指令、名字、召唤 |

   没用了的不删，搬进 `RetiredScenes`，平时不跑，写全编号才跑。什么样的才算没用、怎么搬，见 `RETIRED_SCENES.md`。

3. **分四份跑的名单**：`work/parts4.txt`，按编号开头分（`work/all.ps1` 照它开四份）。新起的字母要自己加进去，不然四份都跑不到它，还没有任何提示。RC 开头的要放在同一份（为什么见 `SCENE_ISSUES.md`）。
4. **文档**：`REGRESSION_TESTS.md` 加一行（编号、搭法、期望、来历）；场景总数写在 `README.md`、`ARCHITECTURE.md`、`DEV_GUIDELINES.md` 第 6 节和 `REGRESSION_TESTS.md` 开头，跟着改。

结果在 `run\scenario-report.md`。挂了看哪里：`run\fail-logs\` 里有那一场的全部日志和机器人旁边都有谁；它为什么那样决定，看 `run\scenario-trace.jsonl`（用 `scripts\trace.ps1` 筛）。

另有一个 `scripts\run-sweep.ps1`：一样样物品只规划、不干活，看哪些规划不出来。那不是场景，不用在这里加东西。
