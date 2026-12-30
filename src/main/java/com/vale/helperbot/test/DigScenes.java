package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import com.vale.helperbot.task.ComeTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/**
 * What it does to blocks and they to it: digging through, sand coming down, lava, how long it takes by the game's own clock, whether
 * the body fits.
 */
final class DigScenes {
	private DigScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("LV1", "一格宽的石头堤穿过岩浆池（岩浆比脚低一层），堤那头的小岛上有铁矿：沿着堤走过去挖（不会被击退）", 2 * MINUTE, (a, bot, me) -> {
					// Bedrock under it all: no way under the pool, the causeway is the only way over.
					a.fill(-2, Arena.SURFACE - 6, -8, 16, Arena.SURFACE - 3, 8, Blocks.BEDROCK);
					a.fill(-2, Arena.SURFACE - 2, -8, 16, Arena.SURFACE - 2, 8, Blocks.STONE);
					a.fill(2, Arena.SURFACE - 1, -7, 15, Arena.SURFACE - 1, 7, Blocks.LAVA);
					a.fill(2, Arena.SURFACE - 1, 0, 11, Arena.SURFACE - 1, 0, Blocks.STONE);
					// A 5x5 island, the ore in the middle: what it drops lands on stone, not in the lava.
					a.fill(11, Arena.SURFACE - 1, -2, 15, Arena.SURFACE - 1, 2, Blocks.STONE);
					a.set(13, Arena.SURFACE, 0, Blocks.IRON_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().isOnFire() || c.bot().isInLava() || !c.bot().isAlive()) {
						return Scenario.Outcome.fail("掉进岩浆或着火了");
					}
					return c.bot().getInventory().countItem(Items.RAW_IRON) >= 1 ? Scenario.Outcome.pass("沿着堤走过去挖到了") : null;
				}),

				new Scenario("LV2", "同样的堤，铁矿就在堤上一块石头的正下方（那块石头两边就是岩浆）：不从堤上往下挖", MINUTE, (a, bot, me) -> {
					// Bedrock under it all: no way under the pool, the causeway is the only way over.
					a.fill(-2, Arena.SURFACE - 6, -8, 16, Arena.SURFACE - 3, 8, Blocks.BEDROCK);
					a.fill(-2, Arena.SURFACE - 2, -8, 16, Arena.SURFACE - 2, 8, Blocks.STONE);
					a.fill(2, Arena.SURFACE - 1, -7, 15, Arena.SURFACE - 1, 7, Blocks.LAVA);
					a.fill(2, Arena.SURFACE - 1, 0, 11, Arena.SURFACE - 1, 0, Blocks.STONE);
					a.set(6, Arena.SURFACE - 2, 0, Blocks.IRON_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().isOnFire() || c.bot().isInLava() || !c.bot().isAlive()) {
						return Scenario.Outcome.fail("掉进岩浆或着火了");
					}
					if (!c.arena().level.getBlockState(c.arena().at(6, Arena.SURFACE - 1, 0)).is(Blocks.STONE)) {
						return Scenario.Outcome.fail("把堤上两边是岩浆的那块石头挖开了");
					}
					if (c.bot().getInventory().countItem(Items.RAW_IRON) >= 1) {
						return Scenario.Outcome.pass("从别处安全地挖到了，堤没挖开");
					}
					if (c.ticks() < 50 * 20) {
						return null;
					}
					return c.logHas("到不了 " + c.arena().at(6, Arena.SURFACE - 2, 0).toShortString())
							? Scenario.Outcome.pass("找过去铁矿的路，50 秒没挖开堤（拿不到也行，不能拿命换）")
							: Scenario.Outcome.fail("50 秒里没去找到铁矿的路");
				}),

				// In lava (2026-12-24): it sank to the bottom and stayed, the planner had no step to take from in there.
				new Scenario("LV3", "泡在岩浆池中间，离岸 4 格（有抗火），要去 40 格外：先游上岸，再接着走到", MINUTE, (a, bot, me) -> {
					lavaPool(a, 4, 3);
					teleport(bot, a, -6, Arena.SURFACE, 0);
					fireproof(bot);
					return first(() -> teleport(bot, a, 0, Arena.SURFACE - 2, 0), farTrip(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
				}, c -> c.bot().getBlockX() >= c.arena().origin.getX() + 22 ? Scenario.Outcome.pass("上岸走到了（" + c.logCount("从岩浆里出来了") + " 次出岩浆）")
						: c.ended() ? Scenario.Outcome.fail("没走到就结束了") : null),

				new Scenario("LV4", "没有抗火，满血，掉进池子最边上一格的岩浆里：马上爬上岸，身上的火烧完了还活着", MINUTE, (a, bot, me) -> {
					lavaPool(a, 4, 3);
					teleport(bot, a, 6, Arena.SURFACE, 0);
					return first(() -> teleport(bot, a, 4, Arena.SURFACE, 0), null);
				}, c -> c.logCount("从岩浆里出来了") > 0 && !c.bot().isOnFire() ? Scenario.Outcome.pass("火灭时血剩 " + c.bot().getHealth())
						: c.ticks() > 600 ? Scenario.Outcome.fail("30 秒了还没出来") : null),

				new Scenario("LV5", "从 30 格高处掉进 8 格深的岩浆池（有抗火），离岸 3 格：沉不到底，不摔伤，游得上来", MINUTE, (a, bot, me) -> {
					lavaPool(a, 3, 8);
					teleport(bot, a, 5, Arena.SURFACE, 0);
					fireproof(bot);
					MAX_Y[0] = Integer.MAX_VALUE; // here: the lowest it got
					return first(() -> teleport(bot, a, 0, Arena.SURFACE + 30, 0), null);
				}, c -> {
					MAX_Y[0] = Math.min(MAX_Y[0], c.bot().getBlockY());
					if (c.bot().getHealth() < 20) {
						return Scenario.Outcome.fail("受伤了（血 " + c.bot().getHealth() + "）");
					}
					// Vanilla: from 20 up 3.2 blocks down, from 45, 4.4.
					int deep = Arena.SURFACE - MAX_Y[0];
					return c.logCount("从岩浆里出来了") == 0 ? c.ticks() > 600 ? Scenario.Outcome.fail("30 秒了还没出来") : null
							: deep >= 3 && deep <= 6 ? Scenario.Outcome.pass("最深到第 " + deep + " 格，用了 " + c.ticks() + " 刻")
							: Scenario.Outcome.fail("沉到第 " + deep + " 格，应该是第 4 格上下");
				}),

				new Scenario("LV6", "站在平地上，岩浆源放在两格外流过来（有抗火）：流到脚下就走开，走到流不到的地方", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					fireproof(bot);
					return first(() -> a.set(2, Arena.SURFACE, 0, Blocks.LAVA), null);
				}, c -> c.ticks() < 400 ? null : c.bot().isInLava() ? Scenario.Outcome.fail("20 秒了还泡在里面")
						: c.logCount("在岩浆里") == 0 ? Scenario.Outcome.fail("场景没搭对：岩浆没流到它脚下") : Scenario.Outcome.pass("出来了，在 " + c.bot().blockPosition().subtract(c.arena().origin).toShortString())),

				new Scenario("LV7", "岩浆池四面是两格高的墙，上不去（有抗火），要去 40 格外：浮在面上，说到不了，不卡在那里", MINUTE, (a, bot, me) -> {
					a.fill(-6, Arena.SURFACE - 6, -6, 6, Arena.SURFACE + 1, 6, Blocks.BEDROCK);
					a.fill(-3, Arena.SURFACE - 5, -3, 3, Arena.SURFACE + 1, 3, Blocks.AIR);
					a.fill(-3, Arena.SURFACE - 5, -3, 3, Arena.SURFACE - 1, 3, Blocks.LAVA);
					teleport(bot, a, 5, Arena.SURFACE + 2, 0);
					fireproof(bot);
					return first(() -> teleport(bot, a, 0, Arena.SURFACE - 3, 0), farTrip(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
				}, c -> {
					if (!c.ended() || c.ticks() < 200) {
						return null;
					}
					double y = c.bot().getY();
					return y > Arena.SURFACE - 1 ? Scenario.Outcome.pass("说到不了，浮在 y=" + String.format("%.2f", y)) : Scenario.Outcome.fail("沉到 y=" + String.format("%.2f", y));
				}),

				// Lava comes in where water would (2026-12-24, see path/Flood): it used to look at the block's own six sides only.
				new Scenario("LV8", "洞里有一块铁矿，上面压着两块沙砾，上面那块沙砾旁边是岩浆；10 格外还有一块没岩浆的：不挖会放岩浆进来的，去挖另一块", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-6, 19, -6, 16, 33, 6, Blocks.STONE);
					a.fill(-3, 24, -1, 12, 25, 1, Blocks.AIR); // a tunnel, the ore at its feet's height in the north wall
					a.set(0, 24, -2, Blocks.IRON_ORE);
					a.fill(0, 25, -2, 0, 26, -2, Blocks.GRAVEL);
					a.fill(-1, 26, -4, 1, 26, -3, Blocks.LAVA);
					a.set(10, 24, -2, Blocks.IRON_ORE);
					teleport(bot, a, -2, 24, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, c -> {
					if (!c.arena().level.getBlockState(c.arena().at(0, 24, -2)).is(Blocks.IRON_ORE)) {
						return Scenario.Outcome.fail("把压着沙砾、旁边是岩浆的那块挖了");
					}
					return c.bot().getInventory().countItem(Items.RAW_IRON) >= 1 ? Scenario.Outcome.pass("挖了没岩浆的那块") : null;
				}),

				new Scenario("LV9", "哪些方块因为岩浆不许挖：贴着的、上面隔着空格的、压着的沙砾旁边有的都不许；沙砾旁边没有、中间隔着石头的可以", MINUTE, (a, bot, me) -> {
					a.fill(-2, 19, -4, 32, 36, 4, Blocks.STONE);
					return null;
				}, DigScenes::lavaHeldBack),

				new Scenario("DG1", "铁矿在正下方 13 格的实心石头里：一路往下挖，每挖一格不重新规划（玩家报告：每挖一块都说“不在这一步的起点”）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-2, Arena.SURFACE - 15, -2, 2, Arena.SURFACE - 1, 2, Blocks.STONE);
					a.set(0, Arena.SURFACE - 14, 0, Blocks.IRON_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, c -> {
					long replans = c.log().lines().filter(l -> l.contains("不在这一步的起点")).count();
					if (replans >= 3) {
						return Scenario.Outcome.fail("挖下去的路上重新规划了 " + replans + " 次（每挖一格掉下去就当成离开了路线）");
					}
					return c.bot().getInventory().countItem(Items.RAW_IRON) >= 1 ? Scenario.Outcome.pass("挖到了，中途“不在起点”" + replans + " 次") : null;
				}),

				new Scenario("BB1", "对答案：身体放不放得下、站没站着、落下来脚多高，按身体的框算的，和游戏自己的碰撞一样；算在哪一格，和拿游戏的碰撞一格格试出来的一样；每种方块状态都问，周围和位置随机", 20, (a, bot, me) -> {
					BODY_MARKS[0] = BodyExam.run(bot, 4);
					return null;
				}, c -> {
					BodyExam.Marks m = BODY_MARKS[0];
					m.first.values().stream().limit(20).forEach(f -> com.vale.helperbot.HelperBot.LOGGER.warn("BB1 {}", f));
					String said = m.asked + " 题，错 " + m.wrong + (m.wrong > 0 ? "：" + m.kinds : "") + "；没考（形状伸出自己那格）：" + m.reachOut + "；当成平顶的（中间的坑走过去掉不进去）：" + m.holes;
					return m.wrong == 0 && m.asked > 0 ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
				}),

				new Scenario("BB2", "对答案：机器人自己在各种方块上、旁边、水里站一遍，落稳以后，按身体的框算的“站没站着、脚多高”和它实际的一样；算它在的那一格，身子放得到正中间", MINUTE, (a, bot, me) -> {
					BodyExam.buildPoses(a);
					return null;
				}, c -> {
					String said = BodyExam.tickPoses(c.arena(), c.bot(), c.ticks() - 1);
					return said == null ? null : said.endsWith(" 0") ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
				}),

				new Scenario("BB3", "三格宽都是基岩的窄道，地面一格一格换成含水的楼梯、树叶、上半砖、红树根、玻璃板，还有漏斗、炼药锅、堆肥桶：都从上面走过去，一块不挖", 20 * 20, (a, bot, me) -> {
					a.fill(-2, 17, -2, 20, 25, 2, Blocks.BEDROCK);
					a.fill(0, 20, 0, 18, 22, 0, Blocks.AIR);
					for (int i = 0; i < LANE.size(); i++) {
						a.level.setBlock(a.at(3 + i, 19, 0), LANE.get(i), 18);
					}
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					me.setPos(a.origin.getX() + 18.5, 20, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					for (int i = 0; i < LANE.size(); i++) {
						if (!c.arena().level.getBlockState(c.arena().at(3 + i, 19, 0)).is(LANE.get(i).getBlock())) {
							return Scenario.Outcome.fail("把地面挖了：" + LANE.get(i).getBlock());
						}
					}
					return c.bot().getX() - c.arena().origin.getX() > 16 ? Scenario.Outcome.pass("走过去了，" + c.ticks() + " 刻") : null;
				}),

				new Scenario("BB4", "石头里一口一格宽的井，沙子掉下来埋住了机器人的腿，玩家在旁边 12 格的石头里：能把自己挖出来，走过去", MINUTE, (a, bot, me) -> {
					a.fill(0, 20, 0, 0, 23, 0, Blocks.AIR);
					a.fill(12, 20, 0, 12, 21, 0, Blocks.AIR);
					bot.teleportTo(a.level, a.origin.getX() + 0.5, 20, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					a.set(0, 20, 0, Blocks.SAND);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					me.setPos(a.origin.getX() + 12.5, 20, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().getX() - c.arena().origin.getX() > 9 ? Scenario.Outcome.pass("挖出来了，" + c.ticks() + " 刻") : null),

				new Scenario("BB5", "石头里一个两格的坑，机器人紧贴着坑里的栅栏站，要挖路去 40 格外：算它在旁边那格，不从栅栏正中间规划，不对着栅栏白试", 30 * 20, (a, bot, me) -> {
					a.fill(-1, 20, 0, 0, 22, 0, Blocks.AIR);
					a.set(0, 20, 0, Blocks.OAK_FENCE);
					bot.teleportTo(a.level, a.origin.getX() + 0.05, 20, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(0, 21, -40), Mode.NORMAL);
				}, c -> c.logHas("前进方向被挡住") ? Scenario.Outcome.fail("对着栅栏走，被挡住了")
						: c.bot().getZ() - c.arena().origin.getZ() < -6 ? Scenario.Outcome.pass("挖出去了，" + c.ticks() + " 刻") : null),

				new Scenario("BB6", "同 BB5，换成楼梯，站在矮的那半边，往楼梯低的一头挖出去：算它在旁边那格，脚高也按那格的地面算，不当它悬着（悬着挖慢 5 倍，它会先爬上楼梯再挖）", 20 * 20, (a, bot, me) -> {
					a.fill(-1, 20, 0, 0, 22, 0, Blocks.AIR);
					a.set(0, 20, 0, stairs(net.minecraft.core.Direction.EAST));
					bot.teleportTo(a.level, a.origin.getX() + 0.19, 20.5, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(-40, 21, 0), Mode.NORMAL);
				}, c -> c.bot().getX() - c.arena().origin.getX() < -7 ? Scenario.Outcome.pass("挖出去了，" + c.ticks() + " 刻") : null),

				new Scenario("BB7", "基岩里一条楼梯，机器人站在半路一级的矮半边，玩家在上面：直接往上走，不先退回下面一级", 200, (a, bot, me) -> {
					a.fill(-2, 15, -1, 12, 36, 1, Blocks.BEDROCK);
					a.fill(-1, 20, 0, -1, 23, 0, Blocks.AIR);
					for (int i = 0; i <= 10; i++) {
						a.fill(i, 20 + i, 0, i, 23 + i, 0, Blocks.AIR);
						a.set(i, 20 + i, 0, stairs(net.minecraft.core.Direction.EAST));
					}
					a.fill(11, 31, 0, 11, 33, 0, Blocks.AIR);
					bot.teleportTo(a.level, a.origin.getX() + 5.15, 25.5, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					me.setPos(a.origin.getX() + 11.5, 31, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().getY() < 25.4 ? Scenario.Outcome.fail("先往下退了")
						: c.bot().getX() - c.arena().origin.getX() > 9.4 ? Scenario.Outcome.pass("走上去了，" + c.ticks() + " 刻") : null),

				new Scenario("BB8", "离地 50 格的一块平台，机器人被推到边上，身子大半在外面，要放工作台合成木镐：往里站，不往外走掉下去", 200, (a, bot, me) ->
						onLedge(a, bot, me, 4.1, 91), DigScenes::stayedUp),

				new Scenario("BB9", "同 BB8，边上是一级楼梯，机器人站在矮的那半边，外面齐平的一格是岩浆，身子碰着：往上迈到楼梯顶上，不站着烧死", 200, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = onLedge(a, bot, me, 3.81, 91.5);
					a.set(3, 91, 0, stairs(net.minecraft.core.Direction.WEST));
					a.fill(4, 90, -1, 5, 91, 1, Blocks.STONE);
					a.set(4, 91, 0, Blocks.LAVA);
					return task;
				}, c -> c.ticks() < 40 ? null : c.bot().movement().inLava() ? Scenario.Outcome.fail("还在岩浆里") : Scenario.Outcome.pass("上来了，剩 " + c.bot().getHealth() + " 点血")),

				new Scenario("M9", "站在一排栅栏顶上（矿井的支撑架）：能走下来，不卡死", 2 * MINUTE, (a, bot, me) -> {
					// A line of fences with walls of stone beside them: no way off but along the top, or down the end.
					a.fill(3, 41, -3, 3, 41, 3, Blocks.OAK_FENCE);
					a.fill(2, 41, -3, 2, 43, 3, Blocks.STONE);
					a.fill(4, 41, -3, 4, 43, 3, Blocks.STONE);
					bot.teleportTo(a.level, a.origin.getX() + 3.5, 42.5, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					me.setPos(a.origin.getX() + 3.5, Arena.SURFACE, a.origin.getZ() + 12.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.ended() ? (c.logHas("找不到路") ? Scenario.Outcome.fail("卡住了") : Scenario.Outcome.pass("走下来了")) : null),

				new Scenario("B6", "放方块的每种拒绝原因（不走路）", MINUTE, (a, bot, me) -> {
					protect(a, 32, 0);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 8);
					return null;
				}, DigScenes::placementReasons),

				new Scenario("SD1", "石头隧道，头顶 4 格高的沙砾：挖开以后等沙砾落稳、挖掉再走，不把头埋进去（翻 Baritone 的提交历史想到的：头卡在沙砾里 56 刻，血 20 → 16）", 90 * 20, (a, bot, me) -> {
					a.fill(-4, 0, -2, 15, 32, 2, Blocks.BEDROCK);
					a.fill(-3, 20, 0, 0, 21, 0, Blocks.AIR);
					a.fill(1, 20, 0, 10, 21, 0, Blocks.STONE);
					a.fill(11, 20, 0, 13, 21, 0, Blocks.AIR);
					a.fill(2, 22, 0, 9, 25, 0, Blocks.GRAVEL);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 12.5, 20, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.DIAMOND_SHOVEL, 1);
					give(bot, Items.COBBLESTONE, 64);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					if (c.bot().isInWall()) {
						return Scenario.Outcome.fail("头埋在沙砾里了（第 " + c.ticks() + " 刻）");
					}
					boolean there = c.bot().position().distanceTo(c.arena().at(12, 20, 0).getBottomCenter()) <= 3;
					return there ? Scenario.Outcome.pass("到了，" + c.ticks() + " 刻，重新规划 " + c.logCount("重新规划") + " 次") : c.ended() ? Scenario.Outcome.fail("没走到") : null;
				}),

				// 2026-12-20 (soak dive-glow24, drowned): what the world is once a block is dug. Each has a dry way round, longer.
				digUp("DW1", "从干洞里挖台阶往上，上面两格沙砾，沙砾上面是海，另有一条远一点的干路：规划以为的世界和挖开以后的一样，不挖到一半被水灌进来困住（实测淹死：以为挖开是干的，沙砾掉下来，海跟着进来）", Items.IRON_PICKAXE, a -> {
					a.fill(1, 25, 0, 1, 27, 0, Blocks.WATER);
					a.fill(1, 23, 0, 1, 24, 0, Blocks.GRAVEL);
				}, false),
				digUp("DW2", "从干洞里挖台阶往上要挖三块，第一块（头顶那块）旁边就是水，没有沙砾，另有一条远一点的干路：第一块挖开水就进来，头在水里，后两块不许挖，规划要知道", Items.STONE_PICKAXE, a -> {
					a.fill(-3, 22, 0, -1, 23, 0, Blocks.WATER);
				}, false),
				digUp("DW3", "同 DW1，但沙砾和海之间隔着一块基岩：沙砾掉下来，水进不来，照样从这里挖上去，不绕远（防误判）", Items.IRON_PICKAXE, a -> {
					a.fill(1, 26, 0, 1, 28, 0, Blocks.WATER);
					a.fill(1, 23, 0, 1, 24, 0, Blocks.GRAVEL);
				}, true),

				// The sum of how fast it digs is written out in Digging (the game only does it for the tool in hand):
				// each tool, enchantment and effect here held against the game's own, so a version that digs otherwise shows.
				new Scenario("DG2", "对答案：几种工具、附魔、药水下，挖掘速度和游戏自己算的一样；放着没附魔的钻石镐和效率 V 的铁镐，挑铁镐（以前计划不算附魔和药水，挑工具也不看附魔）", 40 * 20, (a, bot, me) -> {
					DG2_SAID[0] = null;
					DG2_ASKED[0] = 0;
					bot.getInventory().setSelectedSlot(0);
					return null;
				}, c -> digsAsTheGame(c)),

				new Scenario("DG3", "一格深的水里有栅栏，机器人漂在栅栏旁边：落到底上站着挖铁矿，不浮着挖（浮着慢 5 倍）", 200, (a, bot, me) -> {
					a.set(-1, 20, 0, Blocks.WATER);
					a.fill(-1, 21, 0, 0, 22, 0, Blocks.AIR);
					a.set(0, 20, 0, Blocks.OAK_FENCE.defaultBlockState()
							.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true));
					a.set(0, 21, -1, Blocks.IRON_ORE);
					bot.teleportTo(a.level, a.origin.getX() + 0.05, 20.3, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.STONE_PICKAXE, 1);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, c -> c.ticks() > 10 && !c.bot().onGround() ? Scenario.Outcome.fail("浮着，没踩到底")
						: c.count(Items.RAW_IRON) < 1 ? null : Scenario.Outcome.pass("站着挖的，" + c.ticks() + " 刻")),

				new Scenario("MT1", "对时间：基岩里一条只能一种走法的路，跑、跳上、走下、搭桥、挖隧道、挖台阶上、垫高、往下挖都有：每一步实际用的刻数和计划差不到 1 刻（以前挖和搭只用计划的一半）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-3, 4, -3, 34, 40, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 3, 22, 0, Blocks.AIR); // along
					a.fill(4, 21, 0, 6, 23, 0, Blocks.AIR); // up a block
					a.fill(7, 20, 0, 9, 23, 0, Blocks.AIR); // and off it
					a.fill(10, 6, 0, 12, 22, 0, Blocks.AIR); // a gap to bridge, too deep to jump into
					a.fill(13, 20, 0, 14, 22, 0, Blocks.AIR);
					a.fill(15, 20, 0, 17, 21, 0, Blocks.STONE); // a tunnel to dig
					a.fill(18, 20, 0, 18, 21, 0, Blocks.AIR);
					a.set(18, 22, 0, Blocks.STONE);
					a.fill(19, 21, 0, 19, 22, 0, Blocks.STONE); // a step up to dig
					a.fill(20, 21, 0, 21, 22, 0, Blocks.AIR);
					a.fill(21, 21, 0, 21, 28, 0, Blocks.AIR); // a shaft to go up on blocks laid
					a.fill(22, 25, 0, 24, 27, 0, Blocks.AIR);
					a.fill(24, 21, 0, 24, 24, 0, Blocks.STONE); // a shaft to dig down
					a.fill(25, 21, 0, 29, 22, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 29.5, 21, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					timeSteps(a, st -> true);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					if (!c.ended()) {
						return null;
					}
					var kinds = new java.util.TreeSet<>(MT1_KINDS);
					String what = MT1_KINDS.size() + " 步，" + kinds.size() + " 种 " + kinds;
					return c.bot().position().distanceTo(c.arena().at(29, 21, 0).getBottomCenter()) > 3.5 ? Scenario.Outcome.fail("没走到：" + what)
							: !MT1_OFF.isEmpty() ? Scenario.Outcome.fail("和计划差 1 刻以上" + MT1_OFF)
							: kinds.size() < 8 ? Scenario.Outcome.fail("有的走法没走到：" + what) : Scenario.Outcome.pass(what);
				}),

				// It stopped in the middle of every block: the part of a tick a step ended short of was lost (REWORK 6C).
				new Scenario("MT2", "对时间：一格宽的路悬在 14 格深的坑上，直着跑、拐弯、斜着走，停在路的尽头：一路连着走，总共用的刻数和计划差不到 2 刻（以前每格停一下，多一成多），不冲出边、不掉下去，停在最后一格正中间", MINUTE, (a, bot, me) -> {
					a.fill(-3, 4, -3, 27, 40, 17, Blocks.BEDROCK);
					a.fill(-2, 5, -2, 26, 30, 16, Blocks.AIR);
					a.fill(0, 19, 0, 12, 19, 0, Blocks.BEDROCK); // along,
					a.fill(12, 19, 0, 12, 19, 8, Blocks.BEDROCK); // round a corner, and another
					a.fill(12, 19, 8, 20, 19, 8, Blocks.BEDROCK);
					for (int i = 1; i <= 5; i++) {
						a.set(20 + i, 19, 8 + i, Blocks.BEDROCK); // on the diagonal, to the end of it
					}
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.BREAD, 8);
					timeWay();
					return toCell(a.at(25, 20, 13), Mode.NORMAL);
				}, onTime(25, 20, 13, 2, true)),

				new Scenario("MT3", "对时间：水下隧道，冲刺游，拐弯，再往上：一路连着游，总共用的刻数和计划差不到 2 刻（以前每格停一下）", MINUTE, (a, bot, me) -> {
					a.fill(-3, 16, -3, 18, 40, 12, Blocks.BEDROCK);
					a.fill(0, 20, 0, 14, 21, 0, Blocks.WATER);
					a.fill(14, 20, 0, 14, 21, 7, Blocks.WATER);
					a.fill(14, 20, 7, 14, 27, 7, Blocks.WATER);
					a.fill(14, 28, 7, 14, 31, 7, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.BREAD, 8);
					timeWay();
					return toCell(a.at(14, 26, 7), Mode.NORMAL);
				}, onTime(14, 26, 7, 2, false)),

				// Walking on without a stop there's no moment between steps to start a meal in.
				new Scenario("MT4", "一路直着跑 60 格，跑到第 10 格饿了：边走边吃，不等走到头才吃", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					POKED[0] = 0;
					return toCell(a.at(60, Arena.SURFACE, 0), Mode.NORMAL);
				}, c -> {
					double x = c.bot().getX() - c.arena().origin.getX();
					if (POKED[0] == 0 && x > 10) {
						POKED[0] = 1;
						c.bot().getFoodData().setFoodLevel(9);
					}
					if (POKED[0] == 1 && c.bot().getFoodData().getFoodLevel() > 9) {
						return x < 50 ? Scenario.Outcome.pass(String.format(java.util.Locale.ROOT, "在第 %.0f 格吃完一个", x)) : Scenario.Outcome.fail("走到第 " + Math.round(x) + " 格才吃完");
					}
					return c.ended() ? Scenario.Outcome.fail("走到头了还没吃") : null;
				})
		);
	}

	/** Each way a block can be refused, and that a free spot isn't. */
	private static Scenario.Outcome placementReasons(Scenario.Context c) {
		Arena a = c.arena();
		var m = c.bot().movement();
		int slot = com.vale.helperbot.path.BuildingBlocks.bestSlot(c.bot().getInventory());
		var kind = com.vale.helperbot.guard.Placement.Kind.BUILD;
		Object[][] cases = {
				{m.hands().place(c.bot().blockPosition(), slot), com.vale.helperbot.guard.Placement.Refusal.IN_THE_WAY},
				{m.hands().place(a.at(5, 70, 0), slot), com.vale.helperbot.guard.Placement.Refusal.NOTHING_BESIDE},
				{m.hands().place(a.at(2, 41, 0), -1), com.vale.helperbot.guard.Placement.Refusal.NO_BLOCKS},
				{com.vale.helperbot.guard.Placement.check(a.level, a.at(2, 40, 0), kind), com.vale.helperbot.guard.Placement.Refusal.TAKEN},
				{com.vale.helperbot.guard.Placement.check(a.level, a.at(32, 41, 0), kind), com.vale.helperbot.guard.Placement.Refusal.PROTECTED},
				{m.hands().place(a.at(2, 41, 0), slot), null},
		};
		for (Object[] e : cases) {
			if (e[0] != e[1]) {
				return Scenario.Outcome.fail("应该是 " + e[1] + "，实际是 " + e[0]);
			}
		}
		return Scenario.Outcome.pass("原因都对");
	}

	/** LV9: each a block of stone at y=22, five apart, and what's over or beside it. */
	private static Scenario.Outcome lavaHeldBack(Scenario.Context c) {
		Arena a = c.arena();
		String[] what = {"周围全是石头", "旁边是岩浆", "下面是岩浆", "上面空两格，再上面是岩浆", "压着两块沙砾，上面那块旁边是岩浆", "压着两块沙砾，周围没有岩浆", "压着石头，石头上面的沙砾旁边是岩浆"};
		boolean[] may = {true, false, false, false, false, true, true};
		a.set(5, 22, 1, Blocks.LAVA);
		a.set(10, 21, 0, Blocks.LAVA);
		a.fill(15, 23, 0, 15, 24, 0, Blocks.AIR);
		a.set(20, 24, 1, Blocks.LAVA);
		a.fill(20, 23, 0, 20, 24, 0, Blocks.GRAVEL);
		a.fill(25, 23, 0, 25, 24, 0, Blocks.GRAVEL);
		a.set(30, 24, 1, Blocks.LAVA);
		a.set(30, 24, 0, Blocks.GRAVEL);
		a.set(15, 25, 0, Blocks.LAVA); // (last: it starts to run down)
		for (int i = 0; i < what.length; i++) {
			BlockPos p = a.at(5 * i, 22, 0);
			if (com.vale.helperbot.guard.Guard.canBreak(a.level, p, a.level.getBlockState(p)) != may[i]) {
				return Scenario.Outcome.fail(what[i] + "：应该" + (may[i] ? "可以挖" : "不许挖"));
			}
		}
		return Scenario.Outcome.pass(what.length + " 种都对");
	}

	/**
	 * DW: a dry cell in bedrock, the player in a dry room a step up beside it. Up to the room by a stair dug
	 * through three blocks of stone ({@code over}: what's over or beside them), or 80 blocks round by a tunnel
	 * that's open all the way. Passes when it got there and nothing came out other than planned: no dig refused
	 * half way through a step, no step ending in another world than the plan's (see MovementController#checkStep),
	 * never with the head in what came down.
	 *
	 * @param dug it must have gone by the stair (else either way will do)
	 */
	private static Scenario digUp(String id, String title, Item pickaxe, java.util.function.Consumer<Arena> over, boolean dug) {
		return new Scenario(id, title, MINUTE, (a, bot, me) -> {
			a.fill(-6, 10, -18, 15, 32, 4, Blocks.BEDROCK);
			a.fill(0, 20, -15, 0, 21, 0, Blocks.AIR); // where it stands, and the way round: up and down six lanes
			for (int x = 2; x <= 10; x += 2) {
				a.fill(x, 20, -15, x, 21, x == 10 ? 0 : -5, Blocks.AIR);
				a.fill(x - 1, 20, x % 4 == 2 ? -15 : -5, x - 1, 21, x % 4 == 2 ? -15 : -5, Blocks.AIR);
			}
			a.fill(2, 20, 0, 10, 20, 0, Blocks.BEDROCK);
			a.fill(2, 21, 0, 10, 22, 0, Blocks.AIR); // the room
			a.fill(10, 22, -1, 10, 23, -1, Blocks.AIR); // (the head, jumping up into it: a third block over the floor, see Recipe#onFoot)
			a.fill(1, 21, 0, 1, 22, 0, Blocks.STONE);
			a.set(0, 22, 0, Blocks.STONE);
			over.accept(a);
			teleport(bot, a, 0, 20, 0);
			me.teleportTo(a.level, a.origin.getX() + 5.5, 21, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
			give(bot, pickaxe, 1);
			give(bot, Items.BREAD, 16);
			DW_PLAN[0] = null;
			DW_BURIED[0] = 0;
			return new ComeTask(me, Mode.NORMAL);
		}, c -> {
			if (DW_PLAN[0] == null) {
				DW_PLAN[0] = digsPlanned(c, c.arena().at(5, 21, 0));
			}
			DW_BURIED[0] += c.bot().isInWall() ? 1 : 0;
			if (!c.ended()) {
				return null;
			}
			boolean there = c.bot().position().distanceTo(c.arena().at(5, 21, 0).getBottomCenter()) <= 3.5;
			boolean stair = !c.arena().level.getBlockState(c.arena().at(0, 22, 0)).is(Blocks.STONE);
			int refused = c.logCount("挖不动"), off = c.logCount("和计划不一样");
			String what = (there ? "到了" : "没到") + (stair ? "，挖了台阶" : "，绕过去的") + "，" + c.ticks() + " 刻，挖到一半不许挖 " + refused + " 次，和计划对不上 "
					+ off + " 次，头埋住 " + DW_BURIED[0] + " 刻；开头的规划：" + DW_PLAN[0];
			return there && refused == 0 && off == 0 && DW_BURIED[0] == 0 && (stair || !dug) ? Scenario.Outcome.pass(what) : Scenario.Outcome.fail(what);
		});
	}

	/** MT2, MT3: from now on adds up what the steps took and were planned to. */
	private static void timeWay() {
		WAY[0] = WAY[1] = WAY[2] = 0;
		WAY_OFF[0] = 0;
		com.vale.helperbot.bot.MovementController.stepTap = (step, planned, took, parts) -> {
			WAY[0] += planned;
			WAY[1] += took;
			WAY[2]++;
		};
	}

	/** Stands in the middle of that cell half a second after it got there, the whole way within {@code ticks} of its plan ({@link #timeWay}); {@code level}: never off its height on the way. */
	private static Scenario.Check onTime(int x, int y, int z, double ticks, boolean level) {
		return c -> {
			var at = c.bot().position().subtract(c.arena().at(x, y, z).getBottomCenter());
			if (level && Math.abs(at.y) > 0.01) {
				return Scenario.Outcome.fail(String.format(java.util.Locale.ROOT, "离开了路面，高了 %.2f", at.y));
			}
			if (!c.ended() || ++WAY_OFF[0] < 10) {
				return null;
			}
			String what = String.format(java.util.Locale.ROOT, "%.0f 步，计划 %.1f 刻，实际 %.0f 刻，停在离正中间 %.3f 格", WAY[2], WAY[0], WAY[1], at.horizontalDistance());
			return at.horizontalDistance() > 0.01 || Math.abs(at.y) > 1 ? Scenario.Outcome.fail("没停在那格中间：" + what)
					: Math.abs(WAY[1] - WAY[0]) >= ticks ? Scenario.Outcome.fail("和计划差得多：" + what) : Scenario.Outcome.pass(what);
		};
	}

	/** DG2: a tool and effects at a time in hand, a few ticks for the game to take note of them, then ours against the game's. */
	private static Scenario.Outcome digsAsTheGame(Scenario.Context c) {
		BotPlayer bot = c.bot();
		var level = c.arena().level;
		ItemStack[] tools = {ItemStack.EMPTY, efficient(c.arena(), Items.WOODEN_PICKAXE, 0), efficient(c.arena(), Items.IRON_PICKAXE, 5), efficient(c.arena(), Items.DIAMOND_PICKAXE, 0),
				efficient(c.arena(), Items.DIAMOND_PICKAXE, 3), efficient(c.arena(), Items.IRON_SHOVEL, 4), efficient(c.arena(), Items.SHEARS, 2)};
		int each = 4, effects = 5, at = c.ticks() / each;
		if (at >= tools.length * effects) {
			bot.removeAllEffects();
			bot.getInventory().clearContent();
			bot.getInventory().setItem(3, new ItemStack(Items.DIAMOND_PICKAXE));
			bot.getInventory().setItem(5, efficient(c.arena(), Items.IRON_PICKAXE, 5));
			var stone = Blocks.STONE.defaultBlockState();
			int slot = com.vale.helperbot.path.BreakTimes.bestToolSlot(bot.getInventory(), stone);
			int forDrop = com.vale.helperbot.game.DropAnalysis.toolSlotFor(level, bot, bot.getInventory(), Blocks.STONE, Items.COBBLESTONE);
			return DG2_SAID[0] != null ? Scenario.Outcome.fail(DG2_SAID[0])
					: slot != 5 || forDrop != 5 ? Scenario.Outcome.fail("挑了格子 " + slot + "、" + forDrop + "，该是 5（效率 V 的铁镐）")
					: DG2_ASKED[0] != tools.length * effects * 6 ? Scenario.Outcome.fail("只比了 " + DG2_ASKED[0] + " 次")
					: Scenario.Outcome.pass(tools.length * effects + " 种情况、" + DG2_ASKED[0] + " 次都一样，挑了效率 V 的铁镐");
		}
		ItemStack tool = tools[at / effects];
		if (c.ticks() % each == 0) {
			bot.removeAllEffects();
			var haste = net.minecraft.world.effect.MobEffects.HASTE;
			var tired = net.minecraft.world.effect.MobEffects.MINING_FATIGUE;
			switch (at % effects) {
				case 1 -> bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(haste, 200, 0));
				case 2 -> bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(haste, 200, 1));
				case 3 -> bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(tired, 200, 0));
				case 4 -> {
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(haste, 200, 1));
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(tired, 200, 1));
				}
				default -> { }
			}
			bot.getInventory().setItem(0, tool.copy());
		} else if (c.ticks() % each == each - 1) {
			var digging = com.vale.helperbot.game.Digging.of(com.vale.helperbot.game.Digging.copyBag(bot));
			for (var block : List.of(Blocks.STONE, Blocks.DIRT, Blocks.OBSIDIAN, Blocks.OAK_PLANKS, Blocks.WHITE_WOOL, Blocks.GRAVEL)) {
				var state = block.defaultBlockState();
				BlockPos pos = bot.blockPosition().below();
				float ours = digging.progress(tool, state, state.getDestroySpeed(level, pos)), game = state.getDestroyProgress(bot, level, pos);
				DG2_ASKED[0]++;
				if (Math.abs(ours - game) > 1e-5 * game && DG2_SAID[0] == null) {
					DG2_SAID[0] = "和游戏算的不一样：" + tool + " 挖 " + block + "，第 " + at % effects + " 种药水，我们 " + ours + "，游戏 " + game + (bot.onGround() ? "" : "（没站在地上）");
				}
			}
		}
		return null;
	}

	/** What the first plan digs to get to {@code target}, and what it takes the world to be after each such step (see LocalPathfinder.Expect). */
	private static String digsPlanned(Scenario.Context c, BlockPos target) {
		var r = searchFor(c, target, LocalPathfinder.LEVELS[0]);
		StringBuilder s = new StringBuilder(r.reachesGoal() ? r.steps().size() + " 步" : "到不了");
		for (int i = 0; i < r.steps().size(); i++) {
			var st = r.steps().get(i);
			if (!st.toBreak().isEmpty()) {
				var expect = r.expect().get(i);
				s.append("，第 ").append(i + 1).append(" 步挖 ").append(st.toBreak().size()).append(" 块，说 ").append(expect.dry().size())
						.append(" 块挖开是干的、头在水").append(expect.headOut() ? "外" : "里");
			}
		}
		return s.toString();
	}

	/** MT2, MT3: ticks planned, taken, steps; ticks since it got there. */
	private static final double[] WAY = new double[3];
	private static final int[] WAY_OFF = new int[1];
	/** DG2: the first that wasn't as the game has it. */
	private static final String[] DG2_SAID = {null};
	private static final int[] DG2_ASKED = {0};
	/** DW: what the first plan said. */
	private static final String[] DW_PLAN = {null};
	/** DW: ticks with the head in a block. */
	private static final int[] DW_BURIED = {0};

	/** A square pool of lava level with the ground, that far each way from the middle, that deep, in bedrock. */
	private static void lavaPool(Arena a, int half, int deep) {
		a.fill(-half - 1, Arena.SURFACE - deep - 1, -half - 1, half + 1, Arena.SURFACE - 1, half + 1, Blocks.BEDROCK);
		a.fill(-half, Arena.SURFACE - deep, -half, half, Arena.SURFACE - 1, half, Blocks.LAVA);
	}

	private static void fireproof(BotPlayer bot) {
		bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
	}

	private static final BodyExam.Marks[] BODY_MARKS = new BodyExam.Marks[1];

	/** What BB3's lane is paved with (leaves that don't wither). */
	private static final List<net.minecraft.world.level.block.state.BlockState> LANE = java.util.stream.Stream.concat(
			java.util.stream.Stream.of(Blocks.OAK_STAIRS.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true),
					Blocks.MANGROVE_ROOTS.defaultBlockState(), Blocks.GLASS_PANE.defaultBlockState()).map(s -> s
					.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true)),
			java.util.stream.Stream.of(Blocks.OAK_SLAB.defaultBlockState().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP)
							.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true),
					Blocks.HOPPER.defaultBlockState(), Blocks.CAULDRON.defaultBlockState(), Blocks.COMPOSTER.defaultBlockState())).toList();

	private static net.minecraft.world.level.block.state.BlockState stairs(net.minecraft.core.Direction up) {
		return Blocks.OAK_STAIRS.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, up);
	}

	/** A platform high up, its edge at 4, the bot there with what a wooden pickaxe takes and a crafting table to put down. */
	private static com.vale.helperbot.bot.BotTask onLedge(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, double x, double y) {
		a.fill(0, 90, -1, 3, 90, 1, Blocks.STONE);
		bot.teleportTo(a.level, a.origin.getX() + x, y, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
		give(bot, Items.OAK_PLANKS, 5);
		give(bot, Items.STICK, 2);
		give(bot, Items.CRAFTING_TABLE, 1);
		return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
	}

	private static Scenario.Outcome stayedUp(Scenario.Context c) {
		return c.bot().getY() < 90.9 ? Scenario.Outcome.fail("往外走了，第 " + c.ticks() + " 刻")
				: c.count(Items.WOODEN_PICKAXE) > 0 ? Scenario.Outcome.pass("做出来了，" + c.ticks() + " 刻") : null;
	}
}
