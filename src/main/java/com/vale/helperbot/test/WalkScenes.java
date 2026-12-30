package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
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
 * Getting there on foot: up out of a pit, down a cliff, over a ravine, through a cellar, a long way off. Where the way there is what
 * may not be found, it's {@link NoWayScenes}; in water, {@link SwimScenes}.
 */
final class WalkScenes {
	private WalkScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("S1", "跨过沟走到你身边", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 20, -6, 13, 40, 6, Blocks.AIR); // a ravine 4 wide, 20 deep
					me.teleportTo(a.level, a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(25, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("到了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				// The same ravine in the other two modes (S1 is normal): safe must not jump down, it
				// bridges or goes round; aggressive may do what it likes. Both must get there.
				ravine("S1s", "安全模式：跨过沟走到你身边", Mode.SAFE),
				ravine("S1a", "激进模式：跨过沟走到你身边", Mode.AGGRESSIVE),

				new Scenario("H5", "关在有屋顶的房子里，背后墙上有个 2×2 的洞，要去 400 格外：从洞走出去，不往房顶上搭（玩家报告）", MINUTE, (a, bot, me) -> {
					a.fill(-3, Arena.SURFACE, -3, 3, Arena.SURFACE + 3, 3, Blocks.COBBLESTONE);
					a.fill(-2, Arena.SURFACE, -2, 2, Arena.SURFACE + 2, 2, Blocks.AIR);
					a.fill(-3, Arena.SURFACE, 0, -3, Arena.SURFACE + 1, 1, Blocks.AIR); // the hole, on the far side from where it goes
					a.set(1, Arena.SURFACE, 2, Blocks.WHITE_BED);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 17);
					BlockPos far = a.at(400, Arena.SURFACE, 0);
					return farTrip(far, Mode.AGGRESSIVE);
				}, c -> {
					BlockPos p = c.bot().blockPosition(), o = c.arena().at(0, Arena.SURFACE, 0);
					if (p.getY() >= o.getY() + 3) {
						return Scenario.Outcome.fail("往上搭到了房顶（y=" + p.getY() + "）");
					}
					return Math.abs(p.getX() - o.getX()) > 4 || Math.abs(p.getZ() - o.getZ()) > 4
							? Scenario.Outcome.pass("从墙上的洞走出去了") : null;
				}),

				pit("ST3", "在 1×1、2 格深的坑底要做铁镐（要放工作台），手里有圆石（玩家报告）", Blocks.DIRT, 8),

				new Scenario("ST12", "坑底有一头不动的牛和机器人站在同一格，只能垫方块爬出去：被挡住几次后换旁边一格垫，不在原地一直蹦（玩家报告：玩家和它重叠时一直跳）", MINUTE, (a, bot, me) -> {
					// A 2×1 pit, 4 deep, in bedrock: no way out but up, from either cell.
					a.fill(-3, Arena.SURFACE - 5, -3, 4, Arena.SURFACE - 1, 3, Blocks.BEDROCK);
					a.fill(0, Arena.SURFACE - 4, 0, 1, Arena.SURFACE - 1, 0, Blocks.AIR);
					teleport(bot, a, 0, Arena.SURFACE - 4, 0);
					var cow = a.spawn(EntityType.COW, 0, Arena.SURFACE - 4, 0);
					cow.setNoAi(true);
					give(bot, Items.COBBLESTONE, 16);
					give(bot, Items.BREAD, 16);
					return farTrip(new BlockPos(a.origin.getX() + 30, Arena.SURFACE, a.origin.getZ()), Mode.NORMAL);
				}, c -> {
					int blocked = c.logCount("有人或生物挡在那里");
					if (c.bot().getBlockY() >= Arena.SURFACE) {
						return Scenario.Outcome.pass("爬出来了，被挡了 " + blocked + " 次");
					}
					if (blocked > 9) {
						return Scenario.Outcome.fail("被挡了 " + blocked + " 次还在原地垫");
					}
					return c.ended() ? Scenario.Outcome.fail("没爬出来就结束了，被挡了 " + blocked + " 次") : null;
				}),

				new Scenario("LD1", "去东边 40 格，正前方地面上有一口 11 格深的梯子井（井口就是一格梯子）：绕过去，不从井口走过去掉下去（玩家报告：试炼大厅里从长梯子顶上掉下去摔死）", MINUTE, (a, bot, me) -> {
					// Ladders from y=30 up to the surface's own layer, on the north wall of the shaft.
					var ladder = Blocks.LADDER.defaultBlockState().setValue(net.minecraft.world.level.block.LadderBlock.FACING, net.minecraft.core.Direction.SOUTH);
					for (int y = Arena.SURFACE - 11; y <= Arena.SURFACE - 1; y++) {
						a.set(5, y, -1, Blocks.STONE);
						a.set(5, y, 0, ladder);
					}
					a.set(5, Arena.SURFACE - 12, 0, Blocks.STONE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					MAX_Y[0] = Integer.MAX_VALUE;
					// (Arrived within 16 of it: past the shaft, whichever way.)
					return farTrip(new BlockPos(a.origin.getX() + 40, Arena.SURFACE, a.origin.getZ()), Mode.NORMAL);
				}, c -> {
					MAX_Y[0] = Math.min(MAX_Y[0], c.bot().getBlockY()); // here: the lowest it got
					if (MAX_Y[0] < Arena.SURFACE - 1) {
						return Scenario.Outcome.fail("掉进梯子井了（最低到 y=" + MAX_Y[0] + "，血 " + c.bot().getHealth() + "）");
					}
					if (c.ended()) {
						return c.bot().getBlockX() >= c.arena().origin.getX() + 20 ? Scenario.Outcome.pass("走过去了，没掉进井里") : Scenario.Outcome.fail("没走过去");
					}
					return null;
				}),

				new Scenario("ST13", "去东边 30 格，黑曜石墙上只有一列泥土能挖穿，可这列泥土一挖掉就长回来：这一步超时后换别的走法（垫方块翻过去或绕过去），不一直挖同一格", 3 * MINUTE, (a, bot, me) -> {
					// Obsidian is far slower than going over or round; the dirt is the cheap way through,
					// and never opens (the check puts it back), so the step into it times out.
					a.fill(5, Arena.SURFACE, -15, 5, Arena.SURFACE + 2, 15, Blocks.OBSIDIAN);
					a.fill(5, Arena.SURFACE, 0, 5, Arena.SURFACE + 2, 0, Blocks.DIRT);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.COBBLESTONE, 16);
					give(bot, Items.BREAD, 16);
					return farTrip(new BlockPos(a.origin.getX() + 30, Arena.SURFACE, a.origin.getZ()), Mode.NORMAL);
				}, c -> {
					for (int y = Arena.SURFACE; y <= Arena.SURFACE + 2; y++) {
						if (c.bot().level().getBlockState(c.arena().at(5, y, 0)).isAir()) {
							c.arena().set(5, y, 0, Blocks.DIRT);
						}
					}
					int slow = c.logCount("这一步比预计慢太多") + c.logCount("连续失败");
					if (c.bot().getBlockX() > c.arena().origin.getX() + 5) {
						return Scenario.Outcome.pass("过了墙，挖不开的步骤放弃了 " + slow + " 次");
					}
					if (slow > 6) {
						return Scenario.Outcome.fail("放弃了 " + slow + " 次还在挖同一列");
					}
					return c.ended() ? Scenario.Outcome.fail("没过墙就结束了，放弃了 " + slow + " 次") : null;
				}),

				new Scenario("ST11", "同 ST3，但机器人悬在坑底上方 0.0093 格（玩家报告：进游戏时就停在这个高度）", MINUTE, (a, bot, me) -> {
					a.fill(-3, Arena.SURFACE - 3, -3, 3, Arena.SURFACE - 1, 3, Blocks.STONE);
					a.fill(0, Arena.SURFACE - 2, 0, 0, Arena.SURFACE - 1, 0, Blocks.AIR);
					teleport(bot, a, 0, Arena.SURFACE - 2, 0);
					bot.setPos(bot.getX(), bot.getY() + 0.0093, bot.getZ());
					give(bot, Items.COBBLESTONE, 8);
					give(bot, Items.STICK, 2);
					give(bot, Items.CRAFTING_TABLE, 1);
					return new AcquireTask(me, Items.STONE_AXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.STONE_AXE, 1)),

				new Scenario("NE1", "在地狱里（真实生成的地形）去东边 400 格外：不往基岩顶上爬（玩家报告：地狱里一直想上基岩顶）", 3 * MINUTE, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					BlockPos start = null;
					for (int x = 0; x < 400 && start == null; x += 8) {
						nether.getChunk(x >> 4, 0);
						for (int y = 40; y < 100 && start == null; y++) {
							BlockPos p = new BlockPos(x, y, 0);
							if (nether.getBlockState(p).isAir() && nether.getBlockState(p.above()).isAir()
									&& nether.getBlockState(p.below()).isSolidRender() && nether.getFluidState(p.below()).isEmpty()) {
								start = p;
							}
						}
					}
					if (start == null) {
						PLAN_RESULT[0] = "地狱里找不到能站的起点";
						return null;
					}
					PLAN_RESULT[0] = null;
					PLAN_RESULT[1] = start.getX() + "," + start.getY();
					bot.teleportTo(nether, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					BlockPos far = start.offset(400, 0, 0);
					return farTrip(far, Mode.NORMAL);
				}, c -> {
					if (PLAN_RESULT[0] != null) {
						return Scenario.Outcome.fail(PLAN_RESULT[0]);
					}
					if (c.bot().level().dimension() != net.minecraft.world.level.Level.NETHER) {
						return null; // not there yet
					}
					if (c.bot().getY() >= 118) {
						return Scenario.Outcome.fail("往基岩顶上爬了（y=" + (int) c.bot().getY() + "，起点 " + PLAN_RESULT[1] + "）");
					}
					int startX = Integer.parseInt(PLAN_RESULT[1].split(",")[0]);
					return c.bot().getX() - startX >= 48 ? Scenario.Outcome.pass("往东走了 48 格，现在 y=" + (int) c.bot().getY()) : null;
				}),

				pit("ST4", "同上，但手里一个能垫的方块都没有", Blocks.DIRT, 0),

				pit("ST5", "坑底是草径，要做铁镐（要放工作台）", Blocks.DIRT_PATH, 8),

				pit("ST6", "坑底是耕地，要做铁镐（要放工作台）", Blocks.FARMLAND, 8),

				pit("ST7", "坑底是泥巴，要做铁镐（要放工作台）", Blocks.MUD, 8),

				pit("ST8", "坑底是灵魂沙，要做铁镐（要放工作台）", Blocks.SOUL_SAND, 8),

				pit("ST9", "坑底是缠根泥土，要做铁镐（要放工作台）", Blocks.ROOTED_DIRT, 8),

				pit("ST10", "坑底是灰化土，要做铁镐（要放工作台）", Blocks.PODZOL, 8),

				new Scenario("V1", "矿洞里 5 格外的钻石：直接挖过去，不先上地面", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					a.set(5, 0, 0, Blocks.DIAMOND_ORE);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					MAX_Y[0] = Integer.MIN_VALUE;
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, c -> {
					MAX_Y[0] = Math.max(MAX_Y[0], c.bot().getBlockY());
					if (MAX_Y[0] > 10) {
						return Scenario.Outcome.fail("往上爬到了 y=" + MAX_Y[0] + "（钻石就在 5 格外）");
					}
					return c.bot().getInventory().countItem(Items.DIAMOND) >= 1 ? Scenario.Outcome.pass("直接挖过去拿到了，最高 y=" + MAX_Y[0])
							: c.ended() ? Scenario.Outcome.fail("任务结束了没拿到") : null;
				}),

				new Scenario("V2", "矿洞里（y=0）回到 300 格外的你身边：先上地面跑，不一路挖隧道", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					me.teleportTo(a.level, a.origin.getX() + 300.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					MAX_Y[0] = Integer.MIN_VALUE;
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					MAX_Y[0] = Math.max(MAX_Y[0], c.bot().getBlockY());
					int used = 999;
					for (int i = 0; i < c.bot().getInventory().getContainerSize(); i++) {
						if (c.bot().getInventory().getItem(i).is(Items.IRON_PICKAXE)) {
							used = c.bot().getInventory().getItem(i).getDamageValue();
						}
					}
					if (c.bot().position().distanceTo(c.arena().at(300, Arena.SURFACE, 0).getBottomCenter()) <= 3) {
						return MAX_Y[0] >= Arena.SURFACE - 1 && used < 200
								? Scenario.Outcome.pass("到了，上过地面，镐用了 " + used + " 点耐久")
								: Scenario.Outcome.fail("到了，但最高只到 y=" + MAX_Y[0] + "，镐用了 " + used + " 点耐久（一路挖过去的）");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了但没到（最高 y=" + MAX_Y[0] + "，镐用了 " + used + "）") : null;
				}),

				new Scenario("ST1", "地窖：三排台阶下去（每级上方 3 格空，刚够人走），从地窖走上来到你身边", 3 * MINUTE, (a, bot, me) -> {
					cellar(a);
					teleport(bot, a, 9, 34, 0);
					me.teleportTo(a.level, a.origin.getX() - 6.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(-7, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("走上来了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没上来，最后在 y=" + c.bot().getBlockY()) : null),

				new Scenario("ST1p", "地窖在保护区块里（不能挖）：顺着台阶走上来到你身边", 3 * MINUTE, (a, bot, me) -> {
					cellar(a);
					for (int x = -8; x <= 14; x += 4) {
						for (int z = -4; z <= 4; z += 4) {
							protect(a, x, z);
						}
					}
					teleport(bot, a, 9, 34, 0);
					me.teleportTo(a.level, a.origin.getX() - 6.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(-7, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("走上来了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没上来，最后在 y=" + c.bot().getBlockY()) : null),

				new Scenario("ST2", "地窖：从地面顺着台阶走下去到你身边", 3 * MINUTE, (a, bot, me) -> {
					cellar(a);
					teleport(bot, a, -6, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 9.5, 34, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(9, 34, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("走下去了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没下去") : null),

				new Scenario("H3", "从矿洞（y=0）走到地面上你身边", 4 * MINUTE, (a, bot, me) -> {
					a.fill(-2, 0, -2, 2, 2, 2, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					me.teleportTo(a.level, a.origin.getX() + 20.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(20, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("到了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				new Scenario("W23", "从悬崖顶下到底（悬崖面上有一道单层瀑布）", 4 * MINUTE, (a, bot, me) -> {
					cliffWithWaterfall(a);
					teleport(bot, a, 11, 61, 0); // on the cliff top, right above the spring
					me.teleportTo(a.level, a.origin.getX() - 6.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(-7, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("到了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				new Scenario("W24", "从悬崖底上到顶（悬崖面上有一道单层瀑布）", 4 * MINUTE, (a, bot, me) -> {
					cliffWithWaterfall(a);
					teleport(bot, a, -2, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 14.5, 61, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(14, 61, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("到了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				new Scenario("FH1", "从五级悬崖下去，每级 11 格，满血、没吃的、有镐：每一跳单看都行，连着跳就没命，血一直要剩 6 点", 3 * MINUTE,
						(a, bot, me) -> downLedges(a, bot, me, 5, 11), WalkScenes::downAlive),

				new Scenario("FH2", "同 FH1，八级，每级 7 格", 3 * MINUTE, (a, bot, me) -> downLedges(a, bot, me, 8, 7), WalkScenes::downAlive),

				new Scenario("FH3", "满血时规划好了要跳 10 格，走到半路只剩 8 点血：跳之前再看一眼，换条路下去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(3, 41, -1, 20, 90, 1, Blocks.STONE);
					a.fill(21, 41, -1, 26, 80, 1, Blocks.STONE);
					teleport(bot, a, 4, 91, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					me.setPos(a.origin.getX() + 25.5, 81, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.AGGRESSIVE);
				}, c -> {
					if (c.bot().getX() - c.arena().origin.getX() > 12 && c.bot().getY() > 90 && c.bot().getHealth() > 8) {
						c.bot().setHealth(8);
					}
					return downAlive(c);
				}),

				new Scenario("B5", "沟 10 格宽，只有 4 块方块：不走到半路搭不完，换别的路过去", 4 * MINUTE, (a, bot, me) -> {
					// It used to plan the whole bridge on any block at all, and stood out over the drop with none left.
					a.fill(8, 20, -40, 17, 40, 40, Blocks.AIR);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					give(bot, Items.COBBLESTONE, 4);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.AGGRESSIVE);
				}, c -> c.ended() ? (c.bot().getX() - c.arena().origin.getX() > 18 ? Scenario.Outcome.pass("过去了") : Scenario.Outcome.fail("没过去"))
						: null),

				new Scenario("RG3", "路上要挖的格子一次次挖不了：平原里埋着一块煤，机器人每挖路上的一格，场景就往它头上倒一格水（像规划没料到的水灌进来，总闸不让挖），下一刻收走：路上挖不了 3 次，这块记下、换下一个，不一直换地方重试（BUGS.md 2026-11-11 那条：换地方重试没有按目标计的上限）", 2 * MINUTE, (a, bot, me) -> {
					a.set(4, Arena.SURFACE - 4, 0, Blocks.COAL_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					RG3_WATER[0] = null;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> {
					BotPlayer b = c.bot();
					waterOnItsHead(c, digging -> !digging.equals(c.arena().at(4, Arena.SURFACE - 4, 0)));
					int refused = c.logCount("挖不动");
					if (refused > 3) {
						return Scenario.Outcome.fail("路上挖不了 " + refused + " 次还在换地方重试");
					}
					if (c.logHas("换下一个目标")) {
						return Scenario.Outcome.pass("路上挖不了 " + refused + " 次，记下换下一个");
					}
					return c.ended() ? Scenario.Outcome.fail("没换下一个就结束了（" + b.lastTaskStatus() + "）") : null;
				}),

				// The player's world itself: run with -Seed -8287987321081270424 (新的世界 (2)), whose Nether this
				// is, block for block as generated. From where the player found it (a fortress, by the log)
				// towards the next one, with no blocks to build with.
				new Scenario("NE5", "玩家的地狱（种子 -8287987321081270424）：从第一个要塞 -512, 51, 304 去 80, 16，身上没方块：不在悬崖边来回走", 5 * MINUTE, (a, bot, me) -> {
					if (a.level.getSeed() != PLAYER_SEED) {
						return null; // another Nether: nothing to rebuild (see the check)
					}
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					bot.teleportTo(nether, -511.5, 51.5, 304.5, Set.of(), 0, 0, true);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, 20 * 600, 4));
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return farTrip(new BlockPos(80, 38, 16), Mode.AGGRESSIVE);
				}, c -> {
					if (c.arena().level.getSeed() != PLAYER_SEED) {
						return Scenario.Outcome.pass("跳过：要用 -Seed " + PLAYER_SEED + " 跑才是玩家那个地狱");
					}
					int widest = c.logCount("±64 格，先走一段");
					BlockPos p = c.bot().blockPosition();
					double gone = Math.sqrt(Math.pow(-512 - 80, 2) + Math.pow(304 - 16, 2))
							- Math.sqrt(Math.pow(p.getX() - 80, 2) + Math.pow(p.getZ() - 16, 2));
					String seen = String.format(java.util.Locale.ROOT, "最大窗口的半截路线 %d 次，在 %s %s，朝目标走近了 %.0f 格，用了 %d 秒",
							widest, c.bot().level().dimension().identifier().getPath(), p.toShortString(), gone, c.ticks() / 20);
					if (!c.bot().isAlive()) {
						return Scenario.Outcome.fail("死了；" + seen);
					}
					if (gone > 250) {
						return Scenario.Outcome.pass("走出去了；" + seen);
					}
					if (widest >= 8 && gone < 30) {
						return Scenario.Outcome.fail("在原地来回走；" + seen);
					}
					return c.ended() ? Scenario.Outcome.pass("停下来说明了原因（" + c.bot().lastTaskStatus() + "）；" + seen) : null;
				}),

				new Scenario("W38", "去对岸，水塘绕一下就过去了：走陆地，不游泳", 2 * MINUTE, (a, bot, me) -> {
					// Swimming takes about twice as long a block as walking: real time alone keeps it on land.
					a.fill(8, 38, -3, 13, 40, 3, Blocks.WATER);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 18.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().isInWater() ? Scenario.Outcome.fail("下水了")
						: c.ended() ? Scenario.Outcome.pass("绕过去了") : null)
		);
	}

	/** S1 (a ravine 4 wide and 20 deep between the bot and you) in a given mode. */
	private static Scenario ravine(String id, String title, Mode mode) {
		return new Scenario(id, title, 2 * MINUTE, (a, bot, me) -> {
			a.fill(10, 20, -6, 13, 40, 6, Blocks.AIR);
			me.teleportTo(a.level, a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
			give(bot, Items.COBBLESTONE, 32);
			give(bot, Items.BREAD, 16);
			return new ComeTask(me, mode);
		}, c -> c.bot().position().distanceTo(c.arena().at(25, Arena.SURFACE, 0).getBottomCenter()) <= 3
				? Scenario.Outcome.pass("到了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null);
	}

	/**
	 * A cellar: three stone stairs side by side going down seven steps (x 0..6, rising westwards)
	 * into a room (x 7..11, floor y=34, 3 high), all in solid stone: deeper down each step has 3
	 * blocks of air above it, just what a player needs to walk up (2 isn't: the head hits the
	 * ceiling of the step it's leaving). No doors, no tight spots.
	 */
	private static void cellar(Arena a) {
		a.fill(-1, 30, -3, 13, Arena.SURFACE - 1, 3, Blocks.STONE);
		a.fill(7, 34, -2, 11, 36, 2, Blocks.AIR);
		var stair = Blocks.STONE_STAIRS.defaultBlockState()
				.setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.WEST);
		for (int k = 0; k <= 6; k++) {
			int y = Arena.SURFACE - 1 - k;
			for (int z = -1; z <= 1; z++) {
				a.set(k, y, z, stair);
				a.set(k, y + 1, z, Blocks.AIR);
				a.set(k, y + 2, z, Blocks.AIR);
				a.set(k, y + 3, z, Blocks.AIR);
			}
		}
		// Step off the last stair into the room.
		a.fill(7, 34, -1, 7, 36, 1, Blocks.AIR);
	}

	/** The seed of the player's world 新的世界 (2), whose Nether NE5 walks (2026-11-09 log). */
	private static final long PLAYER_SEED = -8287987321081270424L;

	/** At the bottom of a pit one wide and two deep, over {@code floor}: an iron pickaxe to make, so a crafting table to lay. */
	private static Scenario pit(String id, String title, net.minecraft.world.level.block.Block floor, int cobblestone) {
		return new Scenario(id, title, MINUTE, (a, bot, me) -> {
			a.fill(-3, Arena.SURFACE - 3, -3, 3, Arena.SURFACE - 1, 3, Blocks.DIRT);
			a.fill(0, Arena.SURFACE - 2, 0, 0, Arena.SURFACE - 1, 0, Blocks.AIR);
			a.set(0, Arena.SURFACE - 3, 0, floor);
			teleport(bot, a, 0, Arena.SURFACE - 2, 0);
			give(bot, Items.IRON_INGOT, 3);
			give(bot, Items.STICK, 2);
			give(bot, Items.CRAFTING_TABLE, 1);
			if (cobblestone > 0) {
				give(bot, Items.COBBLESTONE, cobblestone);
			}
			return new AcquireTask(me, Items.IRON_PICKAXE, 1, Mode.AGGRESSIVE);
		}, Scenario.has(Items.IRON_PICKAXE, 1));
	}

	/** FH1, FH2: the top of a cliff that goes down in ledges, each {@code high} lower and four across; the player's off its foot. */
	private static com.vale.helperbot.bot.BotTask downLedges(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, int ledges, int high) {
		for (int i = 0; i < ledges; i++) {
			a.fill(3 + 4 * i, Arena.SURFACE, -3, 6 + 4 * i, Arena.SURFACE - 1 + high * (ledges - i), 3, Blocks.STONE);
		}
		teleport(bot, a, 4, Arena.SURFACE + high * ledges, 0);
		give(bot, Items.IRON_PICKAXE, 1);
		me.setPos(a.origin.getX() + 4 * ledges + 12.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
		return new ComeTask(me, Mode.AGGRESSIVE);
	}

	/** The FH scenes: down at the player's, never under the health it keeps. */
	private static Scenario.Outcome downAlive(Scenario.Context c) {
		float health = c.bot().getHealth();
		if (health < com.vale.helperbot.rules.Conduct.Drops.KEEP_HEALTH) {
			return Scenario.Outcome.fail("摔得只剩 " + health + " 点血");
		}
		return !c.ended() ? null : c.logHas("找不到路") ? Scenario.Outcome.fail("没下来") : Scenario.Outcome.pass("下来了，剩 " + health + " 点血");
	}
}
