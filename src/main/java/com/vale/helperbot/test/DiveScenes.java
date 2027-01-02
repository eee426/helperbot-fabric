package com.vale.helperbot.test;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/** Work to do in water or under it (kelp, clay, ore, fish, squid): does it go in or leave it, and does it get what it went for. */
final class DiveScenes {
	private DiveScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("W50", "水底要放工作台，最近的“干地”是够不着的高柱顶（玩家报告）：不左右徘徊，走到岸上", 5 * MINUTE, (a, bot, me) -> {
					// The top of the pillar says which way, but the search that can see the shore finds the
					// way there: re-planning from the small window every second, it went back and forth.
					a.fill(-30, 30, -30, 30, 40, 30, Blocks.WATER);
					a.fill(4, 30, -8, 5, 62, -7, Blocks.STONE);
					teleport(bot, a, 0, 30, -8);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.AGGRESSIVE);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1, c -> c.logCount("该换气了") <= 2, "来回徘徊，一直换气")),

				new Scenario("W48", "在 30 格宽的水底要合成（玩家报告）：游到岸上再放工作台", 5 * MINUTE, (a, bot, me) -> {
					a.fill(-30, 30, -30, 30, 40, 30, Blocks.WATER);
					teleport(bot, a, 0, 30, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.AGGRESSIVE);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1, c -> !c.logHas("干地方"), "说找不到干地方了")),

				new Scenario("W49", "加载范围内全是水（超过视距）：先往有陆地的地方走，再放工作台", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-130, 40, -130, 130, 40, 130, Blocks.WATER);
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.AGGRESSIVE);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("W82", "水底的洞（基岩，挖不出去），水深 13 格，只有洞里水边一块台子放得下工作台，比机器人高 13 格：浮上去放（能放的地方照头顶的水面找，不是照自己的高度，也不只看地面）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-6, 14, -6, 12, 34, 6, Blocks.BEDROCK);
					a.fill(-4, 29, -4, 10, 32, 4, Blocks.AIR);
					a.fill(-4, 16, -4, 6, 28, 4, Blocks.WATER);
					teleport(bot, a, 0, 16, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1, c -> !c.logHas("找陆地"), "说附近没有能放的，往远处去了")),

				new Scenario("W83", "浮在海上，头顶 12 格高有一大块平台，上不去，岸在 40 格外：平台上的都到不了，也找得到岸放下，不说被困住了", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-40, 32, -40, 40, 40, 40, Blocks.WATER);
					a.fill(-7, 52, -7, 7, 52, 7, Blocks.BEDROCK);
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("W84", "28 格深的海中间，岸在 100 格外：一次搜索就找到岸（要告诉搜索岸在哪；只说“哪儿放得下都行”，它往四面八方一样地找，搜满 100 万格也到不了岸）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-100, 13, -100, 100, 40, 100, Blocks.WATER);
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1, c -> !c.logHas("到不了"), "说到不了岸")),

				new Scenario("W70", "两只鱿鱼关在附近基岩封死的水洞里（最近），另一边 55 格外、石头围住的水洞里有一只（游不进去，能挖进去）：最近的到不了，不把别处的一起放弃，挖进去打", 5 * MINUTE, (a, bot, me) -> {
					a.fill(-14, Arena.SURFACE - 8, -3, -8, Arena.SURFACE - 1, 3, Blocks.BEDROCK);
					a.fill(-13, Arena.SURFACE - 7, -2, -9, Arena.SURFACE - 2, 2, Blocks.WATER);
					a.spawn(EntityType.SQUID, -11, Arena.SURFACE - 5, 0);
					a.spawn(EntityType.SQUID, -11, Arena.SURFACE - 4, 1);
					// Walled in by stone: no swimming in, but it can be dug into.
					a.fill(51, Arena.SURFACE - 5, -4, 59, Arena.SURFACE - 1, 4, Blocks.STONE);
					a.fill(52, Arena.SURFACE - 4, -3, 58, Arena.SURFACE - 2, 3, Blocks.WATER);
					W70_FAR[0] = a.spawn(EntityType.SQUID, 55, Arena.SURFACE - 3, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// The far squid is what the scene is about: vanilla takes one more than 32 blocks from any
					// player now and then, and it went while the first two searches took their time (the scene
					// failed with no squid, 4 runs in 4 after WB4). Taken so, another in its place; killed, not.
					// (Not kept by persistence: a mob kept so is a player's, and the bot never hunts it.)
					net.minecraft.world.entity.Entity far = W70_FAR[0];
					if (far != null && far.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED) {
						W70_FAR[0] = c.arena().spawn(EntityType.SQUID, 55, Arena.SURFACE - 3, 0);
					}
					return Scenario.has(Items.INK_SAC, 1).check(c);
				}),

				new Scenario("IC1", "冻住的浅海：冰下面直接是泥土，煤埋在冰面下 9 格（玩家报告：挖开冰变成水，脚泡在水里挖得慢，快挖完就说太慢换一格，一格一格地挖冰）", 3 * MINUTE, (a, bot, me) -> {
					// The grass layer is ice here: ice over a solid block turns into water when it's broken (vanilla).
					a.fill(-15, Arena.SURFACE - 1, -15, 15, Arena.SURFACE - 1, 15, Blocks.ICE);
					a.set(4, Arena.SURFACE - 10, 3, Blocks.COAL_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.STONE_SHOVEL, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1, c -> !(WET[0] |= c.bot().movement().headUnderwater()) && c.logCount("比预计慢太多") <= 1,
						"下水了，或者一步一步超时换地方")),

				new Scenario("IC2", "一格深的浅水里有块含水的下半砖：站在水底或砖上挖，原版是着地的，正常速度，不说太慢", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-6, Arena.SURFACE - 1, -6, 6, Arena.SURFACE - 1, 6, Blocks.WATER);
					a.set(0, Arena.SURFACE - 1, 0, Blocks.STONE_SLAB.defaultBlockState()
							.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true));
					a.set(2, Arena.SURFACE - 4, 1, Blocks.COAL_ORE);
					bot.teleportTo(a.level, a.origin.getX() + 0.5, Arena.SURFACE - 0.5, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.STONE_SHOVEL, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1, c -> !(WET[0] |= c.bot().movement().headUnderwater()) && !c.logHas("比预计慢太多"),
						"下水了，或者有一步超时")),

				new Scenario("W19", "要燧石：近处水底的沙砾不下水挖，去岸上的沙砾，工具不乱换", 6 * MINUTE, (a, bot, me) -> {
					a.fill(8, 34, -4, 16, 35, 4, Blocks.GRAVEL);
					a.fill(8, 36, -4, 16, 40, 4, Blocks.WATER);
					a.fill(24, 39, -3, 28, 40, 3, Blocks.GRAVEL);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.FLINT, 3, Mode.NORMAL);
				}, Scenario.has(Items.FLINT, 3, c -> !(WET[0] |= c.bot().movement().headUnderwater()) && !c.logHas("重新选工具"), "下水了，或者挖的时候换了工具")),

				new Scenario("W20", "只有深水底有黏土：不下水，去别处找", 3 * MINUTE, (a, bot, me) -> {
					a.fill(8, 31, -4, 16, 31, 4, Blocks.CLAY);
					a.fill(8, 32, -4, 16, 40, 4, Blocks.WATER);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.CLAY_BALL, 16, Mode.NORMAL);
				}, staysDry(40)),

				new Scenario("W21", "钻石在瀑布底下（瀑布有岩石檐）", 10 * MINUTE, (a, bot, me) -> {
					a.fill(18, 10, -2, 22, 40, 2, Blocks.AIR); // a shaft 5x5, 30 deep
					a.fill(18, 25, -2, 19, 26, 2, Blocks.STONE); // an overhang half way down
					a.set(22, 40, 0, Blocks.WATER); // the waterfall pours down one side
					a.set(20, 9, 0, Blocks.DIAMOND_ORE);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, Scenario.has(Items.DIAMOND, 1)),

				new Scenario("W25", "钻石在瀑布后面的崖壁里（半山腰）", 6 * MINUTE, (a, bot, me) -> {
					cliffWithWaterfall(a);
					a.set(10, 50, 0, Blocks.DIAMOND_ORE); // right behind the falling water
					teleport(bot, a, -2, Arena.SURFACE, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, Scenario.has(Items.DIAMOND, 1)),

				new Scenario("W26", "结冰的池塘里抓鳕鱼（鱼在冰下，离洞口远）", 5 * MINUTE, (a, bot, me) -> {
					a.fill(4, 36, -6, 18, 39, 6, Blocks.WATER); // a pond 4 deep
					a.fill(4, 40, -6, 18, 40, 6, Blocks.ICE); // frozen over
					teleport(bot, a, 5, Arena.SURFACE, 0);
					for (int i = 0; i < 3; i++) {
						a.spawn(EntityType.COD, 15 + i % 2, 37, 3 + i);
					}
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COD, 1, Mode.NORMAL);
				}, Scenario.has(Items.COD, 1)),

				// What this checks is air under ice (it used to drown, or say there's no path at all);
				// catching fish under water is a matter of its own.
				new Scenario("W27", "刚凿开冰洞下到水里，抓冰下的鳕鱼", 3 * MINUTE, (a, bot, me) -> {
					a.fill(4, 36, -6, 18, 39, 6, Blocks.WATER);
					a.fill(4, 40, -6, 18, 40, 6, Blocks.ICE);
					a.set(5, 40, 0, Blocks.WATER); // the hole it just broke
					teleport(bot, a, 5, 39, 0);
					for (int i = 0; i < 3; i++) {
						a.spawn(EntityType.COD, 15 + i % 2, 37, 3 + i);
					}
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COD, 1, Mode.NORMAL);
					// The move giving up for lack of a path, not one search coming up empty (that's routine
					// when short of air: it goes up for a breath next).
				}, c -> c.logHas("找不到能走的路") || c.logHas("换气的地方里找不到路") ? Scenario.Outcome.fail("在冰下说找不到路（移动放弃了）")
						: c.bot().getInventory().countItem(Items.COD) >= 1 ? Scenario.Outcome.pass("抓到了鱼")
						: c.ended() ? Scenario.Outcome.pass("没淹死、没说找不到路（鱼没抓到）") : null),

				new Scenario("W45", "海带在岩缝里（胳膊够得着，但看不到）：确定到不了就换旁边的，不来回下潜", 4 * MINUTE, (a, bot, me) -> {
					kelpInACrack(a);
					a.set(18, 22, 2, Blocks.KELP);
					teleport(bot, a, 2, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.AGGRESSIVE);
				}, Scenario.has(Items.KELP, 1, c -> c.logCount("该换气了") <= 1, "来回下潜了")),

				new Scenario("W46", "同上但只有岩缝里这一根：说明到不了，不无限循环", 4 * MINUTE, (a, bot, me) -> {
					kelpInACrack(a);
					teleport(bot, a, 2, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.AGGRESSIVE);
				}, c -> c.logCount("该换气了") > 2 ? Scenario.Outcome.fail("来回下潜了")
						: !c.ended() ? null
						: c.bot().lastTaskStatus() == com.vale.helperbot.bot.BotTask.Status.FAILED && java.util.regex.Pattern.compile("附近的.*拿不到").matcher(c.log()).find()
						? Scenario.Outcome.pass("说了拿不到，放弃了") : Scenario.Outcome.fail("结束了（" + c.bot().lastTaskStatus() + "），没说到不了")),

				new Scenario("W47", "决策测试（不走路）：把 2026-11-04 海带日志的气量和位置灌进去，反复决策，不选同一根", MINUTE, (a, bot, me) -> {
					kelpInACrack(a);
					a.set(18, 22, 2, Blocks.KELP);
					return null;
				}, DiveScenes::decideAgainAndAgain),

				new Scenario("W73", "地下湖，湖上有空气，头顶 25 格土石，机器人就在湖边，海带在 4 格外、水下：去拿，不说附近没有（做 W72 时碰到：从地面挖下去的时间也被算成憋着气，一口气干不完，就当没有这个来源）", MINUTE, (a, bot, me) -> {
					a.fill(0, 10, -2, 10, 15, 2, Blocks.AIR);
					a.fill(2, 7, -2, 10, 10, 2, Blocks.WATER);
					a.set(5, 7, 0, Blocks.KELP);
					teleport(bot, a, 1, 10, 0);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> c.bot().getHealth() > 12, "淹着了")),

				new Scenario("W43", "要 4 块黏土：3 格深的水底有（浮在水面够得着），25 格外的岸上也有：去岸上", 4 * MINUTE, (a, bot, me) -> {
					// Reachable from the surface, head out: no dives, but floating it mines 5x slower.
					a.fill(6, 38, -3, 12, 40, 3, Blocks.WATER);
					a.fill(6, 37, -3, 12, 37, 3, Blocks.CLAY);
					a.fill(28, 40, -2, 32, 40, 2, Blocks.CLAY);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.CLAY_BALL, 16, Mode.NORMAL);
				}, Scenario.has(Items.CLAY_BALL, 16, c -> !c.bot().isInWater(), "下水了")),

				new Scenario("W22", "要 4 块黏土：近处 5 格深的水底有，25 格外的岸上也有：去岸上，不下水", 4 * MINUTE, (a, bot, me) -> {
					// By hand under water each block takes a whole dive; the walk is only paid once.
					a.fill(6, 36, -3, 12, 40, 3, Blocks.WATER);
					a.fill(6, 35, -3, 12, 35, 3, Blocks.CLAY);
					a.fill(28, 40, -2, 32, 40, 2, Blocks.CLAY);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.CLAY_BALL, 16, Mode.NORMAL);
				}, Scenario.has(Items.CLAY_BALL, 16, c -> !c.bot().movement().headUnderwater(), "下水了")),

				new Scenario("W37", "只要 1 块黏土：2 格深的水里就在眼前，岸上的在 50 格外：下水拿", 3 * MINUTE, (a, bot, me) -> {
					// The other side of W22: not "never in water", a dive that costs less than the walk.
					a.fill(5, 39, -2, 9, 40, 2, Blocks.WATER);
					a.fill(5, 38, -2, 9, 38, 2, Blocks.CLAY);
					a.fill(52, 40, -2, 56, 40, 2, Blocks.CLAY);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.CLAY_BALL, 4, Mode.NORMAL);
				}, Scenario.has(Items.CLAY_BALL, 4, c -> c.bot().blockPosition().getX() < c.arena().origin.getX() + 30, "走去了远处")),

				new Scenario("W39", "吃饱的时候 11 格深的水底拿海带：疾跑游上来够快，一口气够", 4 * MINUTE, (a, bot, me) -> {
					// At the plain swimming speed the way up alone would take too much of the breath.
					a.fill(6, 30, -2, 10, 40, 2, Blocks.WATER);
					a.set(8, 30, 0, Blocks.KELP);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1)),

				new Scenario("W40", "同上但饿着（不能疾跑）：一口气不够，不下去（去别处找）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(6, 30, -2, 10, 40, 2, Blocks.WATER);
					a.set(8, 29, 0, Blocks.CLAY);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					bot.getFoodData().setFoodLevel(6);
					bot.getFoodData().setSaturation(0);
					return new AcquireTask(me, Items.CLAY_BALL, 4, Mode.NORMAL);
				}, c -> c.bot().getY() < 34 ? Scenario.Outcome.fail("下去了")
						: c.ended() || c.ticks() > MINUTE ? Scenario.Outcome.pass("没下去") : null),

				new Scenario("W41", "站在结冰的池塘上，海带在 4 格深的水底：凿开脚下的冰下去拿，从洞口上来", 4 * MINUTE, (a, bot, me) -> {
					// Nothing tells it to come back by the hole: the hole is simply the cheapest way up.
					a.fill(4, 36, -6, 14, 39, 6, Blocks.WATER);
					a.fill(4, 40, -6, 14, 40, 6, Blocks.ICE);
					a.set(9, 36, 0, Blocks.KELP);
					teleport(bot, a, 9, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> c.bot().getHealth() > 12, "淹着了")),

				new Scenario("W42", "同上但是浮冰（挖开不变水，留个洞）", 4 * MINUTE, (a, bot, me) -> {
					a.fill(4, 36, -6, 14, 39, 6, Blocks.WATER);
					a.fill(4, 40, -6, 14, 40, 6, Blocks.PACKED_ICE);
					a.set(9, 36, 0, Blocks.KELP);
					teleport(bot, a, 9, Arena.SURFACE, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> c.bot().getHealth() > 12, "淹着了")),

				new Scenario("W30", "6 格深的池底一只海泡菜（空手）：一口气下去拿到、捡起来，不来回换气", 3 * MINUTE, (a, bot, me) -> {
					a.fill(6, 35, -2, 10, 40, 2, Blocks.WATER);
					a.set(8, 35, 0, Blocks.SEA_PICKLE);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.SEA_PICKLE, 1, Mode.NORMAL);
				}, Scenario.has(Items.SEA_PICKLE, 1, c -> c.logCount("该换气了") == 0 && !c.logHas("剩下的气不够"),
						"去换了气（说明规划没把挖的时间算进去，或者游的时间算少了）")),

				new Scenario("W31", "6 格深的池底 3 根海带：挖完把掉的捡起来", 4 * MINUTE, (a, bot, me) -> {
					// (A player saw it swim almost up to a drop, turn back, and never go for it again.)
					a.fill(6, 35, -3, 12, 40, 3, Blocks.WATER);
					a.set(7, 35, -2, Blocks.KELP);
					a.set(9, 35, 1, Blocks.KELP);
					a.set(11, 35, -1, Blocks.KELP);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 3, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 3, c -> !c.logHas("不要了") && c.logCount("该换气了") <= 1, "放弃了掉落物，或者每根都被叫上去换气")),

				new Scenario("W32", "矿在湖底下的矿洞里：头在空气里，照常挖", 4 * MINUTE, (a, bot, me) -> {
					// What counts is where the head is when mining, not what's over it.
					a.fill(6, 36, -5, 16, 40, 5, Blocks.WATER);
					a.fill(2, 31, -1, 14, 33, 1, Blocks.AIR);
					a.fill(2, 34, 0, 2, 40, 0, Blocks.AIR);
					a.set(15, 32, 0, Blocks.COAL_ORE);
					teleport(bot, a, 2, 33, 0);
					give(bot, Items.WOODEN_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1, c -> !(WET[0] |= c.bot().movement().headUnderwater()), "下水了")),

				new Scenario("W33", "海底埋着煤（玩家报告：9 分钟下潜 21 次一块没挖到）：不下水，去岸上的煤", 4 * MINUTE, (a, bot, me) -> {
					a.fill(6, 30, -8, 26, 40, 8, Blocks.WATER);
					for (int x = 7; x < 26; x += 3) {
						a.set(x, 27, 0, Blocks.COAL_ORE);
						a.set(x, 28, 3, Blocks.COAL_ORE);
					}
					a.set(-30, 40, 0, Blocks.COAL_ORE);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.WOODEN_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1, c -> !(WET[0] |= c.bot().movement().headUnderwater()), "下水了")),

				new Scenario("W51", "人浮在大水面中央，只有水底的矿：不潜下去，往外走", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-40, 30, -40, 40, 40, 40, Blocks.WATER);
					for (int x = -30; x < 30; x += 4) {
						a.set(x, 28, 2, Blocks.COAL_ORE);
					}
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.WOODEN_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, staysDry(50)),

				new Scenario("W34", "发光墨鱼在水下 20 格附近游（玩家报告）：一口气够不着就直接说明；够得着（游到浅处了）就去，它又游深了就放掉换别处，不来回白跑，也不为水下的它去补方块搭路", 2 * MINUTE, (a, bot, me) -> {
					a.fill(4, 16, -6, 14, 40, 6, Blocks.WATER);
					a.spawn(EntityType.GLOW_SQUID, 9, 18, 0);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.GLOW_INK_SAC, 1, Mode.NORMAL);
				}, c -> c.logCount("该换气了") > 1 ? Scenario.Outcome.fail("潜下去又上来（白跑）")
						: c.logHas("要搭路") ? Scenario.Outcome.fail("为水下的它去补方块搭路（水下放不了，补了也没用）")
						: c.logHas("太深") ? Scenario.Outcome.pass("说明了太深、没去")
						// Where it swims decides (the place of each scene in the run moves it): within one
						// breath it's right to go, and once it's gone deeper, to give it up.
						: c.logHas("这一单不再打它") ? Scenario.Outcome.pass("去过一次，它游深了，放掉了，没来回跑")
						: c.count(Items.GLOW_INK_SAC) > 0 ? Scenario.Outcome.pass("够得着，去打到了")
						: c.ended() ? Scenario.Outcome.fail("结束了，没说太深也没放掉") : null),

				new Scenario("W71", "W34 的水池，发光鱿鱼定在两个搜索曾经说法不一的那一点（8.17, 20.54, -1.33）：在同一份世界上，A* 在两种搜索范围里对“能不能打到它”说法一致（查 W34 时发现：A* 同一档气只留最便宜的一条，把气够的路顶掉了）（只查搜索）", 20, (a, bot, me) -> {
					a.fill(4, 16, -6, 14, 40, 6, Blocks.WATER);
					var squid = a.spawn(EntityType.GLOW_SQUID, 9, 18, 0);
					squid.setNoAi(true);
					squid.setPos(a.origin.getX() + 8.1659386091179, 20.538501652428838, a.origin.getZ() - 1.325419934202287);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					W71_SQUID[0] = squid;
					return null;
				}, c -> {
					BotPlayer bot = c.bot();
					net.minecraft.world.entity.Entity squid = W71_SQUID[0];
					com.vale.helperbot.path.PathGoal goal = com.vale.helperbot.bot.Sight.attackSpot(bot, squid);
					var base = bot.movement().airProfile();
					// The breath a fight under water takes, as the hunt asks (Estimates.Hunt#FIGHT_UNDERWATER_TICKS).
					var air = new com.vale.helperbot.path.Air.Profile(base.now(), base.full(), base.limited(), 80, base.refill(), base.sprintBlocks());
					BlockPos from = bot.blockPosition();
					BlockPos at = squid.blockPosition();
					net.minecraft.world.entity.player.Inventory tools = com.vale.helperbot.game.Digging.copyBag(bot);
					int spare = Mode.spareHealth(bot.getHealth());
					var box = com.vale.helperbot.path.Snapshot.box(c.arena().level, from.getX() - 24, from.getY() - 40, from.getZ() - 24, from.getX() + 24, from.getY() + 10, from.getZ() + 24);
					var boxLimits = new LocalPathfinder.Limits(24, 10, 40, 2_000_000);
					// As RouteSearch#box has it for one target: the bot and the target, and the margin round them.
					int across = Math.max(Math.abs(at.getX() - from.getX()), Math.abs(at.getZ() - from.getZ()));
					var lockLimits = new LocalPathfinder.Limits(across + Budgets.Route.LOCK_MARGIN, Math.max(0, at.getY() - from.getY()) + Budgets.Route.LOCK_MARGIN,
							Math.max(0, from.getY() - at.getY()) + Budgets.Route.LOCK_MARGIN, Budgets.Movement.LOCK_NODES);
					var around = com.vale.helperbot.path.Snapshot.around(c.arena().level, from, lockLimits, true);
					String[] names = {"A*", "A*（追击那样的搜索范围）"};
					LocalPathfinder[] searches = {
							new LocalPathfinder(box, tools, Mode.NORMAL, spare, from, bot.getY(), goal, at, false, boxLimits,
									com.vale.helperbot.path.Avoided.NONE, air, p -> false, true, null),
							new LocalPathfinder(around, tools, Mode.NORMAL, spare, from, bot.getY(), goal, at, false, lockLimits,
									com.vale.helperbot.path.Avoided.NONE, air, p -> false, true, null)};
					StringBuilder said = new StringBuilder();
					java.util.Set<Boolean> answers = new java.util.HashSet<>();
					for (int i = 0; i < searches.length; i++) {
						while (!searches[i].step(1_000_000_000L)) {
						}
						var r = searches[i].result();
						answers.add(r.reachesGoal());
						said.append(names[i]).append("：").append(r.reachesGoal() ? r.steps().size() + " 步能到" : "到不了")
								.append("（").append(searches[i].nodes()).append(" 格）；");
					}
					return answers.size() == 1 ? Scenario.Outcome.pass("说法一致：" + said) : Scenario.Outcome.fail("说法不一：" + said);
				}),

				new Scenario("W35", "浅水里的墨鱼（水下 3 格）：照样能打到墨囊", 3 * MINUTE, (a, bot, me) -> {
					a.fill(4, 35, -6, 14, 40, 6, Blocks.WATER);
					for (int i = 0; i < 2; i++) {
						a.spawn(EntityType.SQUID, 8 + i, 37, 0);
					}
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.INK_SAC, 1, Mode.NORMAL);
				}, Scenario.has(Items.INK_SAC, 1)),

				new Scenario("W52", "5 根海带在封死的水洞里，从地面能挖进去：挖进去拿", 3 * MINUTE, (a, bot, me) -> {
					a.fill(8, 30, -3, 16, 36, 3, Blocks.WATER);
					for (int x = 9; x < 16; x += 2) {
						a.set(x, 30, 0, Blocks.KELP);
					}
					a.set(12, 30, 2, Blocks.KELP);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> !c.logHas("都到不了"), "说到不了")),

				new Scenario("W54", "鳕鱼在封死的水洞里，从地面能挖进去（玩家报告）：挖进去打", 3 * MINUTE, (a, bot, me) -> {
					a.fill(8, 34, -2, 12, 37, 2, Blocks.WATER);
					a.spawn(EntityType.COD, 10, 35, 0);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COD, 1, Mode.NORMAL);
				}, Scenario.has(Items.COD, 1)),

				new Scenario("W55", "一片 120 格见方、30 格深的海，海带都封在水下的石盒里：一次搜完要多久（看说明里的时间，不算对错）", 3 * MINUTE, (a, bot, me) -> {
					a.fill(0, 11, -60, 119, 40, 59, Blocks.WATER);
					for (int x = 10; x < 110; x += 20) {
						for (int z = -50; z < 50; z += 20) {
							a.fill(x - 1, 34, z - 1, x + 2, 37, z + 1, Blocks.STONE);
							a.fill(x + 1, 35, z, x + 1, 36, z, Blocks.WATER);
							a.set(x, 36, z, Blocks.WATER);
							a.set(x, 35, z, Blocks.KELP);
						}
					}
					teleport(bot, a, -3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					give(bot, Items.IRON_PICKAXE, 1);
					return new com.vale.helperbot.task.GatherTask(me, Items.KELP, 1, Mode.NORMAL);
				}, c -> {
					int at = c.log().indexOf("全量");
					return at >= 0 ? Scenario.Outcome.pass(c.log().substring(at, c.log().indexOf(10, at)))
							: c.ended() ? Scenario.Outcome.fail("没搜") : null;
				}),

				new Scenario("W56", "总闸：有水下呼吸，站在水底，要的煤就在脚下：头在水下不挖", 2 * MINUTE, (a, bot, me) -> {
					a.fill(4, 34, -4, 12, 40, 4, Blocks.WATER);
					a.set(8, 33, 0, Blocks.COAL_ORE);
					teleport(bot, a, 8, 34, 0);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WATER_BREATHING, 20 * 600));
					give(bot, Items.WOODEN_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> !c.arena().level.getBlockState(c.arena().at(8, 33, 0)).is(Blocks.COAL_ORE) ? Scenario.Outcome.fail("头在水下把煤挖了")
						: c.ticks() > 400 ? Scenario.Outcome.pass("20 秒没挖") : null),

				new Scenario("W59", "海带比人低，但要翻过比人高 12 格的墙：翻过去拿到", 3 * MINUTE, (a, bot, me) -> {
					a.fill(7, 41, -4, 15, 53, 4, Blocks.STONE);
					a.fill(8, 34, -3, 14, 40, 3, Blocks.WATER);
					a.fill(8, 41, -3, 14, 53, 3, Blocks.AIR);
					for (int i = 0; i < 13; i++) {
						a.fill(i - 6, 41, -1, i - 6, 41 + i, 1, Blocks.STONE); // the ramp up to the top of the wall
					}
					a.set(11, 34, 0, Blocks.KELP);
					teleport(bot, a, -9, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> !c.logHas("都到不了"), "说到不了")),

				// Going by what costs the least air, however far, it would go over the wall to the kelp there.
				new Scenario("W75", "近处水塘底有海带，要潜下去；翻过比人高 12 格的墙还有一处，海带长到水面、不费气，但远得多：拿近的，不翻墙", 2 * MINUTE, (a, bot, me) -> {
					a.fill(4, 31, -2, 8, 40, 2, Blocks.WATER);
					a.set(6, 31, 0, Blocks.KELP);
					a.fill(27, 41, -4, 35, 53, 4, Blocks.STONE);
					a.fill(28, 34, -3, 34, 40, 3, Blocks.WATER);
					a.fill(28, 41, -3, 34, 53, 3, Blocks.AIR);
					for (int i = 0; i < 13; i++) {
						a.fill(i + 14, 41, -1, i + 14, 41 + i, 1, Blocks.STONE); // the ramp up to the top of the wall
					}
					a.fill(31, 34, 0, 31, 39, 0, Blocks.KELP_PLANT);
					a.set(31, 40, 0, Blocks.KELP);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, c -> c.bot().getX() > c.arena().at(12, 41, 0).getX() ? Scenario.Outcome.fail("放着近的不拿，翻墙去了远的那处")
						: Scenario.has(Items.KELP, 1).check(c)),

				new Scenario("W80", "一条水道，近处水底有海带，要潜下去；30 格外还有一棵长到水面，不费气，但远得多，两处一样深浅：拿近的（挑最快到手的，不是最省气的）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(4, 31, -2, 44, 40, 2, Blocks.WATER);
					a.set(6, 31, 0, Blocks.KELP);
					a.fill(30, 31, 0, 30, 39, 0, Blocks.KELP_PLANT);
					a.set(30, 40, 0, Blocks.KELP);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, c -> c.bot().getX() > c.arena().at(14, 41, 0).getX() ? Scenario.Outcome.fail("放着近的不拿，去了远的那处")
						: Scenario.has(Items.KELP, 1).check(c)),

				new Scenario("W81", "头已经在水下：直线最近的海带隔着一堵基岩墙，要绕二十多格；另一边稍远的一棵游过去就是：拿好走的那棵（在水下也是一起问路，不是按直线挑一棵）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-10, 33, -12, 10, 40, 12, Blocks.WATER);
					a.fill(2, 33, -12, 2, 44, 10, Blocks.BEDROCK);
					a.set(4, 33, 0, Blocks.KELP);
					a.set(-7, 33, 0, Blocks.KELP);
					teleport(bot, a, 0, 34, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, c -> c.bot().getX() > c.arena().at(2, 41, 0).getX() || !c.arena().level.getBlockState(c.arena().at(4, 33, 0)).is(Blocks.KELP) ? Scenario.Outcome.fail("绕过墙去拿直线近的那棵了")
						: Scenario.has(Items.KELP, 1).check(c)),

				new Scenario("W62", "人在海面，要的煤埋在岸边地下很深（玩家报告：反复潜到海底）：不下潜，上岸再挖", 6 * MINUTE, (a, bot, me) -> {
					a.fill(4, 28, -30, 70, 40, 30, Blocks.WATER);
					a.set(0, 10, 0, Blocks.COAL_ORE);
					teleport(bot, a, 14, 40, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1, c -> !(WET[0] |= c.bot().movement().headUnderwater() && c.bot().getY() < 39), "潜下去了")),

				new Scenario("W64", "干洞穴隔着石头，旁边封闭水洞里有几只鱿鱼（玩家报告）：挖进去一只只打完，掉的都捡", 6 * MINUTE, (a, bot, me) -> {
					a.fill(8, 28, -3, 14, 35, 3, Blocks.WATER);
					a.fill(2, 31, -1, 4, 33, 1, Blocks.AIR);
					for (int i = 0; i < 5; i++) {
						a.spawn(EntityType.GLOW_SQUID, 10 + i, 31, i - 2);
					}
					teleport(bot, a, 3, 31, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.GLOW_INK_SAC, 3, Mode.NORMAL);
				}, Scenario.has(Items.GLOW_INK_SAC, 3)),

				new Scenario("W65", "大海中央，煤埋在海床下很深：一个地方的搜索额度用完就走开，不一块块搜", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-100, 30, -100, 100, 40, 100, Blocks.WATER);
					for (int x = -60; x <= 60; x += 6) {
						for (int z = -60; z <= 60; z += 6) {
							a.set(x, 12, z, Blocks.COAL_ORE);
						}
					}
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> c.logCount("全量搜了") - c.logCount("放大到框外") > 8 ? Scenario.Outcome.fail("一块块搜了") // (blocks, not looks. The budget of a place is in cells: at some 150 thousand a search it goes to seven)
						: c.bot().position().distanceTo(c.arena().at(0, 40, 0).getBottomCenter()) > 40 ? Scenario.Outcome.pass("走开了")
						: c.ended() ? Scenario.Outcome.fail("任务结束了") : null),

				new Scenario("W66", "海中小岛，煤埋在岛下：有地方开挖，上岛挖", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-40, 30, -40, 40, 40, 40, Blocks.WATER);
					a.fill(12, 30, -3, 18, 41, 3, Blocks.STONE);
					a.set(15, 25, 0, Blocks.COAL_ORE);
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1)),

				new Scenario("W67", "结冰的大海，煤埋在海床下：冰面能开挖，但水下走不通，一片只搜一次，很快走开", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-60, 30, -60, 60, 39, 60, Blocks.WATER);
					a.fill(-60, 40, -60, 60, 40, 60, Blocks.ICE);
					for (int x = -24; x <= 24; x += 6) {
						a.set(x, 12, 6, Blocks.COAL_ORE);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(0, 41, 0).getBottomCenter()) > 30 || c.count(Items.COAL) > 0 ? Scenario.Outcome.pass("没卡在原地")
						: c.ended() ? Scenario.Outcome.pass("结束了") : null),

				new Scenario("W68", "海底干洞穴里没矿，走开的路上有矿：路上看到就停下来挖", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-120, 34, -120, 120, 40, 120, Blocks.WATER);
					a.fill(-2, 28, -2, 2, 30, 2, Blocks.AIR);
					a.fill(3, 28, 0, 40, 30, 0, Blocks.AIR);
					a.set(41, 29, 0, Blocks.COAL_ORE);
					teleport(bot, a, 0, 28, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1)),

				new Scenario("W36", "9 格深的水底拿海带：用游泳姿态潜下去", 3 * MINUTE, (a, bot, me) -> {
					a.fill(4, 32, -4, 12, 40, 4, Blocks.WATER);
					a.set(8, 32, 0, Blocks.KELP);
					teleport(bot, a, 2, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					SWAM[0] = false;
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, c -> {
					SWAM[0] |= c.bot().isSwimming();
					return c.bot().getInventory().countItem(Items.KELP) >= 1
							? (SWAM[0] ? Scenario.Outcome.pass("拿到了，用了游泳姿态") : Scenario.Outcome.fail("拿到了，但一直没用游泳姿态"))
							: c.ended() ? Scenario.Outcome.fail("没拿到") : null;
				})
		);
	}

	/** It never puts its head under, and goes off to look elsewhere: this far from the start is enough to tell. */
	private static Scenario.Check staysDry(int blocks) {
		return c -> {
			if (c.bot().getY() < Arena.SURFACE - 3) { // (swimming along the top dips the head: that's not going down)
				return Scenario.Outcome.fail("潜下去了");
			}
			return c.ended() || c.bot().distanceToSqr(c.arena().origin.getCenter()) > blocks * blocks
					? Scenario.Outcome.pass("没下水，走开了") : null;
		};
	}

	/** Water 19 deep with a kelp in a crack in a shelf: in arm's reach from on top, but not in sight from anywhere. */
	private static void kelpInACrack(Arena a) {
		a.fill(4, 22, -8, 24, 40, 8, Blocks.WATER);
		a.fill(10, 22, -3, 15, 25, 3, Blocks.STONE);
		a.set(13, 23, 0, Blocks.WATER);
		a.set(12, 23, 0, Blocks.KELP);
	}

	/**
	 * The decision alone, with no walking: rounds of "pick the next target, go by what the planner
	 * says", from the heights and breaths in the log of the player's kelp dives. The crack must come
	 * up once and never again, its neighbour neither, until the breath really is bigger or it's far off.
	 */
	private static Scenario.Outcome decideAgainAndAgain(Scenario.Context c) {
		Arena a = c.arena();
		BotPlayer bot = c.bot();
		BlockPos crack = a.at(12, 23, 0), near = a.at(12, 25, 0), open = a.at(18, 22, 2);
		int[][] rounds = {{12, 41, 300, 360}, {12, 37, 290, 360}, {12, 31, 116, 360}, {10, 36, 75, 360}, {12, 34, 92, 340},
				{13, 41, 350, 360}, {12, 41, 360, 360}, {8, 41, 300, 360}, {12, 41, 300, 360}, {12, 41, 300, 360}};
		com.vale.helperbot.task.OutOfReach memory = new com.vale.helperbot.task.OutOfReach();
		int searched = 0;
		for (int[] r : rounds) {
			BlockPos from = a.at(r[0], r[1], 0);
			if (memory.covers(near, r[3], from, () -> false) != memory.covers(crack, r[3], from, () -> false)) {
				return Scenario.Outcome.fail("旁边的方块和岩缝判断不一致");
			}
			if (!memory.covers(crack, r[3], from, () -> false)) {
				searched++;
				String verdict = verdictOn(a, bot, crack, from, r[2], r[3]);
				if (verdict != null) {
					return Scenario.Outcome.fail("第 " + searched + " 次：" + verdict);
				}
				memory.noWay(crack, r[3], from);
			}
			if (memory.covers(open, r[3], from, () -> false)) {
				return Scenario.Outcome.fail("开阔处的海带被连带排除了");
			}
		}
		if (searched != 1) {
			return Scenario.Outcome.fail(rounds.length + " 轮里下潜了 " + searched + " 次");
		}
		boolean bigger = !memory.covers(crack, 380, a.at(12, 41, 0), () -> false);
		boolean farOff = !memory.covers(crack, 360, a.at(200, 41, 0), () -> false);
		return bigger && farOff ? Scenario.Outcome.pass(rounds.length + " 轮只判断 1 次；气变多或走远才重判")
				: Scenario.Outcome.fail("气变多：" + bigger + "，走远：" + farOff);
	}

	/** W70's far squid (see there). */
	private static final net.minecraft.world.entity.Entity[] W70_FAR = {null};
	/** W71: the squid held where the searches once disagreed. */
	private static final net.minecraft.world.entity.Entity[] W71_SQUID = {null};

	/** Is there really nowhere to mine it from? Null if so, otherwise where. */
	private static String verdictOn(Arena a, BotPlayer bot, BlockPos block, BlockPos from, int air, int full) {
		var goal = com.vale.helperbot.path.MineSpot.reachGoal(block, bot.blockInteractionRange() - 0.3, bot.getEyeHeight(), true, false, 0);
		for (BlockPos p : BlockPos.betweenClosed(block.offset(-5, -5, -5), block.offset(5, 5, 5))) {
			if (!Double.isNaN(com.vale.helperbot.path.Foothold.floorHeight(a.level, p)) && goal.test(a.level, p)) {
				return "能站在 " + p.toShortString() + " 挖到";
			}
		}
		return null;
	}

	/** W36: whether the bot was seen in the swimming pose. */
	private static final boolean[] SWAM = new boolean[1];
}
