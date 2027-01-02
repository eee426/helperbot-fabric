package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import com.vale.helperbot.task.ComeTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/**
 * Moving in water: swimming, going up for air, finding its way out when it's shut in, water that comes in. Whether to go in at all for
 * something is {@link DiveScenes}.
 */
final class SwimScenes {
	private SwimScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("W69", "在水池里往下沉（离整数高度差一点），池边外面是一道很深的空沟，沟对面的岸上有树；背包里有圆石（玩家报告：在水里一直搭桥失败，淹死）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-5, Arena.SURFACE - 14, -4, 9, Arena.SURFACE - 1, 4, Blocks.STONE);
					a.fill(-4, Arena.SURFACE - 10, -3, 0, Arena.SURFACE - 1, 3, Blocks.WATER);
					a.fill(1, Arena.SURFACE - 13, -3, 3, Arena.SURFACE - 1, 3, Blocks.AIR);
					a.tree(14, 0, 5);
					teleport(bot, a, -1, Arena.SURFACE - 3, 0);
					bot.setPos(bot.getX(), bot.getY() + 0.01, bot.getZ());
					give(bot, Items.COBBLESTONE, 32);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, c -> {
					if (c.log().contains("搭桥放方块失败")) {
						return Scenario.Outcome.fail("在水里搭桥放方块失败");
					}
					if (!c.bot().isAlive()) {
						return Scenario.Outcome.fail("死了");
					}
					return c.bot().getInventory().countItem(Items.OAK_LOG) >= 1 ? Scenario.Outcome.pass("出了水拿到了") : null;
				}),

				new Scenario("WB2", "锁定的鱿鱼在浅处，规划好路线它就躲进水下隧道深处（直线不到 16 格，一口气来回不够）：最多换一次气就判到不了、不再打它，不上上下下潜好几次，也不追一分钟靠超时放弃（玩家报告：追发光鱿鱼，一直游下去又上来）", 3 * MINUTE, (a, bot, me) -> {
					// A pool, a shaft down from it, and at the bottom a tunnel two high off to the side, sealed
					// at its far end: 8 down and 12 across, 14 by the crow, more than a breath there and back.
					// All in bedrock, or it digs a dry shaft down onto the tunnel from the ground above.
					a.fill(2, 29, -3, 24, 40, 3, Blocks.BEDROCK);
					a.fill(3, 38, -2, 12, 40, 2, Blocks.WATER);
					a.fill(10, 30, 0, 10, 37, 0, Blocks.WATER);
					a.fill(10, 30, 0, 22, 31, 0, Blocks.WATER);
					var squid = a.spawn(EntityType.SQUID, 10, 38, 0);
					squid.setNoAi(true);
					SQUID[0] = squid;
					teleport(bot, a, 0, Arena.SURFACE, 0);
					// Nothing to spend drowning, and nothing to heal on: one breath is all it has.
					hungry(bot, 12, 6); // (and no sprint-swimming on 6)
					give(bot, Items.IRON_SWORD, 1);
					return new AcquireTask(me, Items.INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					var squid = SQUID[0];
					if (squid != null && squid.isAlive() && squid.getY() > 33 && c.logHas("盯上了") && c.logHas("规划出")) {
						squid.setPos(c.arena().origin.getX() + 22.5, 30, c.arena().origin.getZ() + 0.5);
					}
					int trips = c.logCount("这口气不够走下去") + c.logCount("该换气了");
					if (c.logHas("追不上")) {
						return Scenario.Outcome.fail("追了一分钟靠超时才放弃，没判出到不了（换了 " + trips + " 次气）");
					}
					if (c.logHas("这一单不再打它")) {
						return trips <= 2 ? Scenario.Outcome.pass("换了 " + trips + " 次气，判到不了，不再打它")
								: Scenario.Outcome.fail("上上下下 " + trips + " 次才放弃");
					}
					if (c.count(Items.INK_SAC) > 0) {
						return Scenario.Outcome.fail("打到了：场景搭得不对，那里其实一口气够");
					}
					if (trips > 4) {
						return Scenario.Outcome.fail("上上下下 " + trips + " 次还在追");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了（" + c.bot().lastTaskStatus() + "），没判它到不了") : null;
				}),

				new Scenario("SW2", "水下冲刺游到 24 格外，进 16 格后每半秒改一次目标（像追着会动的鱼重新规划）：一直保持游泳姿态，不在每次重新规划时变回站立（玩家报告：游泳转向时一抽一抽地站起来）", MINUTE, (a, bot, me) -> {
					a.fill(-2, 30, -3, 30, 40, 3, Blocks.WATER); // open to the sky at 41
					teleport(bot, a, 0, 32, 0);
					give(bot, Items.BREAD, 8);
					POKED[0] = 0;
					POSE_FLIPS[0] = 0;
					SW2_AT[0] = null;
					SW2_RUN[0] = 0;
					return toCell(a.at(24, 32, 0), Mode.NORMAL);
				}, c -> {
					BotPlayer b = c.bot();
					BlockPos goal = c.arena().at(24, 32, 0);
					boolean swimming = b.isSwimming();
					// Under way on its own (swimming once already, not there yet, nobody else has the movement),
					// and moving: count every tick it's standing up instead.
					boolean moved = SW2_AT[0] != null && b.position().distanceToSqr(SW2_AT[0]) > 1e-6;
					boolean own = b.movement().holder() == BotPlayer.Layer.TASK;
					boolean under = b.isEyeInFluid(net.minecraft.tags.FluidTags.WATER); // (head out, vanilla stands: no swimming pose)
					// A jerk is standing up for two ticks or more and lying down again, all of it under water: a tick on its
					// own is vanilla's (the pose follows sprinting a tick later), and coming up to go ashore it stands up
					// a little before its head is out (on the last block to the top it doesn't sprint).
					if (!under) {
						SW2_RUN[0] = 0;
					} else if (POKED[0] == 1 && own && moved && !swimming) {
						SW2_RUN[0]++;
					} else if (swimming) {
						if (SW2_RUN[0] >= 2) {
							POSE_FLIPS[0]++;
						}
						SW2_RUN[0] = 0;
					}
					SW2_AT[0] = b.position();
					if (swimming) {
						POKED[0] = 1;
					}
					// (Within 16 of it, as hunting re-aims at what it chases: see HuntTask#chase.)
					if (c.ticks() % 10 == 0 && POKED[0] == 1 && own && !c.ended() && b.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(goal)) <= 16) {
						b.movement().retarget((w, p, f) -> p.equals(goal), goal);
					}
					if (!c.ended()) {
						return null;
					}
					return POSE_FLIPS[0] == 0 ? Scenario.Outcome.pass("一路都是游泳姿态")
							: Scenario.Outcome.fail("游的途中站起来又趴下 " + POSE_FLIPS[0] + " 次");
				}),

				new Scenario("WB3","水下换气：正上方 18 格水再上面是顶，空气在旁边（一大片水，贴着底从墙下的缺口横游到另一个水潭，再往上 8 格）：绕过去换气，不在顶下面憋死（玩家报告：打发光鱿鱼，在地下含水层里淹死）", MINUTE, (a, bot, me) -> {
					// Like the aquifer it drowned in: water right up to a lid, and the air a way off to the side.
					// A wide body of water (the search rushes up it), a low gap through the wall at the bottom.
					a.fill(-8, 10, -8, 16, 34, 8, Blocks.BEDROCK);
					a.fill(-6, 12, -6, 6, 30, 6, Blocks.WATER);
					a.fill(6, 12, 0, 10, 13, 0, Blocks.WATER);
					a.fill(9, 12, -1, 13, 20, 1, Blocks.WATER);
					a.fill(9, 21, -1, 13, 24, 1, Blocks.AIR);
					teleport(bot, a, 0, 12, 0);
					hungry(bot, 12, 6); // nothing to spend drowning; no sprinting
					bot.setAirSupply(200);
					return null;
				}, c -> {
					if (!c.bot().isAlive() || c.bot().getHealth() <= 0) {
						return Scenario.Outcome.fail("淹死了");
					}
					if (!c.bot().isEyeInFluid(net.minecraft.tags.FluidTags.WATER)) {
						return Scenario.Outcome.pass("头出水了（" + c.bot().blockPosition().toShortString() + "），血 " + c.bot().getHealth());
					}
					return c.ticks() > 50 * 20 ? Scenario.Outcome.fail("50 秒还在水下（" + c.bot().blockPosition().toShortString() + "）") : null;
				}),

				new Scenario("WB4", "封闭的水洞（三格深，往北 40 格，四面基岩，只有南头一个气孔），机器人在洞里 20 格处、气不满，要去北边 110 格外：换了气也出不去，就不去换气，直接判去不了（玩家报告：抓发光鱿鱼时在水下洞穴的气孔那里来回转，每次都说气不够）", MINUTE, (a, bot, me) -> {
					a.fill(-4, 20, -4, 6, 30, 46, Blocks.BEDROCK);
					a.fill(0, 23, 0, 2, 25, 40, Blocks.WATER);
					a.fill(1, 26, 0, 1, 28, 0, Blocks.AIR); // the air hole, capped
					teleport(bot, a, 1, 23, 20);
					bot.setAirSupply(300);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(1, 25, 110), Mode.NORMAL);
				}, c -> {
					int trips = c.logCount("这口气不够走下去");
					if (trips > 0) {
						return Scenario.Outcome.fail("说气不够，上去换了 " + trips + " 次气（换了也出不去）");
					}
					return c.ended() ? Scenario.Outcome.pass("没去换气，判去不了（" + c.bot().lastTaskStatus() + "）") : null;
				}),

				new Scenario("WB5", "WB4 那个水洞的原样地形（从玩家存档复制，scenes/glow-squid-pocket.bin，以 403, -253 的气孔为起点）：要去北边 70 格外的 380, -177：不再上去换气、回来、同样的规划再来一遍（玩家报告：抓发光鱿鱼时在水下洞穴的气孔那里来回转，每次都说气不够）", 2 * MINUTE, (a, bot, me) -> {
					// 22 lower: sea level there (first free cell over the water, 63) onto the flat world's 41,
					// so the search's sense of how deep it is matches the game's (see Arena#paste).
					if (!a.paste("glow-squid-pocket.bin", 399, -246, WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/glow-squid-pocket.bin");
					}
					teleport(bot, a, 403 - 399, 1 + WB5_DY, -253 + 246);
					// (What it had in the game isn't known beyond the 120 blocks the log names: a pickaxe
					// besides, as anyone that far down would have.)
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.COBBLESTONE, 56);
					hungry(bot, 20, 6); // too hungry to sprint, as it was (it had gone to eat a little before)
					return farTrip(a.at(380 - 399, WB5_DY, -177 + 246), Mode.NORMAL);
				}, c -> {
					int breaths = c.logCount("换好气了");
					if (breaths >= 4) {
						return Scenario.Outcome.fail("上去换了 " + breaths + " 次气，还在原地附近转（" + c.bot().lastTaskStatus() + "）");
					}
					return c.ended() ? Scenario.Outcome.pass("换了 " + breaths + " 次气（" + c.bot().lastTaskStatus() + "）") : null;
				}),

				new Scenario("WB7", "玩家存档里的地下含水洞（scenes/glow-ocean-stuck.bin，整块下移 22 格让海平面对上 41，横向平移保持 16 格对齐：上去要多久按 16×16 的块算，对不齐就算得不一样）：机器人在洞里水下 (291, 29, -229)，气 335，要去西边的冷海：不在原地泡着、一步都不走（实测：每次搜路“起点的下一步 17 个，因为气不够排除 17 个”，泡了 3 分钟）", 2 * MINUTE, (a, bot, me) -> {
					// Anchored so the scene's x and z are the game's, give or take whole tiles of 16.
					int ax = a.origin.getX() - Math.floorDiv(a.origin.getX() - 291, 16) * 16, az = a.origin.getZ() - Math.floorDiv(a.origin.getZ() + 229, 16) * 16;
					if (!a.paste("glow-ocean-stuck.bin", ax, az, WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/glow-ocean-stuck.bin");
					}
					teleport(bot, a, 291 - ax, 29 + WB5_DY, -229 - az);
					bot.setAirSupply(255); // 335 of 380 with its health's share, as it had
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return farTrip(a.at(239 - ax, WB5_DY, -286 - az), Mode.NORMAL);
				}, c -> {
					int stuck = c.logCount("因为气不够排除 17 个");
					if (stuck >= 3) {
						return Scenario.Outcome.fail("在原地一步都不走，反复说气不够（" + stuck + " 次）");
					}
					return c.ended() ? Scenario.Outcome.pass("走了（" + c.bot().lastTaskStatus() + "）") : null;
				}),

				new Scenario("WB8", "WB7 的根子，人造：地下一片水（33×9，三层能游，一千多格，四面基岩），只有东头一根竖井通到一个空气小格，竖井正下面那两格是基岩（最下两层没有直通上去的柱子）；机器人在最上层，离竖井 12 格，满气，去小格：游过去，不被当成“上不去”拉去换气（实测：下一层那格按层看没有直通的柱子，往外摸 512 格没摸到，答“上不去”，还把摸过的前一半连机器人那格都记成“上不去”；机器人脚在下一层，满气时报“上去要 ? 秒”）", MINUTE, (a, bot, me) -> {
					a.fill(-18, 20, -6, 18, 31, 6, Blocks.BEDROCK);
					a.fill(-16, 22, -4, 16, 25, 4, Blocks.WATER);
					a.fill(14, 22, 0, 14, 23, 0, Blocks.BEDROCK); // under the shaft: the lower layers have no column straight up
					a.fill(14, 26, 0, 14, 27, 0, Blocks.WATER); // the shaft through the roof
					a.fill(14, 28, 0, 14, 29, 0, Blocks.AIR); // the pocket to breathe in
					teleport(bot, a, 2, 24, 0);
					return toCell(a.at(14, 27, 0), Mode.NORMAL);
				}, c -> {
					if (c.logHas("该换气了")) {
						// A full breath and 80 ticks of a way: only a way up taken for none sends it up for air.
						return Scenario.Outcome.fail("满气被迫换气：" + c.log().lines().filter(l -> l.contains("该换气了")).findFirst().orElse(""));
					}
					if (!c.ended()) {
						return null;
					}
					return c.bot().getBlockX() == c.arena().origin.getX() + 14 && c.bot().getBlockY() >= 27 ? Scenario.Outcome.pass("游到了小格")
							: Scenario.Outcome.fail("没到（" + c.bot().lastTaskStatus() + "，气不够排除 " + c.logCount("因为气不够排除") + " 次）");
				}),

				new Scenario("WB9", "封闭的水下隧道（三格深，往北 80 格，四面基岩，只有南头一个气孔），机器人在气孔下面、满气，要去北边 110 格外：一口气只够游到二十几格外再回来，到那里就走不下去；换满气回到那里也走不下去，就不再从气孔游回那里，判去不了（实测 profile-glow24，种子 18049787748125：换完气，“先走一段”的路又指回那个走不下去的地方，在水洞里来回转了 6 分钟）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-4, 20, -4, 6, 30, 84, Blocks.BEDROCK);
					a.fill(0, 23, 0, 2, 25, 80, Blocks.WATER);
					a.fill(1, 26, 0, 1, 28, 0, Blocks.AIR); // the air hole, capped
					teleport(bot, a, 1, 23, 1);
					give(bot, Items.BREAD, 8);
					return farTrip(a.at(1, 25, 110), Mode.NORMAL);
				}, c -> {
					// One breath's way in ends some 15 blocks along (the air, not the window, says where); after
					// the breath, back there is the loop: how many times round it went in the soak run was down
					// to how much air it had each time it got there, the going back is the same every time.
					int breaths = c.logCount("换好气了");
					if (breaths > 0 && c.bot().getBlockZ() - c.arena().origin.getZ() >= 12) {
						return Scenario.Outcome.fail("换完气又游回走不下去的地方（z+" + (c.bot().getBlockZ() - c.arena().origin.getZ()) + "）");
					}
					return c.ended() ? Scenario.Outcome.pass("换了 " + breaths + " 次气，没再游回去，判去不了（" + c.bot().lastTaskStatus() + "）") : null;
				}),

				new Scenario("WB10", "水下打架时转去换气：一池水，头顶是基岩，空气在旁边（池底一条水道通到一口竖井，井口有空气）；移动先被借去走几格（像打架层追怪），路线在手里时换目标：新路线来之前，不拿追击那条路的剩余时间当去新目标的；然后气降到刚好要去换气、那条路走得到：顺着去换气的路走到空气，不判成走不通、改成直着往上顶着基岩（实测 corner-glow24 的 04 局，种子 18049787748125：换气层读到的“路线还要多少刻”是打架那条旧路线的，去换气的路一直在近却永远比它多，60 刻后被扔掉，淹死）", MINUTE, (a, bot, me) -> {
					inRoofedPool(a, bot);
					WB10[0] = 0;
					return null;
				}, c -> {
					BotPlayer b = c.bot();
					var m = b.movement();
					if (WB10[0] == 0) {
						// The movement borrowed to go a few blocks off, as the restock does (a fight gives it back as soon as there is nothing after it).
						BlockPos off = c.arena().at(5, 20, 0);
						m.borrow(BotPlayer.Layer.RESTOCK);
						m.errand((w, p, floor) -> p.equals(off), off, "借走");
						WB10[0] = 1;
						return null;
					}
					if (WB10[0] == 1) {
						if (m.route() == null) {
							return null; // till that route is in hand
						}
						// The goal changed as the breathing layer changes it (see MovementController#headForAir): the
						// route in hand is still the chase's till a new one comes, which may be ticks off (a soak run's
						// was 5: a search of 15105 cells). Asked now what the way to the new goal takes, it must
						// not answer with the chase's: the breathing layer took that for its best and dropped the
						// way up that was getting nearer.
						BlockPos air = c.arena().at(13, 30, 0);
						m.retarget((w, p, floor) -> p.equals(air), air);
						double left = m.ticksLeftOnRoute();
						if (!Double.isNaN(left)) {
							return Scenario.Outcome.fail(String.format(java.util.Locale.ROOT, "换了目标，手里还是追击那条路，却说去新目标还要 %.1f 刻", left));
						}
						needsAirNow(b);
						WB10[0] = 2;
						return null;
					}
					if (c.logHas("找路上不去")) {
						return Scenario.Outcome.fail("把去换气的路判成走不通扔了，改成直着往上游（头顶是基岩）");
					}
					if (c.logHas("换好气了")) {
						return Scenario.Outcome.pass("顺着路换到了气（" + c.log().lines().filter(l -> l.contains("该换气了")).findFirst().orElse("") + "）");
					}
					return b.isDeadOrDying() || b.isRemoved() ? Scenario.Outcome.fail("淹死了") : null;
				}),

				new Scenario("WB11", "换气的路不排队：和 WB10 一样的水池，后台正算着一个要好几秒的搜索（别的机器人的，或者自己先放着的），这时气降到该去换气：马上就有路，不站着憋气等它算完（草稿里 WB5 淹死过；实测 513 次换气有 15 次白等 1 秒以上，最长 13.7 秒）", MINUTE, (a, bot, me) -> {
					inRoofedPool(a, bot);
					WB11[0] = 0;
					return null;
				}, c -> {
					BotPlayer b = c.bot();
					if (WB11[0] == 0) {
						// A search over the flat land outside whose goal takes a millisecond to ask: eight seconds of it, whatever the machine.
						BlockPos from = c.arena().at(40, Arena.SURFACE, 40);
						LocalPathfinder.Limits limits = new LocalPathfinder.Limits(48, 4, 4, 8000);
						wb11Slow = new com.vale.helperbot.path.PathJob(new LocalPathfinder(com.vale.helperbot.path.Snapshot.around(b.level(), from, limits, false),
								com.vale.helperbot.game.Digging.copyBag(b), Mode.NORMAL, 3, from, from.getY(),
								(w, p, floor) -> {
									for (long until = System.nanoTime() + 1_000_000; System.nanoTime() < until; ) {
										Thread.onSpinWait();
									}
									return false;
								}, from.above(3), false, limits, com.vale.helperbot.path.Avoided.NONE, com.vale.helperbot.path.Air.profile(b, false, 0, 0),
								LocalPathfinder.NO_ROUTE, true, null, false), false);
						needsAirNow(b);
						WB11[0] = 1;
						return null;
					}
					if (WB11[0] == 1 && c.logHas("该换气了")) {
						WB11[0] = 2;
						WB11[1] = (int) c.ticks();
					}
					if (WB11[0] < 2) {
						return b.isDeadOrDying() || b.isRemoved() ? Scenario.Outcome.fail("没去换气就淹死了") : null;
					}
					int waited = (int) c.ticks() - WB11[1];
					boolean under = !wb11Slow.done(), route = b.movement().route() != null;
					if (!route && waited <= 30) {
						return null;
					}
					wb11Slow.cancel();
					return !route ? Scenario.Outcome.fail("该换气了，等了 " + waited + " 刻还没有路" + (under ? "，前面那个搜索还没算完" : ""))
							: !under ? Scenario.Outcome.fail("前面那个搜索已经算完了，没考到") : Scenario.Outcome.pass("前面那个搜索还没算完，" + waited + " 刻就有路了");
				}),

				new Scenario("WB12", "取消了的搜索马上停：一个搜索刚开始，正把上百万格的代价图一口气画完（起点封在基岩里，要画完才知道没路），这时取消它：排在后面的小搜索马上就轮到，不等它画完（实测：换完气回来最久等了 12.8 秒）", 20, (a, bot, me) -> {
					BlockPos in = a.at(0, Arena.SURFACE - 10, 0);
					a.fill(-1, Arena.SURFACE - 11, -1, 1, Arena.SURFACE - 8, 1, Blocks.BEDROCK);
					a.fill(0, Arena.SURFACE - 10, 0, 0, Arena.SURFACE - 9, 0, Blocks.AIR);
					teleport(bot, a, 4, Arena.SURFACE, 4);
					wb12In = in;
					return null;
				}, c -> {
					BlockPos out = c.arena().at(4, Arena.SURFACE, 4);
					com.vale.helperbot.path.PathJob big = wb12Search(c.bot(), wb12In, out, 96, 40);
					pause(300); // (it's drawing by now)
					boolean atIt = !big.done();
					big.cancel();
					long called = System.nanoTime();
					com.vale.helperbot.path.PathJob next = wb12Search(c.bot(), out, out.east(2), 8, 4);
					next.await(30_000_000_000L);
					long waited = (System.nanoTime() - called) / 1_000_000;
					return !atIt ? Scenario.Outcome.fail("前面那个搜索已经算完了，没考到") : !next.result().reachesGoal() ? Scenario.Outcome.fail("后面那个没搜出来")
							: waited > 1500 ? Scenario.Outcome.fail("取消以后，后面那个等了 " + waited + " 毫秒") : Scenario.Outcome.pass("取消以后 " + waited + " 毫秒就轮到后面那个");
				}),

				// The way up to air as one field for all the water (see path/AirField): the same cave, the hole at eight places of the grid.
				airHole("AF1", 0),

				airHole("AF2", 2),

				airHole("AF3", 4),

				airHole("AF4", 6),

				airHole("AF5", 8),

				airHole("AF6", 10),

				airHole("AF7", 12),

				airHole("AF8", 14),

				new Scenario("AF9", "问换气表：基岩包着的一条水道，中间问：没有空气，说没有；45 格外开个气室，说有；堵回去，说没有；开在 54 格外（一口气游不到），说没有", MINUTE, (a, bot, me) -> {
					a.fill(-58, 18, -4, 58, 32, 4, Blocks.BEDROCK);
					a.fill(-56, 22, -1, 56, 24, 1, Blocks.WATER);
					bot.setNoGravity(true);
					teleport(bot, a, 0, 22, 0);
					return null;
				}, c -> {
					BotPlayer b = c.bot();
					var kept = new com.vale.helperbot.path.Escape.Kept();
					java.util.function.DoubleSupplier up = () -> new com.vale.helperbot.path.Escape(b.level(), b.getInventory(),
							com.vale.helperbot.path.Air.profile(b, true, 0, com.vale.helperbot.path.Air.sprintBlocks(b)), kept).ticks(c.arena().at(0, 22, 0));
					double none = up.getAsDouble();
					c.arena().fill(45, 25, -1, 46, 27, 1, Blocks.AIR);
					double far = up.getAsDouble();
					c.arena().fill(45, 25, -1, 46, 27, 1, Blocks.BEDROCK);
					double shut = up.getAsDouble();
					c.arena().fill(54, 25, -1, 55, 27, 1, Blocks.AIR);
					double tooFar = up.getAsDouble();
					String said = String.format(java.util.Locale.ROOT, "没有 %.0f，45 格外 %.0f，堵回去 %.0f，54 格外 %.0f", none, far, shut, tooFar);
					return Double.isInfinite(none) && far > 200 && far < 272 && Double.isInfinite(shut) && Double.isInfinite(tooFar) ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
				}),

				// The cost map goes by the same table (2026-12-24): it had its own, and took what's past the window's edge for air.
				new Scenario("AF10", "基岩包着的水道通到 40 格的窗口外面，要去水道里 36 格远：一路没有空气，估计要说去不了，不能把窗口边当成有空气；窗口外 5 格开个气室，就去得了（只寻路）", MINUTE, (a, bot, me) -> {
					a.fill(-6, 18, -4, 64, 34, 4, Blocks.BEDROCK);
					a.fill(0, 22, 0, 60, 23, 0, Blocks.WATER);
					a.fill(0, 24, 0, 0, 25, 0, Blocks.WATER);
					a.fill(-2, 26, 0, 0, 28, 0, Blocks.AIR); // where it goes down from
					teleport(bot, a, -1, 26, 0);
					return null;
				}, SwimScenes::airPastTheEdge),

				// The way up for air is looked for as far as it was let go from it, and by the same table (2026-12-26): it might be 54 blocks
				// off, the windows went 24 up and 32 down, and past that there was "no way": straight up, digging.
				comesUp("AF11", "开阔的海，40 格深，头顶 3 格处一块 9×9 的石板挡着，空手，气快不够了：绕过石板游上来，用不着最后一招（直着往上挖）", 1, 250, (a, bot) -> {
					a.fill(-44, 1, -44, 44, 40, 44, Blocks.WATER);
					a.fill(-4, 5, -4, 4, 5, 4, Blocks.STONE);
				}),

				comesUp("AF12", "基岩包着的竖井灌满水，顶上封死，空气在 40 格底下拐个弯的气室里，气快不够了：往下游过去", 37, 230, (a, bot) -> {
					a.fill(-3, -6, -3, 6, 44, 3, Blocks.BEDROCK);
					a.fill(0, -3, 0, 0, 38, 0, Blocks.WATER);
					a.fill(1, -3, 0, 3, -2, 0, Blocks.WATER);
					a.fill(2, -1, 0, 3, 1, 0, Blocks.AIR);
				}),

				comesUp("AF13", "水 60 格深，戴着水下呼吸 III 的头盔（一口气更长，敢去得更远），气快不够了：自己找到路游上来", -19, 80, (a, bot) -> {
					a.fill(-13, -20, -13, 13, 40, 13, Blocks.STONE);
					a.fill(-12, -19, -12, 12, 40, 12, Blocks.WATER);
					var helmet = new net.minecraft.world.item.ItemStack(Items.IRON_HELMET);
					helmet.enchant(a.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
							.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.RESPIRATION), 3);
					bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, helmet);
				}),

				new Scenario("WB1", "水下隧道里游到 8 格外：半路气比计划少了 2 秒（像站着想路时掉的），照样把这条路走完，不停下来重新规划（玩家报告：水下追远处的鱼，走一格停一下）", MINUTE, (a, bot, me) -> {
					// A flooded tunnel two high under the ground, open to the air only up a shaft at its start.
					a.fill(-2, 33, -2, 16, 38, 2, Blocks.STONE);
					a.fill(0, 34, 0, 14, 35, 0, Blocks.WATER);
					a.fill(0, 36, 0, 0, 40, 0, Blocks.WATER);
					teleport(bot, a, 0, 34, 0);
					give(bot, Items.BREAD, 8);
					POKED[0] = -1;
					// (8, not 12: with the bit of breath taken it must still be enough to get back up, or the
					// breathing layer rightly takes it up, and that's not what this is about.)
					return toCell(a.at(8, 34, 0), Mode.NORMAL);
				}, c -> {
					BotPlayer b = c.bot();
					if (POKED[0] < 0 && b.isEyeInFluid(net.minecraft.tags.FluidTags.WATER) && b.getBlockX() >= c.arena().origin.getX() + 3) {
						b.setAirSupply(b.getAirSupply() - 40);
						POKED[0] = c.logCount("规划出");
					}
					if (!c.ended()) {
						return null;
					}
					int again = POKED[0] < 0 ? 0 : c.logCount("规划出") - POKED[0];
					if (b.getBlockX() < c.arena().origin.getX() + 7) {
						return Scenario.Outcome.fail("没游到（" + b.lastTaskStatus() + "）");
					}
					return again == 0 ? Scenario.Outcome.pass("一条路走完，没重新规划")
							: Scenario.Outcome.fail("气少了以后重新规划了 " + again + " 次");
				}),

				new Scenario("SW1", "水下游到斜对角 10 格外（池子 3 格深，中间什么都没有）：斜着游过去，十来步，不走 20 步的锯齿（玩家报告：海里走锯齿）", MINUTE, (a, bot, me) -> {
					// (Deeper, it rises first and comes down at the end: the plan prefers it nearer the top,
					// and up or down goes straight, not across the diagonal at the same time.)
					a.fill(-1, 38, -1, 13, 40, 13, Blocks.WATER);
					teleport(bot, a, 0, 38, 0);
					give(bot, Items.BREAD, 8);
					return toCell(a.at(10, 38, 10), Mode.NORMAL);
				}, c -> {
					if (!c.ended()) {
						return null;
					}
					java.util.regex.Matcher m = java.util.regex.Pattern.compile("规划出 (\\d+) 步").matcher(c.log());
					int steps = m.find() ? Integer.parseInt(m.group(1)) : -1;
					if (c.bot().lastTaskStatus() != com.vale.helperbot.bot.BotTask.Status.DONE) {
						return Scenario.Outcome.fail("没游到（" + c.bot().lastTaskStatus() + "）");
					}
					return steps > 0 && steps <= 12 ? Scenario.Outcome.pass("斜着游过去了，" + steps + " 步")
							: Scenario.Outcome.fail("游了 " + steps + " 步（锯齿）");
				}),

				new Scenario("W28", "冰下没气了，站得偏离洞口中心也能浮上去", MINUTE, (a, bot, me) -> {
					a.fill(4, 36, -6, 18, 39, 6, Blocks.WATER);
					a.fill(4, 40, -6, 18, 40, 6, Blocks.ICE);
					a.set(5, 40, 0, Blocks.WATER); // the one hole
					// In the hole's column, but 0.35 off its centre: the body pokes under the ice beside it.
					bot.teleportTo(a.level, a.origin.getX() + 5.85, 38, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.setAirSupply(60);
					give(bot, Items.BREAD, 16);
					return null;
				}, c -> c.logHas("水下也挖") ? Scenario.Outcome.fail("有洞不走，要挖") : c.logHas("换好气了") ? Scenario.Outcome.pass("浮上来了") : null),

				// A step's doings one after another, each by the world the one before left: the time, the breath (REWORK 3A).
				new Scenario("RC1", "从矿洞里挖穿头顶，游进上面的海：计划里算上等水落下来的那十几刻，和实际差不到 1 刻（实测 times-1222：计划 14 刻，实际 28）", MINUTE, (a, bot, me) -> {
					underTheSea(a, bot, me, Blocks.STONE);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					timeSteps(a, st -> !st.toBreak().isEmpty());
					return new ComeTask(me, Mode.NORMAL);
				}, dugOnTime(5, 28, 1)),

				new Scenario("RC2", "挖隧道，半路旁边有水灌进脚下那格：走进去、走出来按水里的速度算，和实际差不到 1 刻（实测 times-1222：计划 6.6 刻，实际 11～14）", MINUTE, (a, bot, me) -> {
					a.fill(-3, 14, -3, 14, 30, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 2, 21, 0, Blocks.AIR);
					a.fill(3, 20, 0, 7, 21, 0, Blocks.STONE);
					a.set(4, 20, 1, Blocks.WATER); // comes in at the feet, never at the head
					a.fill(8, 20, 0, 12, 21, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 12.5, 20, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					give(bot, Items.BREAD, 16);
					timeSteps(a, st -> !st.toBreak().isEmpty());
					return new ComeTask(me, Mode.NORMAL);
				}, dugOnTime(12, 20, 5)),

				new Scenario("RC3", "同 RC1，头顶是深板岩，空着手，挖一块要 15 秒：露着头挖不费气，挖穿以后一口气够游上去，能到（以前挖的时间也算憋着气，说到不了）", 2 * MINUTE, (a, bot, me) -> {
					underTheSea(a, bot, me, Blocks.DEEPSLATE);
					timeSteps(a, st -> false);
					return new ComeTask(me, Mode.NORMAL);
				}, dugOnTime(5, 28, 1)),

				new Scenario("RC4", "站在地板上，底下是水：挖穿地板掉进水里，游到旁边的竖井上去：挖穿那步和实际差不到 1 刻", MINUTE, (a, bot, me) -> {
					a.fill(-3, 10, -3, 9, 36, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 2, 21, 0, Blocks.AIR);
					a.set(2, 19, 0, Blocks.STONE);
					a.fill(2, 16, 0, 5, 18, 0, Blocks.WATER);
					a.fill(5, 19, 0, 5, 23, 0, Blocks.WATER); // and up a shaft
					a.fill(5, 24, 0, 8, 26, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 8.5, 24, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					give(bot, Items.BREAD, 16);
					timeSteps(a, st -> !st.toBreak().isEmpty());
					return new ComeTask(me, Mode.NORMAL);
				}, dugOnTime(8, 24, 1)),

				// Ice is water the tick it's broken. Falling through it was nobody's to do: short of where the step ended it
				// was off its route, and planned the whole way again (W41, REWORK step 3, part 4).
				new Scenario("RC5", "同 RC4，地板是冰：挖开就变成水，穿过这格水落进下面的水里，中途不算“不在这一步的起点”，和实际差不到 1 刻", MINUTE, (a, bot, me) -> {
					a.fill(-3, 10, -3, 9, 36, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 2, 21, 0, Blocks.AIR);
					a.set(2, 19, 0, Blocks.ICE);
					a.fill(2, 16, 0, 5, 18, 0, Blocks.WATER);
					a.fill(5, 19, 0, 5, 23, 0, Blocks.WATER); // and up a shaft
					a.fill(5, 24, 0, 8, 26, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 8.5, 24, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					give(bot, Items.BREAD, 16);
					timeSteps(a, st -> !st.toBreak().isEmpty());
					return new ComeTask(me, Mode.NORMAL);
				}, dugOnTime(8, 24, 1)),

				new Scenario("RC6", "站在冰上，冰底下是石头：挖开冰，下到一格深的水底站稳，再往下挖一格走出去：站着挖，不是漂着挖（漂着慢 5 倍），挖的时间和计划差不到 1 刻", MINUTE, (a, bot, me) -> {
					a.fill(-3, 10, -3, 12, 36, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 2, 21, 0, Blocks.AIR);
					a.set(2, 19, 0, Blocks.ICE);
					a.set(2, 18, 0, Blocks.STONE);
					a.fill(3, 18, 0, 9, 19, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 9.5, 18, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					give(bot, Items.BREAD, 16);
					timeDoings(a, st -> true, d -> d.kind() == com.vale.helperbot.path.Doing.Kind.DIG);
					return new ComeTask(me, Mode.NORMAL);
				}, dugOnTime(9, 18, 2)),

				// Walking on without a stop it's in before the water is (REWORK step 3, part 4): soak smooth-1222, four times.
				new Scenario("RC7", "挖隧道，最后一格头顶上是水：挖开、走进去、接着往上游。走进去只要 4 刻，水 5 刻才流到：等它到，不当成“落脚点没了”重新规划（实测 smooth-1222，4 次）", MINUTE, (a, bot, me) -> {
					a.fill(-3, 14, -3, 10, 36, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 2, 21, 0, Blocks.AIR);
					a.fill(3, 20, 0, 5, 21, 0, Blocks.STONE);
					a.fill(5, 22, 0, 5, 26, 0, Blocks.WATER);
					a.fill(5, 27, 0, 8, 30, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 8.5, 27, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.getInventory().add(efficient(a, Items.DIAMOND_PICKAXE, 5));
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					if (!c.ended()) {
						return null;
					}
					String what = c.ticks() + " 刻，重新规划 " + c.logCount("重新规划") + " 次";
					return c.bot().position().distanceTo(c.arena().at(8, 27, 0).getBottomCenter()) > 3.5 ? Scenario.Outcome.fail("没走到：" + what)
							: c.logCount("重新规划") > 0 ? Scenario.Outcome.fail(what) : Scenario.Outcome.pass(what);
				}),

				// The same question, asked of the steps ahead (Headway#aheadChanged).
				new Scenario("RC8", "在灌满水的竖井里往上游，头上 3 格处的水被人舀走两格，上面的水几刻就流下来补上：接着游，不当成“前方走不通了”重新规划", MINUTE, (a, bot, me) -> {
					a.fill(-3, 16, -3, 6, 44, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 0, 33, 0, Blocks.WATER);
					a.fill(0, 34, 0, 3, 37, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.BREAD, 8);
					POKED[0] = 0;
					return toCell(a.at(0, 32, 0), Mode.NORMAL);
				}, c -> {
					double y = c.bot().getY();
					if (POKED[0] == 0 && y > 22) {
						POKED[0] = 1;
						int at = (int) Math.floor(y) + 3;
						c.arena().fill(0, at, 0, 0, at + 1, 0, Blocks.AIR);
					}
					if (!c.ended()) {
						return null;
					}
					String what = c.ticks() + " 刻，重新规划 " + c.logCount("重新规划") + " 次";
					return POKED[0] == 0 || y < 31.5 || c.logCount("重新规划") > 0 ? Scenario.Outcome.fail(what) : Scenario.Outcome.pass(what);
				}),

				new Scenario("W74", "石头里的一小格水，头顶一块石头，正东两格外有一列通到空气的水，中间隔着石头：挪不过去就挖头顶浮上去（实测淹死：贴着墙，“南北挪 0 格”当成挪成了，每刻都算在动，泡了 50 多秒也不挖）", MINUTE, (a, bot, me) -> {
					a.fill(2, 35, -3, 10, 40, 3, Blocks.STONE);
					a.fill(5, 38, 0, 5, 39, 0, Blocks.WATER);
					a.fill(7, 38, 0, 7, 40, 0, Blocks.WATER);
					teleport(bot, a, 5, 38, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return null;
				}, SwimScenes::gotOut),

				// Shut in under water, it digs its way out by the planner, whichever way is soonest (2026-12-27). It only dug straight up.
				new Scenario("W77", "封死的一小格水，头顶一格石头，旁边一格泥土，泥土后面是空洞；空手：挖泥土出去，不去挖头顶的石头（空手在水下挖石头要 37 秒，会淹死）", MINUTE, (a, bot, me) -> {
					a.fill(-6, 18, -6, 6, 40, 6, Blocks.BEDROCK);
					a.fill(0, 20, 0, 0, 21, 0, Blocks.WATER);
					a.set(0, 22, 0, Blocks.STONE);
					a.fill(-4, 23, -4, 4, 40, 4, Blocks.AIR);
					a.fill(1, 20, 0, 1, 21, 0, Blocks.DIRT);
					a.fill(2, 20, -1, 4, 21, 1, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.BREAD, 16);
					return null;
				}, c -> c.arena().level.getBlockState(c.arena().at(0, 22, 0)).is(Blocks.STONE) ? gotOut(c) : Scenario.Outcome.fail("挖了头顶的石头")),

				new Scenario("W78", "敞着口的水，45 格深，海底一格泥土，下面是空洞；血只剩 12，按一口气算够不着水面：照样往上游，不去挖海底", MINUTE, (a, bot, me) -> {
					a.fill(-13, -10, -13, 13, 40, 13, Blocks.STONE);
					a.fill(-12, -4, -12, 12, 40, 12, Blocks.WATER);
					a.fill(-12, -5, -12, 12, -5, 12, Blocks.DIRT);
					a.fill(-12, -9, -12, 12, -6, 12, Blocks.AIR);
					teleport(bot, a, 0, -4, 0);
					give(bot, Items.BREAD, 16);
					give(bot, Items.DIAMOND_SHOVEL, 1);
					bot.setHealth(12);
					return null;
				}, c -> c.logHas("水下也挖") ? Scenario.Outcome.fail("上面是水，却要挖") : gotOut(c)),

				new Scenario("W79", "封死的一小格水，四面和底下是基岩，头顶三格石头，再上面是空气；铁镐：挖上去", MINUTE, (a, bot, me) -> {
					a.fill(-6, 18, -6, 6, 40, 6, Blocks.BEDROCK);
					a.fill(0, 20, 0, 0, 21, 0, Blocks.WATER);
					a.fill(0, 22, 0, 0, 24, 0, Blocks.STONE);
					a.fill(-4, 25, -4, 4, 40, 4, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return null;
				}, SwimScenes::gotOut),

				new Scenario("W72", "基岩里封死的一池水，没有空气，玩家在里头 16 格远，机器人在旁边的干洞里，隔两格泥土：从侧面挖开，游到玩家身边，玩家回到干洞，它从自己挖开的口子回来，不淹死，不半路掉头（内核现在把侧口算作出口，见 RG7：在游戏里真回得来）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-6, 14, -6, 24, 30, 6, Blocks.BEDROCK);
					a.fill(-2, 20, 0, 0, 21, 0, Blocks.AIR);
					a.fill(1, 20, 0, 1, 21, 0, Blocks.DIRT);
					a.fill(2, 20, -1, 18, 22, 1, Blocks.WATER);
					teleport(bot, a, 0, 20, 0);
					me.teleportTo(a.level, a.origin.getX() + 16.5, 20, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					W72_ME[0] = me;
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					int x = c.bot().blockPosition().getX() - c.arena().origin.getX();
					if (c.bot().isDeadOrDying() || c.bot().isRemoved()) {
						return Scenario.Outcome.fail("淹死了");
					}
					boolean called = W72_ME[0].getX() < c.arena().origin.getX();
					if (!called && x >= 13) {
						W72_ME[0].teleportTo(c.arena().level, c.arena().origin.getX() - 1.5, 20, c.arena().origin.getZ() + 0.5, Set.of(), 0, 0, true);
						c.bot().startTask(new ComeTask(W72_ME[0], Mode.NORMAL));
					}
					if (called && x <= 1 && !c.bot().movement().headUnderwater()) {
						int turned = c.logCount("该换气了");
						return c.bot().getHealth() > 12 && turned <= 1 ? Scenario.Outcome.pass("到了又回来，血 " + Math.round(c.bot().getHealth()) + "，被迫换气 " + turned + " 次")
								: Scenario.Outcome.fail("血 " + Math.round(c.bot().getHealth()) + "，被迫换气 " + turned + " 次");
					}
					return null;
				}),

				new Scenario("W53", "岸上有条小河挡路：照常游过去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 36, -60, 15, 40, 60, Blocks.WATER);
					a.set(18, 40, 0, Blocks.GRASS_BLOCK);
					me.teleportTo(a.level, a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.ended() ? Scenario.Outcome.pass("过去了") : null),

				new Scenario("W57", "在干燥的矿洞里挖穿头顶的湖底，再游上来（挖的时候头在空气里）", 3 * MINUTE, (a, bot, me) -> {
					a.fill(2, 34, -12, 24, 40, 12, Blocks.WATER);
					// Walled in with what it can't mine, and the lake over a stone ceiling.
					a.fill(9, 30, -2, 13, 33, 2, Blocks.OBSIDIAN);
					a.fill(10, 31, -1, 12, 32, 1, Blocks.AIR);
					a.fill(10, 33, -1, 12, 33, 1, Blocks.STONE);
					teleport(bot, a, 11, 31, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					WET[0] |= c.bot().movement().headUnderwater();
					return c.bot().position().distanceTo(c.arena().at(0, Arena.SURFACE, 0).getBottomCenter()) <= 3
							? (WET[0] ? Scenario.Outcome.pass("挖穿湖底游上来了") : Scenario.Outcome.fail("到了，但没走水路"))
							: c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null;
				}),

				new Scenario("W58", "意外：封死的水井，游不出去：逃生时才挖开头顶", 2 * MINUTE, (a, bot, me) -> {
					a.fill(8, 33, 0, 8, 35, 0, Blocks.WATER);
					a.set(8, 36, 0, Blocks.DIRT);
					a.fill(8, 37, 0, 8, 40, 0, Blocks.AIR);
					teleport(bot, a, 8, 33, 0);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.arena().level.getBlockState(c.arena().at(8, 36, 0)).is(Blocks.DIRT) ? null
						: Scenario.Outcome.pass("挖开逃出来了")),

				new Scenario("W60", "封闭水洞顶上的气窝，浮着，头在空气里，四周是石头（玩家报告）：挖出去", 3 * MINUTE, (a, bot, me) -> {
					a.fill(10, 28, 0, 11, 29, 0, Blocks.WATER);
					a.set(11, 30, 0, Blocks.AIR);
					teleport(bot, a, 11, 29, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(0, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("挖出来了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				new Scenario("W61", "斜向上的水下隧道（玩家报告）：气是满的，顺着游上去，不说一口气到不了", 3 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i <= 10; i++) {
						a.fill(10 + i, 30 + i, 0, 10 + i, Math.min(40, 32 + i), 0, Blocks.WATER);
					}
					teleport(bot, a, 10, 30, 0);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.logHas("一口气到不了") || c.logHas("该换气了") ? Scenario.Outcome.fail("气是满的，却被叫去换气")
						: c.bot().position().distanceTo(c.arena().at(0, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("游上来了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null)
		);
	}

	/** AF10: what the map says is left, and what the search finds, with no air anywhere, then with some past the window's edge. */
	private static Scenario.Outcome airPastTheEdge(Scenario.Context c) {
		BotPlayer bot = c.bot();
		BlockPos target = c.arena().at(36, 22, 0);
		StringBuilder said = new StringBuilder();
		boolean ok = true;
		for (boolean open : new boolean[] {false, true}) {
			if (open) {
				c.arena().fill(45, 24, 0, 46, 26, 0, Blocks.AIR);
			}
			var search = new LocalPathfinder(c.arena().level, bot.getInventory(), Mode.NORMAL, Mode.spareHealth(bot.getHealth()),
					bot.blockPosition(), bot.getY(), (w, p, floor) -> p.equals(target), target, false, new LocalPathfinder.Limits(40, 8, 8, 40_000),
					com.vale.helperbot.path.Avoided.NONE, com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot)),
					LocalPathfinder.NO_ROUTE);
			while (!search.step(50_000_000L)) {
				// on this thread, to the end
			}
			double left = search.startEstimate();
			boolean there = search.result().reachesGoal(), says = left < 1e6; // (over that: the map's "no way there")
			said.append(open ? "；窗口外有气室：" : "没有空气：").append(says ? String.format("估计 %.0f", left) : "估计说去不了").append(there ? "，找到路" : "，没找到路")
					.append("，看了 ").append(search.nodes()).append(" 格");
			ok &= there == open && says == open;
		}
		return ok ? Scenario.Outcome.pass(said.toString()) : Scenario.Outcome.fail(said.toString());
	}

	/** RC: a dry cell in bedrock, {@code roof} over it, five blocks of water on that, a dry ledge beside the top, the player on it. */
	private static void underTheSea(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, net.minecraft.world.level.block.Block roof) {
		a.fill(-3, 14, -3, 9, 36, 3, Blocks.BEDROCK);
		a.fill(0, 20, 0, 2, 21, 0, Blocks.AIR);
		a.set(2, 22, 0, roof);
		a.fill(2, 23, 0, 2, 27, 0, Blocks.WATER);
		a.fill(2, 28, 0, 5, 31, 0, Blocks.AIR);
		teleport(bot, a, 0, 20, 0);
		me.teleportTo(a.level, a.origin.getX() + 5.5, 28, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
		give(bot, Items.BREAD, 16);
	}

	/** RC: got to {@code end} on time ({@link SceneKit#timeSteps}, the steps that dig), unhurt, having dug {@code digs} steps at least. */
	private static Scenario.Check dugOnTime(int x, int y, int digs) {
		return c -> {
			if (!c.ended()) {
				return null;
			}
			long dug = MT1_KINDS.stream().filter(k -> k.contains("挖")).count();
			String what = MT1_KINDS.size() + " 步，挖了 " + dug + " 步，血 " + Math.round(c.bot().getHealth());
			return c.bot().position().distanceTo(c.arena().at(x, y, 0).getBottomCenter()) > 3.5 ? Scenario.Outcome.fail("没走到：" + what)
					: !MT1_OFF.isEmpty() ? Scenario.Outcome.fail("和计划差 1 刻以上" + MT1_OFF)
					: dug < digs || c.bot().getHealth() < 20 ? Scenario.Outcome.fail(what) : Scenario.Outcome.pass(what);
		};
	}

	/** WB10, WB11: at the bottom of a pool with a bedrock roof, the air beside it, along the bottom and up a shaft. */
	private static void inRoofedPool(Arena a, BotPlayer bot) {
		a.fill(-3, 17, -4, 16, 34, 4, Blocks.BEDROCK);
		a.fill(0, 20, -2, 6, 30, 2, Blocks.WATER); // the pool, no air over it
		a.fill(7, 20, 0, 12, 21, 0, Blocks.WATER); // a way along the bottom
		a.fill(13, 20, 0, 13, 30, 0, Blocks.WATER); // and up a shaft
		a.fill(13, 31, 0, 13, 33, 0, Blocks.AIR); // to air
		teleport(bot, a, 2, 20, 0);
		hungry(bot, 12, 6); // health at 12: the breath is the air alone (see Air#budget)
		// Water breathing till the check lowers the air (see #needsAirNow): otherwise, settling under water, it goes for
		// air on its own before the check has set things up, and the scene tests something else.
		bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WATER_BREATHING, 20 * 600));
	}

	/** Its air just under where the breathing layer goes for it (see Air#enough), the way to air well within it. */
	private static void needsAirNow(BotPlayer b) {
		b.removeEffect(net.minecraft.world.effect.MobEffects.WATER_BREATHING);
		int spare = com.vale.helperbot.path.Air.budget(b) - b.getAirSupply();
		b.setAirSupply((int) (com.vale.helperbot.path.Air.reserve(b.movement().escapeTicks()) - 5 - spare));
	}

	/** WB10's stage: 0 to borrow the movement, 1 waiting for its route, 2 the air lowered. */
	private static final int[] WB10 = {0};
	private static final int[] WB11 = {0, 0};
	/** WB12: shut in there. */
	private static BlockPos wb12In;

	/** WB12: a search from {@code from} to {@code to} in a window so far round and up and down. */
	private static com.vale.helperbot.path.PathJob wb12Search(BotPlayer b, BlockPos from, BlockPos to, int across, int upDown) {
		LocalPathfinder.Limits limits = new LocalPathfinder.Limits(across, upDown, upDown, 1_000_000);
		return new com.vale.helperbot.path.PathJob(new LocalPathfinder(com.vale.helperbot.path.Snapshot.around(b.level(), from, limits, false),
				com.vale.helperbot.game.Digging.copyBag(b), Mode.NORMAL, 3, from, from.getY(), (w, p, floor) -> p.equals(to), to, false, limits,
				com.vale.helperbot.path.Avoided.NONE, com.vale.helperbot.path.Air.profile(b, false, 0, 0), LocalPathfinder.NO_ROUTE, true, null, false), false);
	}

	private static void pause(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
	private static com.vale.helperbot.path.PathJob wb11Slow;
	/** Ticks SW2 saw it standing up again on the way. */
	private static final int[] POSE_FLIPS = {0};
	/** W72: the player it goes in to. */
	private static final net.minecraft.server.level.ServerPlayer[] W72_ME = new net.minecraft.server.level.ServerPlayer[1];
	private static final net.minecraft.world.phys.Vec3[] SW2_AT = {null};
	private static final int[] SW2_RUN = {0};
	/** The squid WB2 sends down the shaft. */
	private static final net.minecraft.world.entity.Entity[] SQUID = {null};

	/**
	 * AF11-AF13: under water with nothing to do, its breath running low, the air further off than the search windows go by themselves:
	 * its head out again by a way it planned, not by the last resort.
	 */
	private static Scenario comesUp(String id, String title, int y, int air, java.util.function.BiConsumer<Arena, BotPlayer> water) {
		return new Scenario(id, title, MINUTE, (a, bot, me) -> {
			water.accept(a, bot);
			teleport(bot, a, 0, y, 0);
			give(bot, Items.BREAD, 16);
			bot.setAirSupply(air);
			return null;
		}, c -> {
			return c.logHas("水下也挖") ? Scenario.Outcome.fail("找不到路，用了最后一招") : gotOut(c);
		});
	}

	/** Its head came out and it had its breath, whichever way (dead, the scene ends by itself). */
	private static Scenario.Outcome gotOut(Scenario.Context c) {
		return c.logHas("换好气了") ? Scenario.Outcome.pass("换到气了，第 " + c.ticks() + " 刻，血 " + (int) c.bot().getHealth()) : null;
	}

	/**
	 * AF1-AF8: a flooded cave under bedrock, in by a stone to dig out at one end, a squid that doesn't move 20 blocks along: there
	 * and back is within a breath. The whole of it moved along by {@code along} blocks: it's the same dive wherever the world's grid falls.
	 */
	private static Scenario airHole(String id, int along) {
		return new Scenario(id, "封顶的水洞，从一头的洞口挖进去，鱿鱼在横着 20 格外，一口气够来回：要打到（整个挪 " + along + " 格：以前换气表看不看得到洞口，全凭它落在格子的哪儿）", 3 * MINUTE, (a, bot, me) -> {
			a.fill(2, 26, -4, 60, 40, 4, Blocks.BEDROCK);
			a.fill(3 + along, 33, -1, 38 + along, 35, 1, Blocks.WATER);
			a.fill(4 + along, 36, 0, 4 + along, 40, 0, Blocks.STONE);
			a.spawn(EntityType.SQUID, 24 + along, 34, 0).setNoAi(true);
			teleport(bot, a, along, Arena.SURFACE, 0);
			give(bot, Items.DIAMOND_PICKAXE, 1);
			give(bot, Items.IRON_SWORD, 1);
			give(bot, Items.BREAD, 16);
			return new AcquireTask(me, Items.INK_SAC, 1, Mode.NORMAL);
		}, c -> {
			int breaths = c.logCount("该换气了");
			return c.bot().getInventory().countItem(Items.INK_SAC) > 0 ? Scenario.Outcome.pass("拿到了，中途换气 " + breaths + " 次")
					: c.logHas("这一单不再打它") || c.ended() ? Scenario.Outcome.fail("说到不了，中途换气 " + breaths + " 次")
					: breaths >= 6 ? Scenario.Outcome.fail("来回换气 6 次了") : null;
		});
	}
}
