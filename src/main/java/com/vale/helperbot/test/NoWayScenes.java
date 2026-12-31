package com.vale.helperbot.test;

import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import com.vale.helperbot.task.ComeTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/**
 * The way there comes to a dead end, takes more blocks than it has, or isn't there at all: it goes round, fetches more, or says so,
 * and doesn't go back and forth.
 */
final class NoWayScenes {
	private NoWayScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				// "Surely no way there" only where nothing it hasn't seen may lead round (2026-12-27).
				new Scenario("LP16", "20 格外的你，中间一堵基岩墙，左右各 60 格：绕得过去，不能只看框外 32 格就说到不了", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 0, -60, 10, 80, 60, Blocks.BEDROCK);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 20.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.logHas("我过不去") || c.ended() && c.bot().getX() < c.arena().at(12, 41, 0).getX() ? Scenario.Outcome.fail("说到不了")
						: c.ended() ? Scenario.Outcome.pass("绕过去了") : null),

				// Many targets at once (see PathGoal#anyOf): the box holds them all (see RouteSearch#box), 2026-12-31.
				new Scenario("LP17", "三块煤一起问：近的两块封在基岩里，100 格外的一块露天：框要围住远的那块，去得了，不能说到不了", 2 * MINUTE, (a, bot, me) -> {
					a.fill(3, 38, -5, 9, 46, 5, Blocks.BEDROCK);
					a.set(6, 42, -2, Blocks.COAL_ORE);
					a.set(6, 42, 2, Blocks.COAL_ORE);
					a.set(0, Arena.SURFACE, 100, Blocks.COAL_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return tripToMine(a.at(6, 42, -2), a.at(6, 42, 2), a.at(0, Arena.SURFACE, 100));
				}, c -> !c.ended() ? null : c.bot().getBlockZ() - c.arena().origin.getZ() > 90 ? Scenario.Outcome.pass("去了远的那块")
						: Scenario.Outcome.fail("没去成：" + c.bot().movement().failReason())),

				new Scenario("LP18", "四块煤一起问，都在 20 多格外，中间一堵基岩墙，左右各 60 格：第一次框外 32 格看不到墙头，放大了再看，绕过去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 0, -60, 10, 80, 60, Blocks.BEDROCK);
					a.set(20, Arena.SURFACE, -2, Blocks.COAL_ORE);
					a.set(20, Arena.SURFACE, 2, Blocks.COAL_ORE);
					a.set(22, Arena.SURFACE, 0, Blocks.COAL_ORE);
					a.set(24, Arena.SURFACE, 1, Blocks.COAL_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return tripToMine(a.at(20, Arena.SURFACE, -2), a.at(20, Arena.SURFACE, 2), a.at(22, Arena.SURFACE, 0), a.at(24, Arena.SURFACE, 1));
				}, c -> !c.ended() ? null : c.bot().getBlockX() - c.arena().origin.getX() > 12 ? Scenario.Outcome.pass("绕过去了")
						: Scenario.Outcome.fail("没绕过去：" + c.bot().movement().failReason())),

				new Scenario("LP19", "几处一起问，远的几处高低差了三百多格，全围住就超过代价图装得下的：最远的不看，近的那块煤照样去", MINUTE, (a, bot, me) -> {
					a.set(12, Arena.SURFACE, 0, Blocks.COAL_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return tripToMine(a.at(12, Arena.SURFACE, 0), a.at(110, 290, 0), a.at(-110, -50, 0), a.at(0, 290, 110));
				}, c -> !c.ended() ? null : c.bot().getBlockX() - c.arena().origin.getX() > 5 ? Scenario.Outcome.pass("去了近的那块")
						: Scenario.Outcome.fail("没去成：" + c.bot().movement().failReason())),

				// Trips that go part of the way at a time, and what they remember of it (see path/Seen; docs/data/back-and-forth-2026-12-23.txt).
				new Scenario("LP1", "基岩里的走廊：直着往目标去 44 格是死胡同，真正的路在第 8 格的岔口，绕 30 格过去，目标 110 格外：要走到", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-3, 38, -4, 116, 46, 36, Blocks.BEDROCK);
					a.fill(0, 41, 0, 44, 43, 1, Blocks.AIR);
					a.fill(8, 41, 0, 9, 43, 31, Blocks.AIR);
					a.fill(8, 41, 30, 112, 43, 31, Blocks.AIR);
					a.fill(110, 41, 0, 111, 43, 31, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(110, 41, 1), Mode.NORMAL);
				}, c -> Math.hypot(c.bot().getX() - c.arena().at(110, 41, 1).getX(), c.bot().getZ() - c.arena().at(110, 41, 1).getZ()) <= 18 ? Scenario.Outcome.pass("到了")
						: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus()) : null),

				new Scenario("LP2", "同上，两条死胡同：直着 44 格一条，第 26 格往北拐 20 格又一条，真正的路在第 8 格的岔口", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-3, 38, -34, 116, 46, 36, Blocks.BEDROCK);
					a.fill(0, 41, 0, 44, 43, 1, Blocks.AIR);
					a.fill(26, 41, -20, 27, 43, 1, Blocks.AIR);
					a.fill(26, 41, -21, 50, 43, -20, Blocks.AIR);
					a.fill(8, 41, 0, 9, 43, 31, Blocks.AIR);
					a.fill(8, 41, 30, 112, 43, 31, Blocks.AIR);
					a.fill(110, 41, 0, 111, 43, 31, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(110, 41, 1), Mode.NORMAL);
				}, c -> Math.hypot(c.bot().getX() - c.arena().at(110, 41, 1).getX(), c.bot().getZ() - c.arena().at(110, 41, 1).getZ()) <= 18 ? Scenario.Outcome.pass("到了")
						: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus()) : null),

				new Scenario("LP3", "封闭的水道往北 80 格走不通，第 8 格往东有条岔道，10 格外上来有空气，再走干的通道去 100 格外的目标：要走到", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-4, 18, -4, 20, 34, 116, Blocks.BEDROCK);
					a.fill(0, 23, 0, 2, 25, 80, Blocks.WATER);
					a.fill(1, 26, 0, 1, 28, 0, Blocks.AIR);
					a.fill(3, 23, 8, 14, 25, 9, Blocks.WATER);
					a.fill(13, 26, 8, 14, 28, 9, Blocks.AIR);
					a.fill(15, 26, 8, 16, 28, 112, Blocks.AIR);
					teleport(bot, a, 1, 23, 1);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(15, 26, 108), Mode.NORMAL);
				}, c -> Math.hypot(c.bot().getX() - c.arena().at(15, 26, 108).getX(), c.bot().getZ() - c.arena().at(15, 26, 108).getZ()) <= 18 ? Scenario.Outcome.pass("到了，换气 " + c.logCount("换好气了") + " 次")
						: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus() + "，换气 " + c.logCount("换好气了") + " 次") : null),

				new Scenario("LP4", "一个死胡同房间，三条路都通到它；真正的路在最南边，绕 60 格过去", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-3, 38, -4, 116, 46, 66, Blocks.BEDROCK);
					a.fill(0, 41, 0, 1, 43, 61, Blocks.AIR);
					for (int z : new int[]{0, 14, 28}) {
						a.fill(0, 41, z, 44, 43, z + 1, Blocks.AIR);
					}
					a.fill(40, 41, 0, 44, 43, 29, Blocks.AIR);
					a.fill(0, 41, 60, 112, 43, 61, Blocks.AIR);
					a.fill(110, 41, 0, 111, 43, 61, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(110, 41, 1), Mode.NORMAL);
				}, c -> c.bot().blockPosition().distManhattan(c.arena().at(110, 41, 1)) <= 20 ? Scenario.Outcome.pass("到了")
						: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus()) : null),

				new Scenario("LP5", "目标在远处来回走 6 次（同一趟里重新瞄准），机器人在同一段路上来回；最后停在东边：要走到", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-172, 38, -4, 172, 46, 5, Blocks.BEDROCK);
					a.fill(-168, 41, 0, 168, 43, 1, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					LP[0] = 0;
					return new com.vale.helperbot.bot.BotTask() {
						private boolean sent;

						@Override
						public Status tick(BotPlayer b) {
							BlockPos east = a.at(165, 41, 0), west = a.at(-165, 41, 0);
							var m = b.movement();
							if (!sent) {
								sent = true;
								m.goTo(com.vale.helperbot.knowledge.Habitat.arrived(east, com.vale.helperbot.knowledge.Habitat.Layer.ANY), east, Mode.NORMAL);
							}
							int x = b.getBlockX() - a.origin.getX();
							if (LP[0] < 12 && (LP[0] % 2 == 0 ? x >= 36 : x <= 1)) {
								BlockPos to = LP[0]++ % 2 == 0 ? west : east;
								b.log("（场景）目标走到另一头，第 " + LP[0] + " 次");
								m.redirect(com.vale.helperbot.knowledge.Habitat.arrived(to, com.vale.helperbot.knowledge.Habitat.Layer.ANY), to);
							}
							var status = m.status();
							if (status == com.vale.helperbot.bot.MovementController.Status.FAILED) {
								b.log("（场景）移动失败：" + m.failReason());
								return Status.FAILED;
							}
							return status == com.vale.helperbot.bot.MovementController.Status.ARRIVED ? Status.DONE : Status.RUNNING;
						}

						@Override
						public void onEnd(BotPlayer b, Status status) {
						}

						@Override
						public String describe() {
							return "LP5";
						}
					};
				}, c -> LP[0] >= 12 && c.bot().getBlockX() - c.arena().origin.getX() >= 145 ? Scenario.Outcome.pass("到了，目标换过 " + LP[0] + " 次")
						: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus() + "，目标换过 " + LP[0] + " 次") : null),

				new Scenario("LP6", "一条走廊，第 45 格有堵墙，两头封死：说去不了；这时墙被人挖开，再叫一次：走得到（看过什么只记一趟）", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-3, 38, -4, 116, 46, 5, Blocks.BEDROCK);
					a.fill(0, 41, 0, 112, 43, 1, Blocks.AIR);
					a.fill(45, 41, 0, 46, 43, 1, Blocks.BEDROCK);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					LP[0] = 0;
					return farTrip(a.at(110, 41, 1), Mode.NORMAL);
				}, c -> {
					int x = c.bot().getBlockX() - c.arena().origin.getX();
					if (LP[0] == 0) {
						if (c.ended()) {
							LP[0] = 1;
							c.arena().fill(45, 41, 0, 46, 43, 1, Blocks.AIR);
							c.bot().log("（场景）墙挖开了，再叫一次");
							c.bot().startTask(farTrip(c.arena().at(110, 41, 1), Mode.NORMAL));
						}
						return null;
					}
					return x >= 92 ? Scenario.Outcome.pass("第一趟说去不了，墙挖开后再叫一次走到了") : c.ended() && c.bot().getTask() == null ? Scenario.Outcome.fail("墙挖开了还是没走到，x=" + x) : null;
				}),

				bothEndsDead("LP7", "两头都是死路的长走廊（往东 44 格，往西 160 格），目标在东边 200 格外，去不了；每次走过中间就打一架：两头各看一遍就停下来，不再来一轮", true),

				bothEndsDead("LP8", "同上，不打架", false),

				new Scenario("LP9", "从上面挖穿洞顶掉进灌满水的山洞：水面贴着洞顶，只有自己挖的一格宽竖井能露头，井壁没有落脚处（困水洞那五处的样子），要去 200 格外：不能淹死，要停下来说去不了", 5 * MINUTE, (a, bot, me) -> {
					a.fill(-26, 16, -26, 26, 40, 26, Blocks.STONE);
					a.fill(-6, 24, -5, 6, 26, 5, Blocks.WATER);
					a.fill(-14, 24, -1, -6, 25, 1, Blocks.WATER);
					a.fill(0, 27, 0, 0, 34, 0, Blocks.AIR); // the shaft it came down by, capped above
					teleport(bot, a, 0, 26, 0);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return farTrip(a.at(200, 41, 0), Mode.NORMAL);
				}, c -> !c.bot().isAlive() ? Scenario.Outcome.fail("死了")
						: c.ended() ? Scenario.Outcome.pass("停下来了（" + c.bot().lastTaskStatus() + "），换气 " + c.logCount("换好气了") + " 次，现在 y=" + (c.bot().getBlockY()))
						: c.bot().getBlockY() >= 36 ? Scenario.Outcome.pass("出来了") : null),

				new Scenario("LP10", "直着去 44 格是死胡同，唯一的路要先往反方向绕很远（往西 150 格、往南 60 格再往东），目标在东边 200 格外：要走到", 8 * MINUTE, (a, bot, me) -> {
					a.fill(-156, 38, -4, 206, 46, 66, Blocks.BEDROCK);
					a.fill(-150, 41, 0, 44, 43, 1, Blocks.AIR);
					a.fill(-150, 41, 0, -149, 43, 61, Blocks.AIR);
					a.fill(-150, 41, 60, 202, 43, 61, Blocks.AIR);
					a.fill(200, 41, 0, 201, 43, 61, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 32);
					return farTrip(a.at(200, 41, 1), Mode.NORMAL);
				}, c -> {
					BlockPos p = c.bot().blockPosition();
					return p.distManhattan(c.arena().at(200, 41, 1)) <= 20 ? Scenario.Outcome.pass("到了")
							: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus() + "，在 x=" + (p.getX() - c.arena().origin.getX()) + " z=" + (p.getZ() - c.arena().origin.getZ())) : null;
				}),

				new Scenario("LP11", "直着去 150 格是死胡同，真正的路在第 8 格的岔口（身后一百多格），往南 60 格再往东，目标在 250 格外：要走到", 8 * MINUTE, (a, bot, me) -> {
					a.fill(-3, 38, -4, 256, 46, 66, Blocks.BEDROCK);
					a.fill(0, 41, 0, 150, 43, 1, Blocks.AIR);
					a.fill(8, 41, 0, 9, 43, 61, Blocks.AIR);
					a.fill(8, 41, 60, 252, 43, 61, Blocks.AIR);
					a.fill(250, 41, 0, 251, 43, 61, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 32);
					return farTrip(a.at(250, 41, 1), Mode.NORMAL);
				}, c -> {
					BlockPos p = c.bot().blockPosition();
					return p.distManhattan(c.arena().at(250, 41, 1)) <= 20 ? Scenario.Outcome.pass("到了")
							: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus() + "，在 x=" + (p.getX() - c.arena().origin.getX()) + " z=" + (p.getZ() - c.arena().origin.getZ())) : null;
				}),

				new Scenario("LP12", "往东 150 格死胡同，第 60 格往北 100 格又一条死胡同，往西 150 格也是死的；真正的路在西边第 100 格往南，再往东绕到 250 格外：要走到", 10 * MINUTE, (a, bot, me) -> {
					a.fill(-154, 38, -104, 256, 46, 66, Blocks.BEDROCK);
					a.fill(-150, 41, 0, 150, 43, 1, Blocks.AIR);
					a.fill(60, 41, -100, 61, 43, 1, Blocks.AIR);
					a.fill(-101, 41, 0, -100, 43, 61, Blocks.AIR);
					a.fill(-101, 41, 60, 252, 43, 61, Blocks.AIR);
					a.fill(250, 41, 0, 251, 43, 61, Blocks.AIR);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 32);
					return farTrip(a.at(250, 41, 1), Mode.NORMAL);
				}, c -> {
					BlockPos p = c.bot().blockPosition();
					return p.distManhattan(c.arena().at(250, 41, 1)) <= 20 ? Scenario.Outcome.pass("到了")
							: c.ended() ? Scenario.Outcome.fail("放弃了：" + c.bot().lastTaskStatus() + "，在 x=" + (p.getX() - c.arena().origin.getX()) + " z=" + (p.getZ() - c.arena().origin.getZ())) : null;
				}),

				new Scenario("LP13", "往东 44 格是死路，往西是走不完的走廊（1600 格），目标在东边 200 格外，去不了：不能一直往西走下去", 8 * MINUTE, (a, bot, me) -> {
					for (int x = -1600; x < 48; x += 48) {
						a.fill(x, 38, -3, Math.min(x + 47, 48), 46, 4, Blocks.BEDROCK);
						a.fill(x, 41, 0, Math.min(x + 47, 44), 43, 1, Blocks.AIR);
					}
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 32);
					return farTrip(a.at(200, 41, 1), Mode.NORMAL);
				}, c -> {
					int x = c.bot().getBlockX() - c.arena().origin.getX();
					return c.ended() ? Scenario.Outcome.pass("停下来了（" + c.bot().lastTaskStatus() + "），在 x=" + x)
							: x < -1500 || c.ticks() > 20 * 460 ? Scenario.Outcome.fail("还在往西走，x=" + x) : null;
				}),

				new Scenario("LP14", "关在 80x80x12 的石头里，外面一圈基岩，手里有镐，目标在 300 格外：到处能挖，就是出不去，要停下来", 8 * MINUTE, (a, bot, me) -> {
					a.fill(-42, 20, -42, 42, 35, 42, Blocks.BEDROCK);
					a.fill(-40, 22, -40, 40, 33, 40, Blocks.STONE);
					a.fill(-1, 27, -1, 1, 29, 1, Blocks.AIR);
					teleport(bot, a, 0, 27, 0);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.BREAD, 32);
					return farTrip(a.at(300, 41, 0), Mode.NORMAL);
				}, c -> {
					BlockPos p = c.bot().blockPosition();
					String at = "，在 x=" + (p.getX() - c.arena().origin.getX()) + " y=" + p.getY() + " z=" + (p.getZ() - c.arena().origin.getZ());
					return c.ended() ? Scenario.Outcome.pass("停下来了（" + c.bot().lastTaskStatus() + "）" + at)
							: c.ticks() > 20 * 460 ? Scenario.Outcome.fail("七分多钟了还没停" + at) : null;
				}),

				new Scenario("LP15", "说“真没路”要有把握：一条两头封死的走廊，全看过了是真没路；一样的走廊，前面一截没加载、有一格临时绕开、或者血少不敢跳，都不能说没路", MINUTE, (a, bot, me) -> {
					a.fill(-3, 33, -4, 60, 46, 5, Blocks.BEDROCK);
					a.fill(0, 41, 0, 55, 43, 1, Blocks.AIR);
					a.fill(54, 36, 0, 55, 40, 1, Blocks.AIR); // at the far end, five down
					return null;
				}, c -> {
					BotPlayer b = c.bot();
					BlockPos from = c.arena().at(2, 41, 0), to = c.arena().at(300, 41, 0), shut = c.arena().at(30, 41, 0);
					LocalPathfinder.Limits limits = new LocalPathfinder.Limits(64, 8, 8, 40_000);
					var world = com.vale.helperbot.path.Snapshot.around(b.level(), from, limits, false);
					// (Copied only as far as some way along it: past that it's as if it weren't loaded.)
					var half = com.vale.helperbot.path.Snapshot.box(b.level(), from.getX() - 64, 33, from.getZ() - 64, shut.getX(), 49, from.getZ() + 64);
					it.unimi.dsi.fastutil.longs.LongOpenHashSet cells = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
					for (int z = 0; z <= 1; z++) {
						for (int y = 0; y <= 2; y++) {
							cells.add(shut.offset(0, y, z).asLong());
						}
					}
					var avoid = new com.vale.helperbot.path.Avoided(cells, it.unimi.dsi.fastutil.longs.LongSet.of());
					var none = com.vale.helperbot.path.Avoided.NONE;
					int fit = Mode.spareHealth(20), hurt = 0;
					String said = "全看过 " + noWay(b, world, from, to, limits, none, fit) + "，一截没加载 " + noWay(b, half, from, to, limits, none, fit)
							+ "，绕开一格 " + noWay(b, world, from, to, limits, avoid, fit) + "，不敢跳 " + noWay(b, world, from, to, limits, none, hurt);
					return said.equals("全看过 true，一截没加载 false，绕开一格 false，不敢跳 false") ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail("说没路：" + said);
				}),

				new Scenario("WB6", "封死的水下隧道（两格高，30 格长，四面基岩），第 18 格头顶有个空气小格；机器人在一头（头在外面），饿得不能冲刺，一口气游不到 26 格外的另一头：在小格里停下等气满（要两三秒），看门狗不把这当成卡住（实测发现：“原地 2 秒没动……第 9/33 步 WAIT”）", MINUTE, (a, bot, me) -> {
					// Bedrock: no digging up and walking over the top (with stone it set about the roof
					// with its bare hands, floating, for the whole minute).
					a.fill(-2, 32, -2, 32, 38, 2, Blocks.BEDROCK);
					a.fill(0, 34, 0, 30, 35, 0, Blocks.WATER);
					a.set(0, 36, 0, Blocks.AIR); // where it starts, head out
					a.set(18, 36, 0, Blocks.AIR); // the one place to breathe on the way
					teleport(bot, a, 0, 35, 0);
					// Too hungry to sprint: swimming plain, one breath won't do the 26 blocks and keep enough to
					// get back to air; the plan itself stops at the pocket, getting there with some 120 ticks
					// of it, and a full breath takes it some 45 ticks there (more than the watchdog's 40). Health at 12, so the breath is the air
					// alone (see Air#budget).
					hungry(bot, 12, 6); // (and nothing to eat: with bread it ate, sprinted, and went straight through)
					return toCell(a.at(26, 34, 0), Mode.NORMAL);
				}, c -> {
										if (c.logHas("原地 2 秒没动")) {
						return Scenario.Outcome.fail("等气的时候看门狗当成卡住：" + c.log().lines().filter(l -> l.contains("原地 2 秒没动")).findFirst().orElse(""));
					}
					if (!c.ended()) {
						return null;
					}
					return c.bot().getBlockX() >= c.arena().origin.getX() + 25 ? Scenario.Outcome.pass("到了，路上没被当成卡住")
							: Scenario.Outcome.fail("没到（" + c.bot().lastTaskStatus() + "）");
				}),

				new Scenario("NE4", "在地狱一个基岩封死的空腔里，站在中间一格基岩上，底下是岩浆，身上没方块，要烈焰棒：从同一个地方连着 3 次都没走出去就说被困住了，不试完所有要塞、打猎重来再从头试（玩家报告）", 3 * MINUTE, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					BlockPos c0 = new BlockPos(0, 90, 2000);
					nether.getChunk(c0.getX() >> 4, c0.getZ() >> 4);
					for (BlockPos p : BlockPos.betweenClosed(c0.offset(-5, -5, -5), c0.offset(5, 5, 5))) {
						boolean shell = Math.abs(p.getX() - c0.getX()) == 5 || Math.abs(p.getY() - c0.getY()) == 5 || Math.abs(p.getZ() - c0.getZ()) == 5;
						nether.setBlock(p, (shell ? Blocks.BEDROCK : p.getY() <= c0.getY() - 3 ? Blocks.LAVA : Blocks.AIR).defaultBlockState(), 3);
					}
					for (int y = -4; y <= -1; y++) {
						nether.setBlock(c0.offset(0, y, 0), Blocks.BEDROCK.defaultBlockState(), 3);
					}
					bot.teleportTo(nether, c0.getX() + 0.5, c0.getY(), c0.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BLAZE_ROD, 1, Mode.NORMAL);
				}, c -> {
					if (c.log().contains("这次不去找了")) {
						return Scenario.Outcome.fail("在几个要塞之间来回试完才放弃");
					}
					return c.log().contains("被困在这里了") ? Scenario.Outcome.pass("说了被困住了") : null;
				}),

				new Scenario("E6", "关在石头里一个基岩小盒子里（3×3×3，没有镐也没有方块），有个空桶，要岩浆桶，附近没有岩浆：去找的路每趟都在原地失败，第 3 次说被困住了，不一直换地方", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-2, 18, -2, 2, 22, 2, Blocks.BEDROCK);
					a.fill(-1, 19, -1, 1, 21, 1, Blocks.AIR);
					teleport(bot, a, 0, 19, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					long tries = GOES_TO_LOOK.matcher(c.log()).results().count();
					return tries > 3 ? Scenario.Outcome.fail("一直换地方（第 " + tries + " 处了）")
							: c.log().contains("被困在这里了") ? Scenario.Outcome.pass("说了被困住了（去了 " + tries + " 处）")
							: c.ended() ? Scenario.Outcome.fail("任务结束了，没说被困") : null;
				}),

				// 2026-11-10 player's log (the Nether, a lava lake by a cliff, a few blocks in the bag):
				// "规划出 5 步（先走一段，方块不够）" over and over for two minutes, getting nowhere.
				new Scenario("PP1", "沟太宽、身上方块不够搭过去，远处的目标：寻路说的“近了多少”要按真正返回的那段路算（只寻路）", MINUTE, (a, bot, me) -> {
					a.fill(7, 19, -70, 14, 40, 70, Blocks.BEDROCK); // walls and floor it can't dig through
					a.fill(8, 20, -70, 13, 40, 70, Blocks.AIR); // a ravine 6 wide, 21 deep, past any window's sides
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					return null;
				}, NoWayScenes::partialProgress),

				// The Nether, at the end of a bridge with a few blocks left (2026-12-24): laying those further out came first,
				// was cut to nothing for ending out there, and the way round it had found was never looked at.
				new Scenario("PP4", "深沟里一条石梁的尽头，身上 5 块圆石，对岸还有 40 格：±64 的寻路要给出退回岸上的路，不是 0 步（只寻路）", MINUTE, (a, bot, me) -> {
					a.fill(7, 19, -60, 61, 40, 121, Blocks.BEDROCK); // walls and floor it can't dig through
					a.fill(8, 20, -59, 60, 40, 120, Blocks.AIR); // a ravine 53 wide, 21 deep, its north end 60 off, its south end past the window
					a.fill(20, 40, 0, 20, 40, 40, Blocks.BEDROCK); // the way back: 40 south, then 12 west to the edge
					a.fill(8, 40, 40, 20, 40, 40, Blocks.BEDROCK);
					teleport(bot, a, 20, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 5);
					return null;
				}, NoWayScenes::wayRound),

				// The same bridge ends (2026-12-24): half a minute through the widest window, nothing, and then the same all over again.
				new Scenario("PP5", "沟里自己搭的桥头，剩 3 块圆石，对岸还有 13 格，要去 400 格外，50 格外一直有方块在变（地狱里的岩浆就是这样）：想完一遍就说过不去，不从头再想一遍", MINUTE, (a, bot, me) -> {
					a.fill(-20, 19, -20, 21, Arena.SURFACE - 1, 20, Blocks.BEDROCK);
					a.fill(-19, 20, -19, 20, Arena.SURFACE - 1, 19, Blocks.AIR);
					a.fill(-6, 20, -3, 6, Arena.SURFACE - 1, 3, Blocks.BEDROCK);
					teleport(bot, a, 5, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 4);
					give(bot, Items.BREAD, 16);
					bot.movement().hands().place(a.at(7, Arena.SURFACE - 1, 0), com.vale.helperbot.path.BuildingBlocks.bestSlot(bot.getInventory()));
					teleport(bot, a, 7, Arena.SURFACE, 0);
					return farTrip(new BlockPos(a.origin.getX() + 400, Arena.SURFACE, a.origin.getZ()), Mode.NORMAL);
				}, c -> {
					if (!c.ended()) {
						c.arena().set(-50, Arena.SURFACE, 0, c.ticks() % 2 == 0 ? Blocks.STONE : Blocks.AIR);
						return null;
					}
					if (!c.log().contains("附近也挖不到")) {
						return Scenario.Outcome.fail("场景没搭对：不是因为方块不够放弃的");
					}
					int looks = c.logCount("扩大到 ±64 格");
					return looks == 1 ? Scenario.Outcome.pass("±64 想了一遍") : Scenario.Outcome.fail("±64 想了 " + looks + " 遍");
				}),

				new Scenario("PP6", "搜不到路时要不要再搜一遍：什么都没变才不搜；远处换了一块方块、多了一块圆石、掉了血、挪了一格、有临时绕开的格子，都算变了；走得到的地方就那么一圈，圈外变了不算", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					return null;
				}, NoWayScenes::askedAgain),

				// Building blocks (2026-11-10 redesign): topped up by the restock reflex from what's
				// around, through the gathering task, not by digging the cells next to its feet.
				new Scenario("RB1", "站在基岩台子上、没方块，前面 3 格宽的沟（只能搭桥），能挖的泥土在身后几格外：先去补方块，再搭过去", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-4, 36, -4, 7, Arena.SURFACE - 1, 4, Blocks.BEDROCK); // nothing to dig under or beside it
					a.fill(7, 1, -100, 11, Arena.SURFACE - 1, 100, Blocks.BEDROCK); // down to the bottom: no tunnel under
					a.fill(8, 20, -100, 10, Arena.SURFACE - 1, 100, Blocks.AIR); // the chasm, 3 wide, too long to go round
					teleport(bot, a, 6, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 20.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(20, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("补了方块搭过去了（现有 " + com.vale.helperbot.path.BuildingBlocks.count(c.bot().getInventory()) + "）")
						: c.ended() ? Scenario.Outcome.fail("任务结束了但没过去") : null),

				new Scenario("RB3", "站在一层薄土上，底下空的，再往下是岩浆，没方块，前面 3 格宽的沟只能搭桥：补方块不挖掉自己脚下那块掉下去", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-5, 1, -100, 11, Arena.SURFACE - 2, 100, Blocks.BEDROCK); // no tunnel under
					a.fill(8, 20, -100, 10, Arena.SURFACE - 1, 100, Blocks.AIR); // the chasm, 3 wide, too long to go round
					a.fill(7, Arena.SURFACE - 1, -100, 7, Arena.SURFACE - 1, 100, Blocks.BEDROCK);
					a.fill(11, Arena.SURFACE - 1, -100, 11, Arena.SURFACE - 1, 100, Blocks.BEDROCK);
					a.fill(0, 20, -3, 6, Arena.SURFACE - 2, 3, Blocks.AIR); // hollow under the ground it's on, lava at the bottom
					a.fill(0, 20, -3, 6, 21, 3, Blocks.LAVA);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 20.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.BREAD, 16);
					MAX_Y[0] = Integer.MAX_VALUE; // here: the lowest it got
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					MAX_Y[0] = Math.min(MAX_Y[0], c.bot().getBlockY());
					if (MAX_Y[0] < Arena.SURFACE - 4) {
						return Scenario.Outcome.fail("掉下去了（最低到 y=" + MAX_Y[0] + "）");
					}
					if (c.bot().position().distanceTo(c.arena().at(20, Arena.SURFACE, 0).getBottomCenter()) <= 3) {
						return Scenario.Outcome.pass("没掉下去，补了方块搭过去了（现有 " + com.vale.helperbot.path.BuildingBlocks.count(c.bot().getInventory()) + "）");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了但没过去") : null;
				}),

				new Scenario("RB4", "四面是沟的泥土小岛，离岛边两格，身上 2 块圆石，要去 40 格外：不当场说确定到不了，先挖岛上的土补方块，再搭 13 格桥出去", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-20, 19, -20, 21, Arena.SURFACE - 1, 20, Blocks.BEDROCK); // walls and floor it can't dig through
					a.fill(-19, 20, -19, 20, Arena.SURFACE - 1, 19, Blocks.AIR);
					a.fill(-6, 20, -3, 7, Arena.SURFACE - 1, 3, Blocks.DIRT); // small enough that a search goes through all it can get to
					teleport(bot, a, 5, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.BREAD, 16);
					return farTrip(new BlockPos(a.origin.getX() + 40, Arena.SURFACE, a.origin.getZ()), Mode.NORMAL);
				}, c -> c.bot().getBlockX() >= c.arena().origin.getX() + 21 ? Scenario.Outcome.pass("补了方块搭过去了")
						: c.ended() ? Scenario.Outcome.fail("没过去就结束了，“确定到不了” " + c.logCount("确定到不了") + " 次") : null),

				new Scenario("RB2", "去 30 格外的玩家身边，身上 40 块圆石，中间 10 格宽的沟要搭桥：搭完剩 30 块，路上补到 64 块，补完接着走到", 3 * MINUTE, (a, bot, me) -> {
					a.fill(7, 19, -100, 18, Arena.SURFACE - 1, 100, Blocks.BEDROCK);
					a.fill(8, 20, -100, 17, Arena.SURFACE - 1, 100, Blocks.AIR); // 10 wide, too long to go round
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 30.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.COBBLESTONE, 40);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					// What the restock came to (walking on, it may lay one or two to step up).
					int topped = 0;
					for (var m = java.util.regex.Pattern.compile("方块补到 (\\d+) 个").matcher(c.log()); m.find(); ) {
						topped = Math.max(topped, Integer.parseInt(m.group(1)));
					}
					boolean there = c.bot().position().distanceTo(c.arena().at(30, Arena.SURFACE, 0).getBottomCenter()) <= 3;
					// Up to TOP_UP, less the few it lays climbing out of the pits it digs.
					if (there && topped >= Conduct.Building.TOP_UP - 8) {
						return Scenario.Outcome.pass("补到 " + topped + " 个，接着走到了");
					}
					return c.ended() ? Scenario.Outcome.fail((there ? "到了" : "没到") + "，补到 " + topped + " 个") : null;
				}),

				// The same log, walking: a lava lake wider than the widest window, too few blocks to
				// bridge it, the ground all round to dig for more.
				new Scenario("PP2", "比 ±64 还宽的岩浆湖挡住 400 格外的目标，身上 2 块圆石：绕过去，不在湖边来回走，也不放弃", 8 * MINUTE, (a, bot, me) -> {
					a.fill(8, Arena.SURFACE - 2, -100, 90, Arena.SURFACE - 1, 100, Blocks.LAVA); // 83 wide, 201 long, 2 deep
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					give(bot, Items.BREAD, 16);
					BlockPos far = a.at(400, Arena.SURFACE, 0);
					return farTrip(far, Mode.AGGRESSIVE);
				}, NoWayScenes::roundTheEdge),

				// The same, but a chasm instead of lava: over air it may bridge, so partial routes that
				// run out of blocks half way across come back from every search.
				new Scenario("PP3", "比 ±64 还宽的深沟挡住 400 格外的目标，身上 2 块圆石：绕过去，不在沟边来回走，也不放弃", 3 * MINUTE, (a, bot, me) -> {
					a.fill(7, 0, -100, 91, Arena.SURFACE - 1, 100, Blocks.BEDROCK); // walls and floor it can't dig through
					a.fill(8, 1, -100, 90, Arena.SURFACE - 1, 100, Blocks.AIR); // 83 wide, 201 long, 40 deep
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					give(bot, Items.BREAD, 16);
					return farTrip(a.at(400, Arena.SURFACE, 0), Mode.NORMAL);
				}, NoWayScenes::roundTheEdge),

				// The player asked: and with nothing at all down there?
				new Scenario("PP7", "同 PP3，沟底是虚空：绕过去，不站在边上等着跳", 3 * MINUTE, (a, bot, me) -> {
					a.fill(7, 0, -100, 91, Arena.SURFACE - 1, 100, Blocks.BEDROCK);
					a.fill(8, a.level.getMinY(), -100, 90, Arena.SURFACE - 1, 100, Blocks.AIR);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					give(bot, Items.BREAD, 16);
					return farTrip(a.at(400, Arena.SURFACE, 0), Mode.NORMAL);
				}, NoWayScenes::roundTheEdge),

				seaMine("W63", "玩家在大海底下封闭的矿洞里，岸在 60 格外：不下潜，从岸上挖过去（以前只看框外 32 格，看不到岸，说过不去）", Blocks.STONE,
						c -> c.ended() ? c.bot().getY() < 30 ? Scenario.Outcome.pass("从岸上挖过来了") : Scenario.Outcome.fail("任务结束了，没到") : null),

				seaMine("W76", "同上，矿洞外面一圈基岩（真到不了）：放大再看一次，还是没有，就说明，在上面等，不下潜", Blocks.BEDROCK,
						c -> c.ticks() > 800 && c.logHas("过不去") ? Scenario.Outcome.pass("说明了，在上面等") : c.ended() ? Scenario.Outcome.fail("任务结束了") : null)
		);
	}

	/** One search from where the bot is, in that window, for 400 blocks east of the arena's middle, on this thread, to the end. */
	private static com.vale.helperbot.path.LocalPathfinder searchFarEast(Scenario.Context c, LocalPathfinder.Limits window) {
		BotPlayer bot = c.bot();
		BlockPos target = c.arena().at(400, Arena.SURFACE, 0);
		var search = new LocalPathfinder(c.arena().level, bot.getInventory(), Mode.NORMAL,
				Mode.spareHealth(bot.getHealth()), bot.blockPosition(), bot.getY(), (w, p, floor) -> p.equals(target), target, true,
				window, com.vale.helperbot.path.Avoided.NONE, bot.movement().airProfile(), LocalPathfinder.NO_ROUTE);
		while (!search.step(50_000_000L)) {
			// on this thread, to the end
		}
		return search;
	}

	/** PP6: a search asked again is the same question only with nothing changed. */
	private static Scenario.Outcome askedAgain(Scenario.Context c) {
		BotPlayer bot = c.bot();
		Arena a = c.arena();
		var none = com.vale.helperbot.path.Avoided.NONE;
		var one = it.unimi.dsi.fastutil.longs.LongSet.of(a.at(3, Arena.SURFACE, 0).asLong());
		record Change(String what, boolean same, Runnable does, com.vale.helperbot.path.Avoided closed) {
		}
		for (Change ch : new Change[] {
				new Change("什么都没变", true, () -> { }, none),
				new Change("30 格外换了一块方块", false, () -> a.set(30, Arena.SURFACE, 0, Blocks.STONE), none),
				new Change("多了一块圆石", false, () -> give(bot, Items.COBBLESTONE, 1), none),
				new Change("血只剩 3 点", false, () -> bot.setHealth(3), none),
				new Change("挪了一格", false, () -> teleport(bot, a, 1, Arena.SURFACE, 0), none),
				new Change("有临时绕开的格子", false, () -> { }, new com.vale.helperbot.path.Avoided(one, one)),
		}) {
			var before = asked(c, ch.closed());
			ch.does().run();
			if (before.same(asked(c, ch.closed())) != ch.same()) {
				return Scenario.Outcome.fail(ch.what() + "：应该" + (ch.same() ? "一样" : "不一样"));
			}
		}
		// All it could get to is round it: what changes far off is nothing to it, what changes there is.
		var all = new com.vale.helperbot.path.Asked.Box(a.at(-3, Arena.SURFACE - 3, -3), a.at(3, Arena.SURFACE + 3, 3));
		for (int x : new int[] {40, 2}) {
			var then = asked(c, none, all);
			a.set(x, Arena.SURFACE, 1, Blocks.STONE);
			if (then.same(asked(c, none)) != x > 3) {
				return Scenario.Outcome.fail("走得到的只有身边 3 格，" + x + " 格外换了一块方块：应该" + (x > 3 ? "一样" : "不一样"));
			}
		}
		return Scenario.Outcome.pass("八样都对");
	}

	private static final com.vale.helperbot.path.PathGoal NOWHERE = (w, p, floor) -> false;

	/** What a search from where the bot is would be asked now, in the widest window. */
	private static com.vale.helperbot.path.Asked asked(Scenario.Context c, com.vale.helperbot.path.Avoided closed) {
		return asked(c, closed, null);
	}

	private static com.vale.helperbot.path.Asked asked(Scenario.Context c, com.vale.helperbot.path.Avoided closed, com.vale.helperbot.path.Asked.Box looked) {
		BotPlayer bot = c.bot();
		var window = LocalPathfinder.LEVELS[2];
		return new com.vale.helperbot.path.Asked(NOWHERE, com.vale.helperbot.path.Snapshot.around(c.arena().level, bot.blockPosition(), window, false), window,
				bot.blockPosition(), bot.getY(), com.vale.helperbot.game.Digging.copyBag(bot), Mode.spareHealth(bot.getHealth()),
				bot.movement().airProfile(), closed, looked);
	}

	/** PP4: the way it comes back with leads off the spur and ends on the ravine's bank, not out on the few blocks it has. */
	private static Scenario.Outcome wayRound(Scenario.Context c) {
		var search = searchFarEast(c, LocalPathfinder.LEVELS[2]);
		var steps = search.result().steps();
		if (steps.isEmpty()) {
			return Scenario.Outcome.fail("0 步（搜了 " + search.nodes() + " 格）");
		}
		BlockPos end = steps.get(steps.size() - 1).to();
		int x = end.getX() - c.arena().origin.getX();
		String what = steps.size() + " 步，停在 x=" + x + "，z=" + (end.getZ() - c.arena().origin.getZ()) + "（搜了 " + search.nodes() + " 格）";
		return x <= 7 || x >= 61 ? Scenario.Outcome.pass(what) : Scenario.Outcome.fail(what);
	}

	/**
	 * One windowed search towards a target far off, across a ravine it has too few blocks to bridge:
	 * the progress it reports is what walking the steps it returns gains, by the same estimate.
	 * (A path running out of blocks is cut short of its first bridge block; the progress used to be
	 * that of the far end it was cut from, so a few steps along the edge looked worth taking.)
	 */
	private static Scenario.Outcome partialProgress(Scenario.Context c) {
		BlockPos start = c.bot().blockPosition();
		var search = searchFarEast(c, LocalPathfinder.LEVELS[0]);
		var steps = search.result().steps();
		if (search.blocksShort() == 0) {
			return Scenario.Outcome.fail("场景没搭对：没有哪条路因为方块不够被放弃");
		}
		BlockPos end = steps.isEmpty() ? start : steps.get(steps.size() - 1).to();
		double real = (search.estimate(start) - search.estimate(end)) * Mode.NORMAL.speed();
		double said = search.progressBlocks();
		String what = String.format(java.util.Locale.ROOT, "说近了 %.1f 格，返回的 %d 步走完近了 %.1f 格", said, steps.size(), real);
		return Math.abs(said - real) < 0.01 ? Scenario.Outcome.pass(what) : Scenario.Outcome.fail(what);
	}

	/** For the LP scenes: how far each has got. */
	private static final int[] LP = new int[5];

	/** W63, W76: the player in a closed mine under a wide sea, the bot afloat over it. It doesn't dive for it. */
	private static Scenario seaMine(String id, String title, net.minecraft.world.level.block.Block shell, Scenario.Check check) {
		return new Scenario(id, title, 5 * MINUTE, (a, bot, me) -> {
			a.fill(-60, 30, -60, 60, 40, 60, Blocks.WATER);
			a.fill(-2, 22, -2, 2, 29, 2, shell);
			a.fill(-1, 23, -1, 1, 25, 1, Blocks.AIR);
			me.teleportTo(a.level, a.origin.getX() + 0.5, 23, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
			teleport(bot, a, 12, 40, 0);
			give(bot, Items.IRON_PICKAXE, 1);
			give(bot, Items.BREAD, 16);
			WET[0] = false;
			return new ComeTask(me, Mode.NORMAL);
		}, c -> (WET[0] |= c.bot().movement().headUnderwater() && c.bot().getY() < 39 && Math.abs(c.bot().getX() - c.arena().origin.getX()) < 55) ? Scenario.Outcome.fail("潜下去了") : check.check(c));
	}

	/** LP7, LP8: a corridor with a dead end each way and the target past one of them. A look at each, once, and it says so. */
	private static Scenario bothEndsDead(String id, String title, boolean fights) {
		return new Scenario(id, title, 5 * MINUTE, (a, bot, me) -> {
			a.fill(-164, 38, -4, 50, 46, 5, Blocks.BEDROCK);
			a.fill(-160, 41, 0, 44, 43, 1, Blocks.AIR);
			teleport(bot, a, 1, Arena.SURFACE, 0);
			give(bot, Items.BREAD, 32);
			java.util.Arrays.fill(LP, 0);
			com.vale.helperbot.bot.BotTask trip = farTrip(a.at(200, 41, 1), Mode.NORMAL);
			return new com.vale.helperbot.bot.BotTask() {
				@Override
				public Status tick(BotPlayer b) {
					return LP[1] == 1 ? Status.RUNNING : trip.tick(b); // (what the borrowed movement comes to is nothing to do with the trip)
				}

				@Override
				public void onEnd(BotPlayer b, Status status) {
				}

				@Override
				public String describe() {
					return trip.describe();
				}
			};
		}, c -> {
			// LP: 0 it's been east, 1 in a fight, 2 since when, 3 times there and back, 4 furthest west.
			var m = c.bot().movement();
			int x = c.bot().getBlockX() - c.arena().origin.getX(), now = (int) c.ticks();
			if (x > 24) {
				LP[0] = 1;
			} else if (LP[0] == 1 && x < 8) {
				LP[0] = 0;
				LP[3]++;
			}
			LP[4] = Math.min(LP[4], x);
			if (fights && LP[1] == 0 && x >= 10 && x <= 14 && now - LP[2] > 60 && m.status() == com.vale.helperbot.bot.MovementController.Status.MOVING) {
				// The movement borrowed for a second, for a block to the side, as the restock does (a fight gives it back as soon as there is nothing after it).
				BlockPos off = c.arena().at(x, 41, 1 - (c.bot().getBlockZ() - c.arena().origin.getZ()));
				m.borrow(BotPlayer.Layer.RESTOCK);
				m.errand((w, p, floor) -> p.equals(off), off, "借走");
				LP[1] = 1;
				LP[2] = now;
			} else if (LP[1] == 1 && now - LP[2] > 20) {
				m.giveBack(BotPlayer.Layer.RESTOCK, "还回来");
				LP[1] = 0;
				LP[2] = now;
			}
			String seen = "来回 " + LP[3] + " 趟，最西到 " + LP[4] + "，用了 " + now / 20 + " 秒";
			if (LP[3] > 1) {
				return Scenario.Outcome.fail("又来了一轮：" + seen);
			}
			// (The widest window sees 64 blocks off: from there on it has seen the west end, 160 off.)
			return !c.ended() ? null : LP[4] > -(160 - 64) ? Scenario.Outcome.fail("西头没看过就说去不了：" + seen) : Scenario.Outcome.pass("两头各看一遍就停下来了：" + seen);
		});
	}

	/** One search part of the way, on its own: does it say there's nowhere left to go? */
	private static boolean noWay(BotPlayer b, net.minecraft.world.level.BlockGetter world, BlockPos from, BlockPos to, LocalPathfinder.Limits limits,
								 com.vale.helperbot.path.Avoided avoid, int spare) {
		com.vale.helperbot.path.Seen seen = new com.vale.helperbot.path.Seen();
		LocalPathfinder search = new LocalPathfinder(world, com.vale.helperbot.game.Digging.copyBag(b), Mode.NORMAL, spare, from, from.getY(),
				(w, p, floor) -> p.equals(to), to, true, limits, avoid, com.vale.helperbot.path.Air.profile(b, false, 0, 0), LocalPathfinder.NO_ROUTE).seeing(seen);
		while (!search.step(5_000_000)) {
			// (The corridor's a hundred blocks.)
		}
		search.tellSeen();
		return seen.nothingLeft();
	}

	/**
	 * Past the obstacle from x=8 to x=90, that ends 100 blocks to either side: not pacing its edge with partial routes from the widest
	 * window, nor giving up. (Giving up would do, saying why, and it did, for believing the bottom next to it: a ravine it could walk round.)
	 */
	private static Scenario.Outcome roundTheEdge(Scenario.Context c) {
		int widest = c.logCount("±64 格，先走一段");
		int x = c.bot().blockPosition().getX() - c.arena().origin.getX();
		String seen = "最大窗口的半截路线 " + widest + " 次，现在 x=" + x + "，用了 " + c.ticks() / 20 + " 秒";
		if (!c.bot().isAlive()) {
			return Scenario.Outcome.fail("死了；" + seen);
		}
		if (x > 90) {
			return Scenario.Outcome.pass("过去了；" + seen);
		}
		if (widest >= 8) {
			return Scenario.Outcome.fail("在边上来回走；" + seen);
		}
		return c.ended() ? Scenario.Outcome.fail("停下来了（" + c.bot().lastTaskStatus() + "），旁边绕得过去；" + seen) : null;
	}
}
