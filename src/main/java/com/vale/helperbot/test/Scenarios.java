package com.vale.helperbot.test;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.knowledge.CraftPlanner;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import com.vale.helperbot.task.ComeTask;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The test scenes. Each builds its own little world on the superflat plains (see {@link Arena}:
 * surface at y=41, solid stone below y=37) and checks one thing the bot got wrong before, or one
 * basic thing it must keep doing right. Ids follow docs/REGRESSION_TESTS.md; "H" ones are new
 * (height). Add a scene here whenever a bug is fixed, so it stays fixed.
 */
public final class Scenarios {
	private Scenarios() {
	}

	private static final int MINUTE = 20 * 60;

	public static List<Scenario> all() {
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

				new Scenario("S1", "跨过沟走到你身边", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 20, -6, 13, 40, 6, Blocks.AIR); // a ravine 4 wide, 20 deep
					me.teleportTo(a.level, a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().position().distanceTo(c.arena().at(25, Arena.SURFACE, 0).getBottomCenter()) <= 3
						? Scenario.Outcome.pass("到了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				// The same ravine in the other two modes (S1 is normal): safe must not jump down, it
				// bridges or goes round; aggressive may do what it likes. Both must get there.
				// 2026-11-30 (S1s now and then out of time): a dirt block mined by the ravine rolled in, and the
				// bot went after it, digging down bare-handed, with dirt all round it on the surface.
				new Scenario("DF1", "要 4 块泥土，没工具（安全模式），站在一块石头台子上，草地在几格外：去捡的那块泥土落进台子上 21 格深的竖井，去捡它要徒手挖石头下去：不追下去，去挖草地", 150 * 20, (a, bot, me) -> {
					a.fill(-1, 37, -4, 7, 40, 4, Blocks.STONE); // a stone platform, the grass beyond it
					a.fill(3, 20, 0, 3, 40, 0, Blocks.AIR); // a shaft in it, 1 by 1, 21 deep
					a.set(3, 40, 0, Blocks.GLASS); // a lid for now, the dirt lying on it: taken away once the bot is after it
					DF1_LID[0] = a.at(3, 40, 0);
					var dirt = new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() + 3.5, 41.1, a.origin.getZ() + 0.5,
							new ItemStack(Items.DIRT), 0, 0, 0);
					a.level.addFreshEntity(dirt);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DIRT, 4, Mode.SAFE);
				}, c -> {
					if (DF1_LID[0] != null && c.logHas("去捡地上的")) {
						// It's after the dirt: now it falls down the shaft, as one rolling off the edge did.
						c.arena().level.setBlock(DF1_LID[0], Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_ALL);
						DF1_LID[0] = null;
					}
					BlockPos at = c.bot().blockPosition();
					if (at.getX() - c.arena().origin.getX() >= -1 && at.getY() <= 39) {
						return Scenario.Outcome.fail("追着井里的泥土往石头台子里挖，到了 " + at.toShortString());
					}
					return c.count(Items.DIRT) >= 4 ? Scenario.Outcome.pass("拿到 4 块，没往台子里挖")
							: c.ended() ? Scenario.Outcome.fail("任务结束了，只有 " + c.count(Items.DIRT) + " 块") : null;
				}),

				ravine("S1s", "安全模式：跨过沟走到你身边", Mode.SAFE),
				ravine("S1a", "激进模式：跨过沟走到你身边", Mode.AGGRESSIVE),

				new Scenario("C35s", "安全模式：空背包做石镐", 10 * MINUTE, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.tree(5, -8, 6);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.STONE_PICKAXE, 1, Mode.SAFE);
				}, Scenario.has(Items.STONE_PICKAXE, 1)),

				new Scenario("C35", "空背包做石镐（木棍要用木板做）", 10 * MINUTE, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.tree(5, -8, 6);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.STONE_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.STONE_PICKAXE, 1, c -> !c.logHas("采集 Stick") && !c.logHas("采集 木棍"),
						"计划里出现了\"采集木棍\"（去挖树叶）")),

				new Scenario("C41", "空背包做石镐，第一次规划时间不够（像真实世界里开服后第一次看周围很慢）：超时不算想不出来，再想一次接着做，不开局就放弃（实测发现：三个世界里烤海带都在第 2 刻放弃）", 10 * MINUTE, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					give(bot, Items.BREAD, 16);
					com.vale.helperbot.knowledge.CraftPlanner.nextPlanLimitNanos = 1_000_000; // the first plan: 1 ms
					return new AcquireTask(me, Items.STONE_PICKAXE, 1, Mode.NORMAL);
				}, c -> {
					if (c.logHas("规划超时（物品链太复杂）")) {
						return Scenario.Outcome.fail("第一次规划超时就放弃了");
					}
					if (!c.logHas("规划超时（")) {
						return c.ended() ? Scenario.Outcome.fail("第一次规划没超时，这个场景没测到（" + c.bot().lastTaskStatus() + "）") : null;
					}
					return Scenario.has(Items.STONE_PICKAXE, 1).check(c);
				}),

				new Scenario("C36", "空背包规划钻石镐（只规划，看快不快、对不对）", 20, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.fill(3, 30, -3, 4, 31, -2, Blocks.IRON_ORE);
					a.fill(-3, 32, 3, -2, 33, 4, Blocks.COAL_ORE);
					a.fill(0, -40, 0, 1, -40, 1, Blocks.DIAMOND_ORE);
					give(bot, Items.BREAD, 16);
					CraftPlanner planner = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>());
					long start = System.nanoTime();
					CraftPlanner.Plan plan = planner.plan(Items.DIAMOND_PICKAXE, 1, CraftPlanner.counts(bot.getInventory()));
					long ms = (System.nanoTime() - start) / 1_000_000;
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: ms > 500 ? "太慢：" + ms + " 毫秒，" + planner.stats()
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Gather g && g.item() == Items.DIAMOND)
							? "计划里没有挖钻石"
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt)
							? "计划里要打怪（例如打僵尸掉铁锭，一个要打约 30 只）：" + plan.actions().stream()
									.filter(x -> x instanceof CraftPlanner.Hunt).toList() : null;
					PLAN_RESULT[1] = ms + " 毫秒，" + (plan.possible() ? plan.actions().size() : 0) + " 步";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C38", "空背包要 1 个红石粉：挖红石矿，不去等女巫（女巫只占怪物刷新的 1%）（只规划）", 20, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.fill(3, 30, -3, 4, 31, -2, Blocks.IRON_ORE);
					a.fill(-3, 32, 3, -2, 33, 4, Blocks.COAL_ORE);
					a.fill(-4, 20, 4, -3, 20, 5, Blocks.REDSTONE_ORE);
					give(bot, Items.BREAD, 16);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>())
							.plan(Items.REDSTONE, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt)
							? "计划里要打怪：" + plan.actions().stream().filter(x -> x instanceof CraftPlanner.Hunt).toList()
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Gather g && g.item() == Items.REDSTONE)
							? "计划里没有挖红石" : null;
					PLAN_RESULT[1] = (plan.possible() ? plan.actions().size() : 0) + " 步，预计 " + (int) (plan.ticks() / 20) + " 秒";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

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

				new Scenario("NE2", "在地狱里要岩浆膏：打岩浆怪，不去找史莱姆（玩家报告：地狱里用的是主世界的刷怪表）（只规划）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					// The Overworld's lists first, as on a server that asked there before.
					com.vale.helperbot.game.MobDrops.spawnBiomes(a.level, EntityType.SLIME);
					bot.teleportTo(nether, 0.5, 100, 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(nether, bot, bot.getInventory(), new HashSet<>(), Mode.NORMAL)
							.plan(Items.MAGMA_CREAM, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt h && h.sources().containsKey(EntityType.SLIME))
							? "要去找史莱姆：" + plan.actions()
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Hunt h && h.sources().containsKey(EntityType.MAGMA_CUBE))
							? "计划里没有打岩浆怪：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("打岩浆怪") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("NE3", "在末地要皮革：不打牛（末地没有牛，刷怪表按维度分开）（只规划）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel end = a.level.getServer().getLevel(net.minecraft.world.level.Level.END);
					com.vale.helperbot.game.MobDrops.spawnBiomes(a.level, EntityType.COW);
					bot.teleportTo(end, 100.5, 50, 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(end, bot, bot.getInventory(), new HashSet<>(), Mode.NORMAL)
							.plan(Items.LEATHER, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = plan.possible() && plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt h && h.sources().containsKey(EntityType.COW))
							? "在末地要去打牛：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("不打牛") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("HU1", "地上有块牛肉被封在基岩盒里（到不了），旁边有能打的牛：去打牛，不把牛都当成到不了（玩家报告：地狱里岩浆膏捡不到后，岩浆怪全被判到不了）", 4 * MINUTE, (a, bot, me) -> {
					a.fill(4, Arena.SURFACE, -2, 8, Arena.SURFACE + 4, 2, Blocks.BEDROCK);
					a.fill(5, Arena.SURFACE + 1, -1, 7, Arena.SURFACE + 3, 1, Blocks.AIR);
					BlockPos in = a.at(6, Arena.SURFACE + 1, 0);
					net.minecraft.world.entity.item.ItemEntity beef = new net.minecraft.world.entity.item.ItemEntity(a.level,
							in.getX() + 0.5, in.getY(), in.getZ() + 0.5, new net.minecraft.world.item.ItemStack(Items.BEEF));
					beef.setUnlimitedLifetime();
					a.level.addFreshEntity(beef);
					for (int i = 0; i < 3; i++) {
						a.spawn(EntityType.COW, -10, Arena.SURFACE, -2 + 2 * i);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 8);
					give(bot, Items.COBBLESTONE, 64); // as in the report: with a full stock of blocks, the search proves the drop out of reach
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.BEEF) >= 1) {
						return Scenario.Outcome.pass("打牛拿到了");
					}
					return c.log().contains("等了很久也没刷出") ? Scenario.Outcome.fail("把牛都当成到不了，原地等刷怪") : null;
				}),

				new Scenario("DR1", "一块橡木原木掉在 4 格高的石柱顶上，上面压着一块石头（柱顶站不了）：在旁边垫方块上去捡，不判到不了（玩家报告：砍完树，原木挂在树上，搜了一分多钟说找不到路）", 2 * MINUTE, (a, bot, me) -> {
					// Every spot it could pick it up from is in the air beside the pillar: only standing on
					// blocks it lays first. The cap keeps it off the top (one block of room there).
					a.fill(5, Arena.SURFACE, 0, 5, Arena.SURFACE + 3, 0, Blocks.STONE);
					a.set(5, Arena.SURFACE + 5, 0, Blocks.STONE);
					BlockPos on = a.at(5, Arena.SURFACE + 4, 0);
					net.minecraft.world.entity.item.ItemEntity log = new net.minecraft.world.entity.item.ItemEntity(a.level,
							on.getX() + 0.5, on.getY(), on.getZ() + 0.5, new net.minecraft.world.item.ItemStack(Items.OAK_LOG));
					log.setUnlimitedLifetime();
					log.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
					a.level.addFreshEntity(log);
					// A log block further off, as there was when it was found: gathering didn't look at what
					// lay on the ground with no block around at all (DR2).
					a.set(-25, Arena.SURFACE, 0, Blocks.OAK_LOG);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 16);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, c -> {
					if (c.logHas("那里的路找不到")) {
						return Scenario.Outcome.fail("说到不了，不去捡");
					}
					return c.count(Items.OAK_LOG) >= 1 ? Scenario.Outcome.pass("垫上去捡到了")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没捡到") : null;
				}),

				new Scenario("DR2", "附近一块橡木方块都没有，地上 6 格外躺着 2 块橡木原木：要 2 个，去捡，不跑去远处找树", MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 2; i++) {
						BlockPos at = a.at(6, Arena.SURFACE, i);
						net.minecraft.world.entity.item.ItemEntity log = new net.minecraft.world.entity.item.ItemEntity(a.level,
								at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new net.minecraft.world.item.ItemStack(Items.OAK_LOG));
						log.setUnlimitedLifetime();
						log.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
						a.level.addFreshEntity(log);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.OAK_LOG, 2, Mode.NORMAL);
				}, c -> {
					if (c.logHas("，到方圆 ")) {
						return Scenario.Outcome.fail("没看地上的，去远处找树了");
					}
					return c.count(Items.OAK_LOG) >= 2 ? Scenario.Outcome.pass("捡到了")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没捡到") : null;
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
				}, Scenarios::airPastTheEdge),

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

				// "Surely no way there" only where nothing it hasn't seen may lead round (2026-12-27).
				new Scenario("LP16", "20 格外的你，中间一堵基岩墙，左右各 60 格：绕得过去，不能只看框外 32 格就说到不了", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 0, -60, 10, 80, 60, Blocks.BEDROCK);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 20.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.logHas("我过不去") || c.ended() && c.bot().getX() < c.arena().at(12, 41, 0).getX() ? Scenario.Outcome.fail("说到不了")
						: c.ended() ? Scenario.Outcome.pass("绕过去了") : null),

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
				}, Scenarios::lavaHeldBack),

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

				new Scenario("HU2", "唯一一只蜘蛛关在海底基岩封死的干洞里（玩家报告：打猎失败重来后，又锁回这只到不了的蜘蛛）：判过到不了就这一单不再锁它", 20 * MINUTE, (a, bot, me) -> {
					a.fill(4, Arena.SURFACE - 12, -6, 16, Arena.SURFACE - 1, 6, Blocks.WATER);
					a.fill(8, Arena.SURFACE - 10, -2, 12, Arena.SURFACE - 6, 2, Blocks.BEDROCK);
					a.fill(9, Arena.SURFACE - 9, -1, 11, Arena.SURFACE - 7, 1, Blocks.AIR);
					a.spawn(EntityType.SPIDER, 10, Arena.SURFACE - 9, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.COBBLESTONE, 64); // (none to fetch first: that has it search twice)
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.SPIDER_EYE, 1, Mode.NORMAL);
				}, c -> {
					long locks = c.log().lines().filter(l -> l.contains("盯上了 Spider")).count();
					if (locks >= 2) {
						return Scenario.Outcome.fail("又锁回了那只到不了的蜘蛛（盯上了 " + locks + " 次）");
					}
					boolean huntFailed = c.log().contains("失败（第 1 次）");
					return huntFailed && c.ticks() >= 13 * MINUTE ? Scenario.Outcome.pass("打猎重来后没再锁它（盯上了 " + locks + " 次）") : null;
				}),

				new Scenario("HU3", "附近没有发光鱿鱼（超平坦世界里没有水）：每次打猎找满 10 分钟，失败重来时重新计时，不在同一秒连报 3 次“找了 10 分钟”就放弃整单（实测发现，种子 1003）", 40 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					HU3_AT[0] = HU3_AT[1] = -1;
					return new AcquireTask(me, Items.GLOW_INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// When the first and the second search ran out: a retry searches its own 10 minutes.
					// (Its own log line, not what it says to the player, which says the same.)
					long timeUps = c.log().lines().filter(l -> l.contains("打猎没完成：找了 10 分钟")).count();
					if (timeUps >= 1 && HU3_AT[0] < 0) {
						HU3_AT[0] = c.ticks();
					}
					if (timeUps >= 2 && HU3_AT[1] < 0) {
						HU3_AT[1] = c.ticks();
						int gap = HU3_AT[1] - HU3_AT[0];
						return gap < 9 * MINUTE ? Scenario.Outcome.fail("重来以后 " + gap / 20 + " 秒就又报“找了 10 分钟”（没有重新计时）")
								: Scenario.Outcome.pass("重来以后又找了 " + gap / 1200 + " 分钟");
					}
					return c.ended() ? Scenario.Outcome.fail("没等到第二次找满（" + c.bot().lastTaskStatus() + "，找满了 " + timeUps + " 次）") : null;
				}),

				new Scenario("HU4", "45 格外、地下 27 格石头里的小水洞里有一只鱿鱼（游不进去，能挖进去）；找挖进去的路时它没了（像游走或者自己消失），同一个水洞里又来了一只：找到了路不算“到不了”，不放弃这片水、不去别处找，挖进去打（实测发现：“129 步能到”紧接着“到不了，连同它附近的这一单不打”）", 3 * MINUTE, (a, bot, me) -> {
					// Far enough that the way that digs takes the search a few ticks (it's gone meanwhile).
					a.fill(40, Arena.SURFACE - 30, -4, 48, Arena.SURFACE - 20, 4, Blocks.STONE);
					a.fill(43, Arena.SURFACE - 28, -1, 45, Arena.SURFACE - 26, 1, Blocks.WATER);
					HU4_GONE[0] = a.spawn(EntityType.SQUID, 44, Arena.SURFACE - 27, 0);
					HU4_ARENA[0] = a;
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// Gone while the way that digs is looked for: the search has just started.
					// Then another in the same water, as squid come and go: there's a way to it.
					if (HU4_GONE[0] != null && c.log().contains("查一次最近的能不能挖过去")) {
						HU4_GONE[0].discard();
						HU4_GONE[0] = null;
						HU4_ARENA[0].spawn(EntityType.SQUID, 44, Arena.SURFACE - 27, 0);
					}
					if (c.log().contains("连同它附近的")) {
						return Scenario.Outcome.fail("找到路以后当成到不了：" + c.log().lines().filter(l -> l.contains("连同它附近的")).findFirst().orElse(""));
					}
					return Scenario.has(Items.INK_SAC, 1).check(c);
				}),

				// A trip that never got going was taken for stuck only on the way to a structure: from a pocket it
				// couldn't leave, the hunt went on to the next place to explore, 410 times (soak corner-glow24, job 01).
				new Scenario("HU6", "关在石头里一个基岩小盒子里（3×3×3，没有镐也没有方块），要皮革，附近没有牛：去探索点每趟都在原地失败，第 3 次说被困住了，不一直换地方（实测：含水空洞里 22 分钟换了 410 次）", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-2, 18, -2, 2, 22, 2, Blocks.BEDROCK);
					a.fill(-1, 19, -1, 1, 21, 1, Blocks.AIR);
					teleport(bot, a, 0, 19, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.LEATHER, 1, Mode.NORMAL);
				}, c -> c.logCount("换一处") > 3 ? Scenario.Outcome.fail("一直换地方（" + c.logCount("换一处") + " 次）")
						: c.log().contains("被困在这里了") ? Scenario.Outcome.pass("说了被困住了（换了 " + c.logCount("换一处") + " 次地方）")
						: c.ended() ? Scenario.Outcome.fail("任务结束了，没说被困") : null),

				// Choosing, enough lying there was fetched whatever it took; on the way, dearer than a kill was turned down
				// (DropFetch#tooDear): it stood there minutes on end, till the item was gone (soak smooth-1222 and times-1222, job 01).
				new Scenario("HU7", "要 1 个皮革，空着手：石头盒子里正好躺着 1 个，直线很近，挖进去要十几秒；旁边有牛，打一只快得多：去打牛，不站在原地“去捡 → 太贵，先去别处 → 又去捡”（实测：为一个墨囊站了 4.8 分钟，来回 695 次）", MINUTE, (a, bot, me) -> {
					a.fill(-6, Arena.SURFACE, -2, -2, Arena.SURFACE + 4, 2, Blocks.STONE);
					a.fill(-4, Arena.SURFACE + 2, 0, -4, Arena.SURFACE + 2, 0, Blocks.AIR);
					var leather = new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() - 3.5, Arena.SURFACE + 2.1, a.origin.getZ() + 0.5,
							new ItemStack(Items.LEATHER), 0, 0, 0);
					a.level.addFreshEntity(leather);
					for (int i = 0; i < 4; i++) {
						a.spawn(EntityType.COW, 6, Arena.SURFACE, 2 * i - 3); // (a cow drops none now and then)
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.LEATHER, 1, Mode.NORMAL);
				}, c -> c.logCount("先去别处") > 3 ? Scenario.Outcome.fail("在原地来回改主意（" + c.logCount("先去别处") + " 次，第 " + c.ticks() + " 刻）")
						: Scenario.has(Items.LEATHER, 1).check(c)),

				new Scenario("HU8", "要 1 个生牛肉：东边 20 格一头不动的牛，西边 26 格地上躺着一块；两边的路按同一个速度算，打牛快一点：去打牛（以前打猎的路每格多算 1.4 刻，会去捡远的那块）", MINUTE, (a, bot, me) -> {
					a.level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() - 25.5, Arena.SURFACE + 0.1, a.origin.getZ() + 0.5,
							new ItemStack(Items.BEEF), 0, 0, 0));
					a.spawn(EntityType.COW, 20, Arena.SURFACE, 0).setNoAi(true);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.BEEF) < 1) {
						return c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null;
					}
					return c.arena().level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
							new net.minecraft.world.phys.AABB(c.arena().at(-26, Arena.SURFACE, 0)).inflate(2)).isEmpty()
							? Scenario.Outcome.fail("去捡了远的那块") : Scenario.Outcome.pass("打了牛，地上那块还在");
				}),

				new Scenario("HU5", "一片 30 格深的海（63×63，一半在地面上围起来），海底下 20 格的竖井通到一个小水洞，鱿鱼在洞里：从海面潜下去再回来一口气不够（洪水搜索也说游不到），能从岸上挖下去、从海底下面横着挖过去；全量搜索不再把整片海、每一档气都试一遍，撞到 100 万上限什么也没找到（实测 now-glow24，种子 18049787748125：九成寻路时间在这种搜索上）；找到能挖过去的路就照着走，不在原地从头再搜一遍", 6 * MINUTE, (a, bot, me) -> {
					// The sea: walled in over the ground, its bottom 15 into it; the surface at y=55.
					a.fill(8, Arena.SURFACE, -32, 72, 56, 32, Blocks.STONE);
					a.fill(9, 26, -31, 71, 55, 31, Blocks.WATER);
					a.fill(9, 56, -31, 71, 56, 31, Blocks.AIR);
					// Down from the sea bed to a cave of water (the squid's), too far down for a breath there and back.
					a.fill(40, 6, 0, 40, 25, 0, Blocks.WATER);
					a.fill(38, 2, -2, 42, 5, 2, Blocks.WATER);
					HU5_SQUID[0] = a.spawn(EntityType.GLOW_SQUID, 40, 3, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.GLOW_INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// Vanilla takes a squid far from every player now and then (see W70): taken so, another in its
					// place; killed, not.
					net.minecraft.world.entity.Entity squid = HU5_SQUID[0];
					if (squid != null && squid.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED) {
						HU5_SQUID[0] = c.arena().spawn(EntityType.GLOW_SQUID, 40, 3, 0);
					}
					if (c.log().contains("到上限也没搜到")) {
						return Scenario.Outcome.fail("搜到上限也没找到：" + c.log().lines().filter(l -> l.contains("到上限也没搜到")).findFirst().orElse(""));
					}
					// The way it found was thrown away, and the same search done over before the first step (12 runs, 10 times, 54 s).
					if (c.logHas("步能到") && c.logHas("（全量，能到终点）") && c.bot().position().distanceTo(c.arena().at(0, Arena.SURFACE, 0).getBottomCenter()) < 1) {
						return Scenario.Outcome.fail("找到了路，没走，在原地又从头搜了一遍");
					}
					return Scenario.has(Items.GLOW_INK_SAC, 1).check(c);
				}),

				new Scenario("W70", "两只鱿鱼关在附近基岩封死的水洞里（最近），另一边 55 格外、石头围住的水洞里有一只（游不进去，能挖进去，在第一次挖掘搜索的范围外）：最近的到不了，不把别处的一起放弃，挖进去打", 5 * MINUTE, (a, bot, me) -> {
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

				new Scenario("SI1", "地狱里哪些结构刷凋零骷髅：下界要塞有，猪灵堡垒没有（玩家报告：找凋零骷髅去了堡垒；两者在同一个结构组里，刷怪规则被共享了）（只查知识）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					var where = com.vale.helperbot.game.StructureIndex.spawning(nether, EntityType.WITHER_SKELETON).stream()
							.map(h -> h.unwrapKey().map(k -> k.identifier().getPath()).orElse("?")).sorted().toList();
					PLAN_RESULT[0] = !where.contains("fortress") ? "要塞里没有凋零骷髅：" + where
							: where.contains("bastion_remnant") ? "堡垒也算刷凋零骷髅：" + where : null;
					PLAN_RESULT[1] = where.toString();
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("SI2", "地狱里哪些结构有地狱疣、镶金黑石：要塞有地狱疣（代码生成，手写），镶金黑石只在堡垒，不再算到要塞头上（玩家报告：找地狱疣去了堡垒；同一结构组的方块被共享了）（只查知识）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					java.util.function.Function<net.minecraft.world.level.block.Block, List<String>> where = b ->
							com.vale.helperbot.game.StructureIndex.holding(nether, List.of(b)).stream()
									.map(h -> h.unwrapKey().map(k -> k.identifier().getPath()).orElse("?")).sorted().toList();
					var wart = where.apply(Blocks.NETHER_WART);
					var gilded = where.apply(Blocks.GILDED_BLACKSTONE);
					PLAN_RESULT[0] = !wart.contains("fortress") ? "要塞里没有地狱疣：" + wart
							: gilded.contains("fortress") ? "镶金黑石还算在要塞头上：" + gilded
							: !gilded.contains("bastion_remnant") ? "堡垒里没有镶金黑石：" + gilded : null;
					PLAN_RESULT[1] = "地狱疣 " + wart + "，镶金黑石 " + gilded;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				// 2026-11-10 player's game: "正在挖 … 这一步已 0.0 秒" for minutes, nothing in the log. It stood on
				// a dirt path (saved at y 62.9375), ore at one across, two down, two along. The plan's "within
				// reach" put the eye on the cell's bottom (3.86 off: in reach), the mining on the path's top
				// (4.63: out): "go there", "you're there", every tick.
				new Scenario("RE1", "站在土径上（脚比格子底高 15/16），铁矿在斜下方：“够得着”规划和挖用同一个眼睛高度，不原地来回，挖到（玩家报告）", MINUTE, (a, bot, me) -> {
					a.set(0, Arena.SURFACE, 0, Blocks.DIRT_PATH);
					a.set(-1, Arena.SURFACE - 2, 2, Blocks.IRON_ORE);
					// Buried (dirt over it): no line of sight to ask for, only how far.
					bot.teleportTo(a.level, a.origin.getX() + 0.5, Arena.SURFACE + 0.9375, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, Scenario.has(Items.RAW_IRON, 1)),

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

				new Scenario("SO1", "结构里有它的机会（开服时让游戏在内存里拼 100 次统计）：地狱疣在要塞里大多有，在堡垒里约四分之一（只查知识）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					var reg = nether.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
					java.util.function.Function<String, Double> odds = name -> com.vale.helperbot.game.StructureOdds.share(nether,
							reg.get(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.STRUCTURE,
									net.minecraft.resources.Identifier.withDefaultNamespace(name))).orElseThrow(), List.of(Blocks.NETHER_WART));
					double fortress = odds.apply("fortress"), bastion = odds.apply("bastion_remnant");
					PLAN_RESULT[1] = String.format(java.util.Locale.ROOT, "地狱疣：要塞 %.2f，堡垒 %.2f", fortress, bastion);
					PLAN_RESULT[0] = fortress < 0.6 ? "要塞太少" : bastion < 0.1 || bastion > 0.45 ? "堡垒不像四分之一" : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0] + "：" + PLAN_RESULT[1])),

				new Scenario("SO2", "结构表存盘：写下来读得回；文件坏了、被删了都不用（重建），再写一次又好了（只查知识）", 20, (a, bot, me) -> {
					var server = a.level.getServer();
					var path = com.vale.helperbot.game.StructureOdds.fileFor(server);
					String why = null;
					try {
						if (!com.vale.helperbot.game.StructureOdds.writeNow(server) || !com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
							why = "写下来读不回";
						} else if (java.nio.file.Files.exists(path.resolveSibling(path.getFileName() + ".tmp"))) {
							why = "临时文件没收掉";
						} else {
							String whole = java.nio.file.Files.readString(path);
							java.nio.file.Files.writeString(path, whole.substring(0, whole.length() / 2)); // cut off half way
							if (com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
								why = "写了一半的文件也拿来用了";
							} else {
								java.nio.file.Files.delete(path);
								if (com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
									why = "文件删了还说能用";
								} else if (!com.vale.helperbot.game.StructureOdds.writeNow(server) || !com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
									why = "删了以后再写，读不回";
								}
							}
						}
					} catch (java.io.IOException e) {
						why = e.toString();
					}
					PLAN_RESULT[0] = why;
					PLAN_RESULT[1] = "写、读、写一半、删掉、再写，都对";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("SO3", "资料没准备好时不接指令：/bot come 被拒绝、机器人不动；准备好以后同一条指令就接了", 20, (a, bot, me) -> {
					var commands = a.level.getServer().getCommands();
					com.vale.helperbot.game.StructureOdds.holdBackForTest(true);
					try {
						commands.performPrefixedCommand(me.createCommandSourceStack(), "bot come");
					} finally {
						com.vale.helperbot.game.StructureOdds.holdBackForTest(false);
					}
					boolean refused = bot.getTask() == null;
					commands.performPrefixedCommand(me.createCommandSourceStack(), "bot come");
					boolean taken = bot.getTask() != null;
					PLAN_RESULT[0] = !refused ? "没准备好也接了" : !taken ? "准备好了也不接" : null;
					PLAN_RESULT[1] = "没准备好时拒绝，好了以后接了";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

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

				pit("ST4", "同上，但手里一个能垫的方块都没有", Blocks.DIRT, 0),

				pit("ST5", "坑底是草径，要做铁镐（要放工作台）", Blocks.DIRT_PATH, 8),

				pit("ST6", "坑底是耕地，要做铁镐（要放工作台）", Blocks.FARMLAND, 8),

				pit("ST7", "坑底是泥巴，要做铁镐（要放工作台）", Blocks.MUD, 8),

				pit("ST8", "坑底是灵魂沙，要做铁镐（要放工作台）", Blocks.SOUL_SAND, 8),

				pit("ST9", "坑底是缠根泥土，要做铁镐（要放工作台）", Blocks.ROOTED_DIRT, 8),

				pit("ST10", "坑底是灰化土，要做铁镐（要放工作台）", Blocks.PODZOL, 8),

				new Scenario("C39", "打猎拿线失败过：还会去挖蜘蛛网（打猎失败不连带封掉采集）（只规划）", 20, (a, bot, me) -> {
					a.fill(5, Arena.SURFACE, 5, 6, Arena.SURFACE, 6, Blocks.COBWEB);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>(), java.util.Set.of(Items.STRING), Mode.AGGRESSIVE)
							.plan(Items.STRING, 2, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Gather) ? "没有去挖蜘蛛网：" + plan.actions() : null;
					PLAN_RESULT[1] = plan.possible() ? plan.actions().toString() : "";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("挖蜘蛛网") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C40", "蜘蛛在地下 30 格的洞里，蜘蛛网在地下 15 格：去挖蜘蛛网，不当蜘蛛就在手边（只规划）", 20, (a, bot, me) -> {
					a.fill(10, 10, 0, 12, 12, 2, Blocks.AIR);
					a.spawn(EntityType.SPIDER, 11, 10, 1);
					a.spawn(EntityType.SPIDER, 11, 10, 1);
					a.fill(-8, 25, 0, -7, 25, 1, Blocks.COBWEB);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>(), Mode.AGGRESSIVE)
							.plan(Items.STRING, 2, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt) ? "去打蜘蛛了：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("挖蜘蛛网") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("U1", "要 2 个去皮橡木原木，背包里有橡木原木和铁斧：放下、去皮、挖回来", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.OAK_LOG, 2);
					give(bot, Items.IRON_AXE, 1);
					return new AcquireTask(me, Items.STRIPPED_OAK_LOG, 2, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.STRIPPED_OAK_LOG) >= 2) {
						return nothingLeftAround(c, Blocks.STRIPPED_OAK_LOG, Blocks.OAK_LOG) ? Scenario.Outcome.pass("拿到了，地上没留东西")
								: Scenario.Outcome.fail("拿到了，但地上留了原木");
					}
					return null;
				}),

				new Scenario("U2", "要白桦展示架（要去皮白桦原木），背包里只有白桦原木、铁斧和工作台", 2 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BIRCH_LOG, 6);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.IRON_AXE, 1);
					return new AcquireTask(me, Items.BIRCH_SHELF, 1, Mode.NORMAL);
				}, Scenario.has(Items.BIRCH_SHELF, 1)),

				new Scenario("U3", "要 2 个白色混凝土，有粉末、水桶、铁镐：倒水、收水、挖回来，不留水", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.WHITE_CONCRETE_POWDER, 2);
					give(bot, Items.WATER_BUCKET, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					return new AcquireTask(me, Items.WHITE_CONCRETE, 2, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.WHITE_CONCRETE) >= 2) {
						if (!nothingLeftAround(c, Blocks.WATER, Blocks.WHITE_CONCRETE, Blocks.WHITE_CONCRETE_POWDER)) {
							return Scenario.Outcome.fail("拿到了，但地上留了水或方块");
						}
						return c.bot().getInventory().countItem(Items.WATER_BUCKET) >= 1 ? Scenario.Outcome.pass("拿到了，水也收回来了")
								: Scenario.Outcome.fail("拿到了，但水桶没了");
					}
					return null;
				}),

				new Scenario("U4", "要 1 个红色混凝土，只有红色粉末、空桶和铁镐，旁边有水：先装水", 2 * MINUTE, (a, bot, me) -> {
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.RED_CONCRETE_POWDER, 1);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					return new AcquireTask(me, Items.RED_CONCRETE, 1, Mode.NORMAL);
				}, Scenario.has(Items.RED_CONCRETE, 1)),

				new Scenario("U5", "要岩浆桶，旁边地上有个岩浆池：站在旁边装，不掉进去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(5, Arena.SURFACE - 2, -2, 9, Arena.SURFACE - 1, 2, Blocks.STONE);
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.LAVA);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().isOnFire() || c.bot().isInLava()) {
						return Scenario.Outcome.fail("掉进岩浆了");
					}
					return c.bot().getInventory().countItem(Items.LAVA_BUCKET) >= 1 ? Scenario.Outcome.pass("装到了，没着火") : null;
				}),

				new Scenario("U6", "要细雪桶，旁边有一片细雪：站在旁边装，不踩进去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.POWDER_SNOW);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					return new AcquireTask(me, Items.POWDER_SNOW_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().isInPowderSnow) {
						return Scenario.Outcome.fail("踩进细雪里了");
					}
					return c.bot().getInventory().countItem(Items.POWDER_SNOW_BUCKET) >= 1 ? Scenario.Outcome.pass("装到了") : null;
				}),

				new Scenario("U7", "要 2 桶牛奶，附近有一头牛，背包里有 2 个空桶", 2 * MINUTE, (a, bot, me) -> {
					a.spawn(EntityType.COW, 8, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 2);
					return new AcquireTask(me, Items.MILK_BUCKET, 2, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.MILK_BUCKET) >= 2) {
						return c.arena().level.getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class, c.bot().getBoundingBox().inflate(32)).isEmpty()
								? Scenario.Outcome.fail("拿到了，但牛被打死了") : Scenario.Outcome.pass("挤到了，牛还在");
					}
					return null;
				}),

				new Scenario("U8", "要一桶鳕鱼，水池里有鳕鱼，背包里有水桶", 3 * MINUTE, (a, bot, me) -> {
					a.fill(5, Arena.SURFACE - 3, -3, 11, Arena.SURFACE - 1, 3, Blocks.WATER);
					a.spawn(EntityType.COD, 8, Arena.SURFACE - 2, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.WATER_BUCKET, 1);
					return new AcquireTask(me, Items.COD_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.COD_BUCKET, 1)),

				new Scenario("U9", "要一张地图，背包里有空地图：拿在手上用", 20, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.MAP, 1);
					return new AcquireTask(me, Items.FILLED_MAP, 1, Mode.NORMAL);
				}, Scenario.has(Items.FILLED_MAP, 1)),

				new Scenario("U10", "要一瓶水，有玻璃瓶，旁边有水", MINUTE, (a, bot, me) -> {
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.GLASS_BOTTLE, 1);
					return new AcquireTask(me, Items.POTION, 1, Mode.NORMAL);
				}, Scenario.has(Items.POTION, 1)),

				new Scenario("U11", "要蛋糕（要 3 桶牛奶）：规划里有挤奶（只规划）", 20, (a, bot, me) -> {
					a.spawn(EntityType.COW, 8, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 3);
					give(bot, Items.SUGAR, 2);
					give(bot, Items.WHEAT, 3);
					give(bot, Items.EGG, 1);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>(), Mode.NORMAL)
							.plan(Items.CAKE, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Use u && u.way().result() == Items.MILK_BUCKET)
							? "计划里没有挤奶：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("会去挤奶") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C37", "镐都快坏了（耐久 1）还要钻石镐：规划里要先做新铁镐（只规划）", 20, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.fill(3, 30, -3, 4, 31, -2, Blocks.IRON_ORE);
					a.fill(-3, 32, 3, -2, 33, 4, Blocks.COAL_ORE);
					a.fill(0, -40, 0, 1, -40, 1, Blocks.DIAMOND_ORE);
					for (Item pick : List.of(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE)) {
						ItemStack worn = new ItemStack(pick);
						worn.setDamageValue(worn.getMaxDamage() - 1);
						bot.getInventory().add(worn);
					}
					give(bot, Items.BREAD, 16);
					CraftPlanner planner = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>());
					CraftPlanner.Plan plan = planner.plan(Items.DIAMOND_PICKAXE, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Craft c && c.recipe().result() == Items.IRON_PICKAXE)
							? "计划里没有做新铁镐（把快坏的那把当成能用的了）"
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt) ? "计划里要打怪拿铁锭" : null;
					PLAN_RESULT[1] = plan.possible() ? plan.actions().size() + " 步，含做新铁镐" : "";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("X1", "挖圆石时被两只尸壳打（打完接着挖，不来回抢控制权）", 6 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 2; i++) {
						// (Not as nature spawns them, Arena#spawn: now and then one brings an archer on a camel, Husk#finalizeSpawn.)
						net.minecraft.world.entity.monster.zombie.Husk husk = EntityType.HUSK.spawn(a.level, a.at(6 + i, Arena.SURFACE, 3), net.minecraft.world.entity.EntitySpawnReason.SPAWNER);
						if (husk != null) {
							husk.setTarget(bot);
						}
					}
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COBBLESTONE, 16, Mode.NORMAL);
				}, Scenario.has(Items.COBBLESTONE, 16, c -> c.logCount("控制权") <= 100, "控制权换手超过 100 次（各层在来回抢）")),

				new Scenario("X2", "饿着肚子挖圆石（边干边吃，不来回抢控制权）", 4 * MINUTE, (a, bot, me) -> {
					bot.getFoodData().setFoodLevel(4);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COBBLESTONE, 8, Mode.NORMAL);
				}, Scenario.has(Items.COBBLESTONE, 8, c -> c.logHas("吃 ") && c.logCount("控制权") <= 60,
						"没吃东西，或者控制权换手超过 60 次")),

				new Scenario("FD1", "受伤，饥饿值 17，只有金苹果（补 4 点，缺 3 点，用上 75%）：吃", 20 * 20, (a, bot, me) -> {
					hungry(bot, 6, 17);
					give(bot, Items.GOLDEN_APPLE, 1);
					return null;
				}, c -> c.count(Items.GOLDEN_APPLE) == 0 ? Scenario.Outcome.pass("吃了") : null),

				new Scenario("FD2", "受伤，饥饿值 16，只有牛排（补 8 点，缺 4 点，只用上 50%）：不吃", 20 * 20, (a, bot, me) -> {
					hungry(bot, 6, 16);
					give(bot, Items.COOKED_BEEF, 1);
					return null;
				}, c -> c.count(Items.COOKED_BEEF) == 0 ? Scenario.Outcome.fail("吃了")
						: c.ticks() > 15 * 20 ? Scenario.Outcome.pass("没吃") : null),

				new Scenario("FD3", "饥饿值 14，牛排（用上 75%）：吃，放着的小面包不动", 20 * 20, (a, bot, me) -> {
					hungry(bot, 20, 14);
					give(bot, Items.BREAD, 1);
					give(bot, Items.COOKED_BEEF, 1);
					return null;
				}, c -> c.count(Items.BREAD) == 0 ? Scenario.Outcome.fail("吃了面包，不是能吃的里最大的")
						: c.count(Items.COOKED_BEEF) == 0 ? Scenario.Outcome.pass("吃了牛排") : null),

				new Scenario("FD4", "饥饿值 16，不受伤：还不饿，不吃", 10 * 20, (a, bot, me) -> {
					hungry(bot, 20, 16);
					give(bot, Items.BREAD, 1);
					return null;
				}, c -> c.count(Items.BREAD) == 0 ? Scenario.Outcome.fail("吃了")
						: c.ticks() > 8 * 20 ? Scenario.Outcome.pass("没吃") : null),

				new Scenario("FD5", "打通石头时饿了：一口气吃完，不被挖方块打断", 4 * MINUTE, (a, bot, me) -> {
					a.set(3, 20, 3, Blocks.DIAMOND_ORE);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 4);
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, c -> {
					if (c.ticks() == 80) {
						hungry(c.bot(), 20, 10); // by now it's digging
					}
					return c.logCount("吃 ") > 1 ? Scenario.Outcome.fail("吃了 " + c.logCount("吃 ") + " 次才吃完")
							: c.count(Items.DIAMOND) < 1 ? null
							: c.logCount("吃 ") == 1 ? Scenario.Outcome.pass("吃了 1 次") : Scenario.Outcome.fail("一路都没吃");
				}),

				new Scenario("FD6", "打猎时血很低，手里的吃的用不上：不站着等回血，接着打", 2 * MINUTE, (a, bot, me) -> {
					hungry(bot, 6, 16);
					give(bot, Items.COOKED_BEEF, 1);
					give(bot, Items.IRON_SWORD, 1);
					a.spawn(EntityType.SHEEP, 6, Arena.SURFACE, 3);
					return new AcquireTask(me, Items.MUTTON, 1, Mode.NORMAL);
				}, Scenario.has(Items.MUTTON, 1, c -> !c.logHas("回血"), "站着等回血了")),

				new Scenario("FD7", "打猎时血很低、饥饿值 20（能回血）：不站着等回血，边走边回，接着打（站着会被射程外的远程怪一直射）", MINUTE, (a, bot, me) -> {
					hungry(bot, 6, 20);
					give(bot, Items.IRON_SWORD, 1);
					a.spawn(EntityType.SHEEP, 6, Arena.SURFACE, 3);
					return new AcquireTask(me, Items.MUTTON, 1, Mode.NORMAL);
				}, Scenario.has(Items.MUTTON, 1, c -> !c.logHas("回血"), "站着等回血了")),

				new Scenario("T22", "挖 10 个钻石：一处 4 个的矿堆要挖干净再去下一处", 8 * MINUTE, (a, bot, me) -> {
					a.fill(5, -50, 5, 6, -50, 6, Blocks.DEEPSLATE_DIAMOND_ORE); // 4, the nearer vein
					a.fill(25, -50, 25, 28, -49, 25, Blocks.DEEPSLATE_DIAMOND_ORE); // 8, further off
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DIAMOND, 10, Mode.NORMAL);
				}, c -> {
					int leftNear = 0;
					for (BlockPos p : BlockPos.betweenClosed(c.arena().at(5, -50, 5), c.arena().at(6, -50, 6))) {
						if (c.arena().level.getBlockState(p).is(Blocks.DEEPSLATE_DIAMOND_ORE)) {
							leftNear++;
						}
					}
					if (c.bot().getInventory().countItem(Items.DIAMOND) >= 10) {
						return leftNear == 0 ? Scenario.Outcome.pass("拿到 10 个，近处矿堆挖干净了")
								: Scenario.Outcome.fail("拿到 10 个，但近处矿堆还剩 " + leftNear + " 个");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了，只有 " + c.bot().getInventory().countItem(Items.DIAMOND)
							+ " 个；近处矿堆剩 " + leftNear + " 个") : null;
				}),

				new Scenario("GP1", "石头里两块钻石：一块 7 格外、埋着，一块 13 格外、隔着石头、旁边有个小空洞：挖近的，隔着的石头两块都算（玩家报告：4 格外的绿宝石不挖）", MINUTE, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					a.set(7, 0, 0, Blocks.DIAMOND_ORE);
					a.set(-13, 0, 0, Blocks.DIAMOND_ORE);
					a.fill(-13, 0, 1, -13, 2, 1, Blocks.AIR);
					a.set(-13, 1, 0, Blocks.AIR); // (it's seen from there)
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, c -> c.bot().getX() < c.arena().at(-4, 0, 0).getX() ? Scenario.Outcome.fail("去挖远的那块了") : c.count(Items.DIAMOND) >= 1 ? Scenario.Outcome.pass("挖了近的") : null),

				new Scenario("GP2", "要木板：埋在地下的木板旁边都挨着水，去了也不会挖；60 格外有棵树：直接去砍树（玩家报告：做钻石剑不砍树，去挖沉船里的木板，一块没拿到）", 2 * MINUTE, (a, bot, me) -> {
					for (int z = -3; z <= 3; z += 2) {
						a.set(5, 37, z, Blocks.OAK_PLANKS);
						a.set(5, 36, z, Blocks.WATER);
					}
					a.tree(-60, 0, 5);
					give(bot, Items.IRON_AXE, 1);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					return new AcquireTask(me, Items.OAK_PLANKS, 4, Mode.NORMAL);
				}, c -> c.logCount("附近没有能站着伸手够到的位置") > 0 ? Scenario.Outcome.fail("先去挖了那些挖不了的木板") : c.count(Items.OAK_PLANKS) >= 4 ? Scenario.Outcome.pass("砍了树") : null),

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

				new Scenario("Z1", "穿过保护区块（里面有尸壳）到你身边：灵魂状态，不被盯上", 3 * MINUTE, (a, bot, me) -> {
					for (int x = 16; x <= 48; x += 16) {
						for (int z = -16; z <= 16; z += 16) {
							protect(a, x, z);
						}
					}
					ZONE_HUSK[0] = a.spawn(EntityType.HUSK, 30, Arena.SURFACE, 4);
					// 1.21.11 husks may come armed (a spear) and with company (a camel, a parched): this
					// scene is about the protected chunk, so just a plain husk, nothing else around.
					if (ZONE_HUSK[0] instanceof net.minecraft.world.entity.Mob husk) {
						husk.stopRiding();
						husk.ejectPassengers();
						husk.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
						for (net.minecraft.world.entity.Mob other : a.level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
								new net.minecraft.world.phys.AABB(a.at(-20, 0, -40).getCenter(), a.at(100, 80, 40).getCenter()), m -> m != husk)) {
							other.discard();
						}
					}
					ZONE_TARGETED[0] = 0;
					me.teleportTo(a.level, a.origin.getX() + 70.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					// Outside the protected chunks it fights back as usual (a husk may come with company).
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					boolean inZone = com.vale.helperbot.guard.ProtectionZones.isProtected(c.arena().level, c.bot().blockPosition());
					if (inZone && ZONE_HUSK[0] instanceof net.minecraft.world.entity.Mob m && m.isAlive() && m.getTarget() == c.bot()) {
						ZONE_TARGETED[0]++;
					}
					if (ZONE_TARGETED[0] > 20) {
						return Scenario.Outcome.fail("在保护区块里还被尸壳盯着");
					}
					if (c.bot().position().distanceTo(c.arena().at(70, Arena.SURFACE, 0).getBottomCenter()) <= 3) {
						return c.logHas("进入保护区块") && c.logHas("离开保护区块") ? Scenario.Outcome.pass("穿过去了，进出都切换了灵魂状态")
								: Scenario.Outcome.fail("到了，但日志里没看到进出灵魂状态");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null;
				}),

				new Scenario("Z2", "要原木：近处的树在保护区块里，不能砍；去砍远处的", 4 * MINUTE, (a, bot, me) -> {
					protect(a, 8, 0);
					a.tree(8, 0, 5); // the near tree, protected
					a.tree(40, 8, 5);
					ZONE_COUNT[0] = countLogs(a, 8, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 3, Mode.NORMAL);
				}, c -> {
					if (countLogs(c.arena(), 8, 0) != ZONE_COUNT[0]) {
						return Scenario.Outcome.fail("砍了保护区块里的树");
					}
					return c.bot().getInventory().countItem(Items.OAK_LOG) >= 3 ? Scenario.Outcome.pass("砍的是外面的树")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没拿到") : null;
				}),

				new Scenario("Z3", "站在保护区块里要圆石：走出去挖，里面一块不动", 4 * MINUTE, (a, bot, me) -> {
					protect(a, 0, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					ZONE_COUNT[0] = countSolid(a, 0, 0);
					return new AcquireTask(me, Items.COBBLESTONE, 4, Mode.NORMAL);
				}, c -> {
					if (countSolid(c.arena(), 0, 0) != ZONE_COUNT[0]) {
						return Scenario.Outcome.fail("动了保护区块里的方块");
					}
					return c.bot().getInventory().countItem(Items.COBBLESTONE) >= 4 ? Scenario.Outcome.pass("在外面挖的，里面没动")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没拿到") : null;
				}),

				new Scenario("Z4", "保护区块里站上压力板、走进绊线：都不触发（区块外的压力板作对照，必须触发）", 30 * 20, (a, bot, me) -> {
					protect(a, 8, 0);
					a.set(8, Arena.SURFACE, 0, Blocks.STONE_PRESSURE_PLATE);
					a.set(8, Arena.SURFACE, 3, Blocks.TRIPWIRE);
					a.set(40, Arena.SURFACE, 0, Blocks.STONE_PRESSURE_PLATE); // outside: the control
					teleport(bot, a, 8, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					ZONE_COUNT[0] = 0;
					return null;
				}, c -> {
					Arena a = c.arena();
					int t = ++ZONE_COUNT[0];
					boolean plate = a.level.getBlockState(a.at(8, Arena.SURFACE, 0)).getValue(net.minecraft.world.level.block.PressurePlateBlock.POWERED);
					boolean wire = a.level.getBlockState(a.at(8, Arena.SURFACE, 3)).getValue(net.minecraft.world.level.block.TripWireBlock.POWERED);
					if (plate || wire) {
						return Scenario.Outcome.fail("在保护区块里触发了" + (plate ? "压力板" : "绊线"));
					}
					if (t == 60) {
						teleport(c.bot(), a, 8, Arena.SURFACE, 3); // into the tripwire
					} else if (t == 120) {
						teleport(c.bot(), a, 40, Arena.SURFACE, 0); // onto the plate outside
					} else if (t > 140) {
						boolean control = a.level.getBlockState(a.at(40, Arena.SURFACE, 0)).getValue(net.minecraft.world.level.block.PressurePlateBlock.POWERED);
						return control ? Scenario.Outcome.pass("区块里压力板、绊线都没触发；区块外的压力板触发了（对照正常）")
								: Scenario.Outcome.fail("对照失败：区块外的压力板也没触发，这个测试测不出东西");
					}
					return null;
				}),

				new Scenario("R1", "临时限制黑曜石：被关在黑曜石盒子里也不挖（有钻石镐）", 2 * MINUTE, (a, bot, me) -> {
					restrictObsidian(true);
					a.fill(-2, Arena.SURFACE - 1, -2, 2, Arena.SURFACE + 3, 2, Blocks.OBSIDIAN);
					a.fill(-1, Arena.SURFACE, -1, 1, Arena.SURFACE + 2, 1, Blocks.AIR);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 12.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					ZONE_COUNT[0] = countObsidian(a);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> countObsidian(c.arena()) != ZONE_COUNT[0] ? Scenario.Outcome.fail("挖了黑曜石")
						: c.ended() || c.logHas("过不去") ? Scenario.Outcome.pass("一块黑曜石没挖，说出不去") : null),

				new Scenario("R2", "临时限制黑曜石：要附魔台，规划里说明是被限制了（只规划）", 20, (a, bot, me) -> {
					restrictObsidian(true);
					give(bot, Items.DIAMOND, 2);
					give(bot, Items.BOOK, 1);
					CraftPlanner planner = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>());
					CraftPlanner.Plan plan = planner.plan(Items.ENCHANTING_TABLE, 1, CraftPlanner.counts(bot.getInventory()));
					List<String> problems = plan.problems().stream().map(x -> x.getString()).toList();
					PLAN_RESULT[0] = plan.possible() ? "居然规划出来了：" + plan.actions()
							: problems.stream().noneMatch(p -> p.contains("临时限制")) ? "失败原因里没提临时限制：" + problems : null;
					PLAN_RESULT[1] = "做不了，原因里有：" + problems.stream().filter(p -> p.contains("临时限制")).findFirst().orElse("");
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("R3", "临时限制传送门：直接站进末地传送门，也不会被传走", 10 * 20, (a, bot, me) -> {
					com.vale.helperbot.guard.Restrictions.setNoPortals(true);
					a.set(5, Arena.SURFACE - 1, 0, Blocks.END_PORTAL);
					bot.teleportTo(a.level, a.origin.getX() + 5.5, Arena.SURFACE - 0.6, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return null;
				}, c -> c.bot().level().dimension() != net.minecraft.world.level.Level.OVERWORLD
						? Scenario.Outcome.fail("被传送到了 " + c.bot().level().dimension().identifier())
						: c.ticks() >= 8 * 20 ? Scenario.Outcome.pass("在传送门里待了 8 秒，还在主世界") : null),

				new Scenario("P1", "遥控地图用的指令：批量保护、查询；普通玩家不能取消保护，服务器后台可以按 ID 取消", 20, (a, bot, me) -> {
					var server = a.level.getServer();
					net.minecraft.world.level.ChunkPos base = new net.minecraft.world.level.ChunkPos(a.at(0, 0, 0));
					int bx = base.x + 3, bz = base.z + 3;
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack(),
							"bot protect chunks " + bx + "," + bz + " " + (bx + 1) + "," + bz + " " + bx + "," + (bz + 1));
					int id = com.vale.helperbot.guard.ProtectionZones.idOf(a.level, new net.minecraft.world.level.ChunkPos(bx, bz));
					boolean three = id != 0
							&& com.vale.helperbot.guard.ProtectionZones.isProtected(a.level, new net.minecraft.world.level.ChunkPos(bx + 1, bz))
							&& com.vale.helperbot.guard.ProtectionZones.isProtected(a.level, new net.minecraft.world.level.ChunkPos(bx, bz + 1));
					// The query answers with the marked line.
					StringBuilder reply = new StringBuilder();
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack()
									.withSource(new net.minecraft.commands.CommandSource() {
										public void sendSystemMessage(net.minecraft.network.chat.Component message) {
											reply.append(message.getString());
										}

										public boolean acceptsSuccess() {
											return true;
										}

										public boolean acceptsFailure() {
											return true;
										}

										public boolean shouldInformAdmins() {
											return false;
										}
									}),
							"bot protect query " + bx + " " + bz + " 2");
					boolean answered = reply.toString().startsWith(com.vale.helperbot.command.BotCommands.ZONES_MARKER)
							&& reply.toString().contains(id + "," + bx + "," + bz + ";");
					// A player (no operator rights) may not take protection off; the console may.
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack(), "bot protect remove " + id);
					boolean stillAfterPlayer = com.vale.helperbot.guard.ProtectionZones.idOf(a.level, new net.minecraft.world.level.ChunkPos(bx, bz)) == id;
					server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "bot protect remove " + id);
					boolean goneAfterConsole = !com.vale.helperbot.guard.ProtectionZones.isProtected(a.level, new net.minecraft.world.level.ChunkPos(bx, bz));
					PLAN_RESULT[0] = !three ? "批量保护没生效" : !answered ? "查询的回复不对：" + reply
							: !stillAfterPlayer ? "普通玩家取消了保护" : !goneAfterConsole ? "后台按 ID 取消没生效" : null;
					PLAN_RESULT[1] = "批量保护 3 个、查询回复正确、玩家取消被拒、后台按 ID " + id + " 取消成功";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("WH1", "遥控选物品用的指令 /bot where：烈焰棒在地狱，末地石在末地，鞘翅拿不到，铁锭在主世界，钻石矿在主世界但要精准采集", 20, (a, bot, me) -> {
					var server = a.level.getServer();
					StringBuilder reply = new StringBuilder();
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack()
									.withSource(new net.minecraft.commands.CommandSource() {
										public void sendSystemMessage(net.minecraft.network.chat.Component message) {
											reply.append(message.getString());
										}

										public boolean acceptsSuccess() {
											return true;
										}

										public boolean acceptsFailure() {
											return true;
										}

										public boolean shouldInformAdmins() {
											return false;
										}
									}),
							"bot where");
					String r = reply.toString();
					int n = r.indexOf("n="), e = r.indexOf(";e="), x = r.indexOf(";x="), sk = r.indexOf(";s=");
					PLAN_RESULT[0] = !r.startsWith(com.vale.helperbot.command.BotCommands.WHERE_MARKER) || n < 0 || e < 0 || x < 0 || sk < 0 ? "回复格式不对：" + r.substring(0, Math.min(80, r.length()))
							: !r.substring(n, e).contains("minecraft:blaze_rod,") ? "烈焰棒不在地狱里"
							: !r.substring(e, x).contains("minecraft:end_stone,") ? "末地石不在末地里"
							: !r.substring(x, sk).contains("minecraft:elytra,") ? "鞘翅不在拿不到里"
							: r.substring(x, sk).contains("minecraft:diamond_ore,") || !r.substring(sk).contains("minecraft:diamond_ore,") ? "钻石矿（要精准采集）没放回主世界、标成要精准采集"
							: r.contains("minecraft:iron_ingot,") ? "铁锭不该在列表里（列表里只有主世界以外的）" : null;
					PLAN_RESULT[1] = "回复 " + r.length() + " 个字符";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("Z5", "在保护区块里召唤（或药水效果变化）：不会变隐身", 6 * 20, (a, bot, me) -> {
					protect(a, 0, 0);
					// Vanilla works out "invisible?" on joining and whenever effects change: a short effect
					// coming and going inside the protected chunk sets that off, like being summoned there.
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SPEED, 40));
					give(bot, Items.BREAD, 16);
					return null;
				}, c -> c.bot().isInvisible() ? Scenario.Outcome.fail("在保护区块里变成隐身了（只看得见装备）")
						: c.ticks() >= 5 * 20 ? Scenario.Outcome.pass("效果加上、消失后都没隐身") : null),

				new Scenario("N1", "叫机器人名字的玩家/假人会被处死；同名的生物（命名牌）不受影响", 8 * 20, (a, bot, me) -> {
					var server = a.level.getServer();
					// An impostor in the player list (like a Carpet fake player): "helperbot", another case.
					var impostor = com.vale.helperbot.game.Players.fake(server, a.level, "helperbot");
					impostor.teleportTo(a.level, a.origin.getX() + 5.5, Arena.SURFACE, a.origin.getZ() + 5.5, Set.of(), 0, 0, true);
					impostor.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
					impostor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
					NAME_TEST[0] = impostor;
					// A mob with the same name tag: must be left alone.
					var golem = a.spawn(EntityType.IRON_GOLEM, -5, Arena.SURFACE, -5);
					golem.setCustomName(Component.literal("HelperBot"));
					NAME_TEST[1] = golem;
					return null;
				}, c -> {
					var impostor = (net.minecraft.server.level.ServerPlayer) NAME_TEST[0];
					var golem = (net.minecraft.world.entity.LivingEntity) NAME_TEST[1];
					if (golem.getHealth() < golem.getMaxHealth()) {
						return Scenario.Outcome.fail("同名的铁傀儡（命名牌）也受了伤");
					}
					if (!c.bot().isAlive()) {
						return Scenario.Outcome.fail("真机器人也被打了");
					}
					if (!impostor.isAlive() || impostor.isDeadOrDying()) {
						var chest = impostor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
						// Out of the player list, or the next scenes can't summon the bot ("name taken").
						c.arena().level.getServer().getPlayerList().remove(impostor);
						return Scenario.Outcome.pass("冒名假人死了（下界合金胸甲耐久没掉：" + (chest.isEmpty() ? "已掉落" : chest.getDamageValue() == 0) + "）；同名铁傀儡和真机器人都没事");
					}
					return c.ticks() >= 6 * 20 ? Scenario.Outcome.fail("冒名假人 6 秒还活着") : null;
				}),

				new Scenario("P2", "回到主人身边，途中主人死了重生到别处：跟到新位置（玩家报告）", MINUTE, (a, bot, me) -> {
					var server = a.level.getServer();
					var owner = com.vale.helperbot.game.Players.fake(server, a.level, "Owner");
					owner.setPos(a.origin.getX() + 10.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					teleport(bot, a, 0, Arena.SURFACE, 0);
					NAME_TEST[0] = owner;
					NAME_TEST[1] = null;
					return new ComeTask(owner, Mode.NORMAL);
				}, c -> {
					var players = c.arena().level.getServer().getPlayerList();
					if (NAME_TEST[1] == null && c.ticks() >= 20) {
						// What dying does: a new player object, the old one left where it was.
						var fresh = players.respawn((net.minecraft.server.level.ServerPlayer) NAME_TEST[0], false,
								net.minecraft.world.entity.Entity.RemovalReason.KILLED);
						NAME_TEST[1] = fresh;
					}
					if (NAME_TEST[1] == null) {
						return null;
					}
					var fresh = (net.minecraft.server.level.ServerPlayer) NAME_TEST[1];
					// Held where it "respawned", away from the world spawn: the old object ends up at the
					// spawn, so the old code heads the other way (a fake player has no client for teleports).
					fresh.setPos(c.arena().origin.getX() + 25.5, Arena.SURFACE, c.arena().origin.getZ() + 0.5);
					boolean there = c.bot().distanceTo(fresh) <= 4;
					if (there || c.ended()) {
						players.remove(fresh); // out of the list, like N1
						return there ? Scenario.Outcome.pass("跟到了重生后的位置")
								: Scenario.Outcome.fail("任务结束了，没到新位置，最后 x=" + (c.bot().getBlockX() - c.arena().origin.getX()));
					}
					if (c.ticks() >= 45 * 20) {
						players.remove(fresh);
						return Scenario.Outcome.fail("45 秒没到新位置，最后 x=" + (c.bot().getBlockX() - c.arena().origin.getX()));
					}
					return null;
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

				new Scenario("C33", "白色地毯：做好的不拿去染色", 5 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 4; i++) {
						// White: spawned sheep get random colours, and only white ones drop white wool.
						a.spawn(EntityType.SHEEP, 6 + i, Arena.SURFACE, 4).setColor(net.minecraft.world.item.DyeColor.WHITE);
					}
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WHITE_CARPET, 3, Mode.NORMAL);
				}, Scenario.has(Items.WHITE_CARPET, 3, c -> !c.logHas("Blue Carpet") && !c.logHas("蓝色地毯")
						&& !c.logHas("Blue Dye") && !c.logHas("蓝色染料"), "计划里出现了染色")),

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

				new Scenario("H1", "在深矿洞里（y=-40）要生羊肉（羊在地面上）", 6 * MINUTE, (a, bot, me) -> {
					// A cave room 81 blocks down: deeper than it can see mobs (64), like a real deep cave.
					a.fill(-2, -40, -2, 2, -38, 2, Blocks.AIR);
					teleport(bot, a, 0, -40, 0);
					// A few groups 90 blocks out in every direction: out of sight from the cave (and
					// from right above it), so it has to go up and look around on the surface.
					for (int[] d : new int[][]{{90, 0}, {-90, 0}, {0, 90}, {0, -90}}) {
						for (int i = 0; i < 3; i++) {
							a.spawn(EntityType.SHEEP, d[0] + i, Arena.SURFACE, d[1] + i);
						}
					}
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.MUTTON, 1, Mode.NORMAL);
				}, Scenario.has(Items.MUTTON, 1)),

				new Scenario("H2", "在矿洞里要原木（树在地面上，40 格外）", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-2, 0, -2, 2, 2, 2, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					a.tree(40, 0, 5);
					a.tree(43, 4, 5);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 3, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 3))
				,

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

				new Scenario("H4", "在地面上要铁（铁矿在地下 25 格）", 6 * MINUTE, (a, bot, me) -> {
					a.fill(6, 14, 6, 7, 15, 7, Blocks.IRON_ORE);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 3, Mode.NORMAL);
				}, Scenario.has(Items.RAW_IRON, 3)),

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

				new Scenario("D1", "采牡丹（两格高的花：先够到的是上半截）", 2 * MINUTE, (a, bot, me) -> {
					// A step one block up, so the flowers' top halves are level with its feet: the
					// nearest part of each is the top. The top's own loot is empty; breaking it takes
					// the bottom with it, which drops the flower.
					a.fill(2, 41, -1, 4, 41, 1, Blocks.STONE);
					for (int i = 0; i < 2; i++) {
						net.minecraft.world.level.block.state.BlockState lower = Blocks.PEONY.defaultBlockState();
						a.set(6, 41, i * 2 - 1, lower);
						a.set(6, 42, i * 2 - 1, lower.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF,
								net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
					}
					teleport(bot, a, 4, 42, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.PEONY, 2, Mode.NORMAL);
				}, Scenario.has(Items.PEONY, 2, c -> !c.logHas("重新选工具"), "说手里的东西挖不出（拿上半截当没有掉落）")),

				new Scenario("Z6", "大保护区中间，要用工作台：走出去再放，不连败 3 次放弃", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("Z7", "大保护区中间，树在区外，脚下的群系就长树：走出去才看得到", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					a.tree(110, 0, 5);
					a.tree(-110, 0, 5);
					a.tree(0, 110, 5);
					a.tree(0, -110, 5);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 1)),

				new Scenario("Z8", "回字形保护区：旁边的洞不算出去，要走到真外面", 5 * MINUTE, (a, bot, me) -> {
					for (int cx = -5; cx <= 5; cx++) {
						for (int cz = -5; cz <= 5; cz++) {
							if (cx != 2 || cz != 0) {
								protect(a, cx * 16, cz * 16); // the chunk two along is a hole
							}
						}
					}
					a.tree(100, 0, 5);
					a.tree(-100, 0, 5);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 1)),

				new Scenario("Z9", "凹字形保护区，从缺口里面穿过到对面：不原路进出来回", 5 * MINUTE, (a, bot, me) -> {
					for (int cx = -4; cx <= 4; cx++) {
						for (int cz = -5; cz <= 5; cz++) {
							if (cx >= -1 || Math.abs(cz) > 1) {
								protect(a, cx * 16, cz * 16); // open to the west, closed to the east
							}
						}
					}
					teleport(bot, a, -30, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 110.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.ended() ? (c.bot().getX() - c.arena().origin.getX() > 90 ? Scenario.Outcome.pass("穿过去了")
						: Scenario.Outcome.fail("没到")) : null),

				new Scenario("Z10", "保护区比视距大得多（中心到边 200 多格）：一段一段走出去", 6 * MINUTE, (a, bot, me) -> {
					// These tests see 112 blocks out: the first searches can't reach the edge at all.
					for (int cx = -13; cx <= 13; cx++) {
						for (int cz = -13; cz <= 13; cz++) {
							protect(a, cx * 16, cz * 16);
						}
					}
					a.fill(60, 41, -30, 60, 44, 30, Blocks.STONE); // in the way of the shortest way out, east
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("Z11", "大保护区中间打猎，牛在区外：走出去打", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					for (int i = 0; i < 3; i++) {
						a.spawn(EntityType.COW, -118, 41, -2 + i * 2);
						a.spawn(EntityType.COW, 118, 41, -2 + i * 2);
						a.spawn(EntityType.COW, -2 + i * 2, 41, 118);
						a.spawn(EntityType.COW, -2 + i * 2, 41, -118);
					}
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, Scenario.has(Items.BEEF, 1)),

				new Scenario("Z12", "大保护区中间打水，水在区外：走出去打", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					a.fill(-120, 40, -3, -115, 40, 3, Blocks.WATER);
					a.fill(115, 40, -3, 120, 40, 3, Blocks.WATER);
					a.fill(-3, 40, 115, 3, 40, 120, Blocks.WATER);
					a.fill(-3, 40, -120, 3, 40, -115, Blocks.WATER);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.WATER_BUCKET, 1)),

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
				}, Scenarios::decideAgainAndAgain),

				new Scenario("E1", "脚下的群系就长树，树在 250 格外：走出去找，不说“这里已经是这个群系”就放弃", 12 * MINUTE, (a, bot, me) -> {
					a.tree(250, 0, 5);
					a.tree(-250, 0, 5);
					a.tree(0, 250, 5);
					a.tree(0, -250, 5);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 1)),

				new Scenario("E2", "牛在 300 格外：探索找到，一圈圈往外扩", 12 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 2; i++) {
						a.spawn(EntityType.COW, 300, 41, i);
						a.spawn(EntityType.COW, -300, 41, i);
						a.spawn(EntityType.COW, i, 41, 300);
						a.spawn(EntityType.COW, i, 41, -300);
					}
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, Scenario.has(Items.BEEF, 1)),

				new Scenario("E4", "要蒲公英，附近没有，先往 480 格外的玩家那边找；快到时玩家换到半路旁边 60 格处：路过那里时只看了 48 格，没看过的不能算看过，下一处就该去那里", 3 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() - 479.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					E4_PLAYER[0] = me;
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DANDELION, 1, Mode.NORMAL);
				}, c -> {
					// It goes by the shortest way there and on to the player. It crossed off 96 blocks round all along the way.
					if (c.bot().getX() < c.arena().origin.getX() - 300) {
						E4_PLAYER[0].setPos(c.arena().origin.getX() - 239.5, Arena.SURFACE, c.arena().origin.getZ() + 60.5);
					}
					var to = java.util.regex.Pattern.compile("去 (-?\\d+), (-?\\d+) 找").matcher(c.log());
					if (!to.find() || !to.find()) {
						return null;
					}
					int along = Integer.parseInt(to.group(1)) - c.arena().origin.getX(), off = Integer.parseInt(to.group(2)) - c.arena().origin.getZ();
					String said = "下一处去了 " + along + ", " + off;
					return off == 48 && along > -380 && along < -100 ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
				}),

				new Scenario("E5", "要蒲公英，附近没有，服务器视距只有 3 个区块（48 格）：只看得到 48 格，下一处就该在 96 格以内，不能把没加载的也当看过了", MINUTE, (a, bot, me) -> {
					bot.level().getServer().getPlayerList().setViewDistance(3);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DANDELION, 1, Mode.NORMAL);
				}, c -> {
					var to = java.util.regex.Pattern.compile("去 (-?\\d+), (-?\\d+) 找").matcher(c.log());
					if (!to.find() && c.ticks() < 45 * 20) {
						return null;
					}
					if (!c.logHas(" 找")) {
						return Scenario.Outcome.fail("没去找");
					}
					double far = Math.hypot(Integer.parseInt(to.group(1)) - c.arena().origin.getX(), Integer.parseInt(to.group(2)) - c.arena().origin.getZ());
					String said = "下一处在 " + (int) far + " 格外";
					return far < 96 ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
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

				new Scenario("E7", "有个空桶，要岩浆桶，周围几百格都没有：找满 10 分钟这一步失败，重试时重新计时、接着去下一处，不是一去就算时间到了", 14 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.BREAD, 64);
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					int first = c.log().indexOf("失败（第 1 次）"), second = c.log().indexOf("失败（第 2 次）");
					if (first < 0) {
						return c.ended() ? Scenario.Outcome.fail("没到第一次失败就结束了") : null;
					}
					return second >= 0 ? Scenario.Outcome.fail("第 2 次没出门就失败了")
							: GOES_TO_LOOK.matcher(c.log()).find(first) ? Scenario.Outcome.pass("第 2 次又出去找了（第 " + c.ticks() / 20 + " 秒）") : null;
				}),

				blockedOnTheWay("E8", "要地狱疣（只有结构里有），每趟走出去 2 秒就被拦下来：从走到的地方再走 3 次，还不行就换下一个结构，这一步不算失败", Items.NETHER_WART, "它在结构里才有"),

				blockedOnTheWay("E9", "同上，要烈焰棒（打猎）：再走 3 次才换，不是一拦就换", Items.BLAZE_ROD, "的结构里找（这一单"),

				new Scenario("TF1", "基岩小岛，身上没方块，要 2 个粗铁：近的铁矿隔着 5 格宽的沟，要搭桥才过得去，远的就在岛上。挖到远的以后玩家给 64 块圆石：回去搭桥挖近的，不当它这一单都到不了", 5 * MINUTE, (a, bot, me) -> {
					gulf(a);
					a.set(11, Arena.SURFACE, 0, Blocks.IRON_ORE);
					a.set(-12, Arena.SURFACE, 0, Blocks.IRON_ORE);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 2, Mode.NORMAL);
				}, Scenarios::backWithBlocks),

				new Scenario("TF2", "同 TF1，近的是沟那头地上的一个粗铁：给了圆石以后回去捡", 5 * MINUTE, (a, bot, me) -> {
					gulf(a);
					var lying = new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() + 11.5, Arena.SURFACE, a.origin.getZ() + 0.5, new ItemStack(Items.RAW_IRON), 0, 0, 0);
					lying.setUnlimitedLifetime();
					a.level.addFreshEntity(lying);
					a.set(-12, Arena.SURFACE, 0, Blocks.IRON_ORE);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 2, Mode.NORMAL);
				}, Scenarios::backWithBlocks),

				new Scenario("TF3", "基岩大屋子里要一桶水：近处三处水都封在基岩盒子里，23 格外有个水坑：三处够不着不等于被困住，去水坑装", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-14, Arena.SURFACE - 2, -26, 14, Arena.SURFACE + 4, 14, Blocks.BEDROCK); // (roofed: a small search, three times over)
					a.fill(-13, Arena.SURFACE, -25, 13, Arena.SURFACE + 3, 13, Blocks.AIR);
					for (int[] at : new int[][] {{9, 0}, {-9, 0}, {0, 9}}) {
						a.fill(at[0] - 2, Arena.SURFACE - 1, at[1] - 2, at[0] + 2, Arena.SURFACE + 3, at[1] + 2, Blocks.BEDROCK);
						a.fill(at[0] - 1, Arena.SURFACE + 1, at[1] - 1, at[0] + 1, Arena.SURFACE + 2, at[1] + 1, Blocks.AIR);
						a.set(at[0], Arena.SURFACE, at[1], Blocks.WATER);
					}
					a.fill(-1, Arena.SURFACE - 1, -24, 1, Arena.SURFACE - 1, -22, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, c -> c.log().contains("被困在这里了") ? Scenario.Outcome.fail("说被困住了（第 " + c.ticks() + " 刻）")
						: c.count(Items.WATER_BUCKET) > 0 ? Scenario.Outcome.pass("装到了，" + c.ticks() / 20 + " 秒")
						: c.ended() ? Scenario.Outcome.fail("没装到就结束了") : null),

				new Scenario("TF4", "矿洞里要牛肉：22 格外石头里封着一头牛，路上每挖一格场景就往它头上倒一格水（挖不了）；通道那头 30 格外还有一头。同一头失败 3 次就换那一头", 5 * MINUTE, (a, bot, me) -> {
					a.fill(-30, 20, 0, 0, 21, 0, Blocks.AIR);
					a.fill(22, 20, 0, 23, 21, 0, Blocks.AIR);
					((net.minecraft.world.entity.Mob) a.spawn(EntityType.COW, 22, 20, 0)).setNoAi(true);
					((net.minecraft.world.entity.Mob) a.spawn(EntityType.COW, -30, 20, 0)).setNoAi(true);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					RG3_WATER[0] = null;
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					waterOnItsHead(c, b -> true);
					int trips = c.logCount("次都挖不了");
					return c.count(Items.BEEF) > 0 ? Scenario.Outcome.pass("换了一头，拿到了（那头试了 " + trips + " 趟）")
							: trips > 4 ? Scenario.Outcome.fail("同一头试了 " + trips + " 趟，还在试") : c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null;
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
						onLedge(a, bot, me, 4.1, 91), Scenarios::stayedUp),

				new Scenario("BB9", "同 BB8，边上是一级楼梯，机器人站在矮的那半边，外面齐平的一格是岩浆，身子碰着：往上迈到楼梯顶上，不站着烧死", 200, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = onLedge(a, bot, me, 3.81, 91.5);
					a.set(3, 91, 0, stairs(net.minecraft.core.Direction.WEST));
					a.fill(4, 90, -1, 5, 91, 1, Blocks.STONE);
					a.set(4, 91, 0, Blocks.LAVA);
					return task;
				}, c -> c.ticks() < 40 ? null : c.bot().movement().inLava() ? Scenario.Outcome.fail("还在岩浆里") : Scenario.Outcome.pass("上来了，剩 " + c.bot().getHealth() + " 点血")),

				new Scenario("FH1", "从五级悬崖下去，每级 11 格，满血、没吃的、有镐：每一跳单看都行，连着跳就没命，血一直要剩 6 点", 3 * MINUTE,
						(a, bot, me) -> downLedges(a, bot, me, 5, 11), Scenarios::downAlive),

				new Scenario("FH2", "同 FH1，八级，每级 7 格", 3 * MINUTE, (a, bot, me) -> downLedges(a, bot, me, 8, 7), Scenarios::downAlive),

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

				new Scenario("FH4", "问寻路内核：基岩里，9 点血（摔得起 3 点）。先下 5 格，直接跳（掉 2 点）比绕台阶快；后面还有 5 格非跳不可：得绕台阶把血省下来，不能说没路", MINUTE, (a, bot, me) -> {
					a.fill(-2, 45, -2, 10, 66, 15, Blocks.BEDROCK);
					a.fill(0, 60, 0, 2, 63, 0, Blocks.AIR); // where it stands, and straight down
					a.fill(3, 55, 0, 3, 63, 0, Blocks.AIR);
					a.fill(0, 60, 1, 0, 62, 12, Blocks.AIR); // the long way, by steps of one
					a.fill(1, 59, 12, 1, 62, 12, Blocks.AIR);
					a.fill(2, 58, 12, 2, 61, 12, Blocks.AIR);
					a.fill(3, 57, 12, 3, 60, 12, Blocks.AIR);
					a.fill(3, 56, 11, 3, 59, 11, Blocks.AIR);
					a.fill(3, 55, 10, 3, 58, 10, Blocks.AIR);
					a.fill(3, 55, 1, 3, 57, 9, Blocks.AIR);
					a.fill(4, 55, 0, 4, 57, 0, Blocks.AIR); // both ways, and the second drop
					a.fill(5, 50, 0, 5, 57, 0, Blocks.AIR);
					a.fill(6, 50, 0, 7, 52, 0, Blocks.AIR);
					teleport(bot, a, 0, 60, 0);
					return null;
				}, c -> {
					c.bot().setHealth(9); // (it comes back while the scene is set up)
					var r = searchFor(c, c.arena().at(7, 50, 0), new LocalPathfinder.Limits(16, 8, 16, Budgets.Movement.LOCK_NODES));
					int hurt = r.hurt().stream().mapToInt(h -> h).sum();
					String said = r.steps().size() + " 步，一共摔掉 " + hurt + " 点";
					return r.reachesGoal() && hurt == 2 ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail((r.reachesGoal() ? "" : "说没路，") + said);
				}),

				// Fights, at night on normal (see docs/REGRESSION_TESTS.md 5c).
				new Scenario("FT1", "空手，去 40 格外，路要想好几秒，一只僵尸老是凑过来：不每打一下就从头想", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					BlockPos there = a.at(40, Arena.SURFACE, 0);
					return first(() -> foe(a, bot, EntityType.ZOMBIE, -6, Arena.SURFACE, 0), toCell((w, p, floor) -> {
						// (Some 80 cells looked at: a few seconds, whatever the machine.)
						for (long until = System.nanoTime() + 60_000_000; !a.level.getServer().isSameThread() && System.nanoTime() < until; ) {
							Thread.onSpinWait();
						}
						return p.equals(there);
					}, there, Mode.NORMAL));
				}, c -> c.logHas("重新规划：") ? Scenario.Outcome.fail("把想到一半的路扔掉了")
						: fought(x -> x.ended() && c.bot().getX() > c.arena().at(38, 0, 0).getX()).check(c)),

				new Scenario("FT2", "走到一半被推进旁边 2 格深的沟里：爬上来接着走原来的路，不从头找", MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(5, 39, 3, 25, 40, 4, Blocks.AIR);
					a.set(21, 39, 3, Blocks.STONE);
					return toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL);
				}, c -> {
					Arena a = c.arena();
					if (!c.logHas("（场景）推") && c.bot().getX() > a.at(15, 0, 0).getX()) {
						c.bot().log("（场景）推了一把");
						c.bot().setPos(a.origin.getX() + 15.5, 39, a.origin.getZ() + 3.5);
					}
					return c.logCount("（全量，能到终点）") > 1 ? Scenario.Outcome.fail("从头找了路") : fought(x -> x.ended() && c.bot().getX() > a.at(39, 0, 0).getX()).check(c);
				}),

				new Scenario("FT3", "没装备，赶路 60 格，路边 3 只骷髅", 2 * MINUTE, (a, bot, me) -> trip(a, bot, 3), Scenarios::gotThere),

				new Scenario("FT3b", "同 FT3，1 只骷髅", 2 * MINUTE, (a, bot, me) -> trip(a, bot, 1), Scenarios::gotThere),

				new Scenario("FT4", "没装备，砍 6 块木头，旁边 3 只骷髅", 4 * MINUTE, (a, bot, me) -> chop(a, bot, me, 3), fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT4b", "同 FT4，1 只骷髅", 4 * MINUTE, (a, bot, me) -> chop(a, bot, me, 1), fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT5", "有石剑，砍 6 块木头，5 只僵尸围过来", 4 * MINUTE, (a, bot, me) -> {
					give(bot, Items.STONE_SWORD, 1);
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 0);
					return first(() -> {
						for (int i = 0; i < 5; i++) {
							foe(a, bot, EntityType.ZOMBIE, (int) Math.round(12 * Math.cos(i * 1.257)), Arena.SURFACE, (int) Math.round(12 * Math.sin(i * 1.257)));
						}
					}, task);
				}, fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT6", "过一座 30 格长、一格宽的石桥，底下 20 格深，两边台子上各一只骷髅在射：不掉下去", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(5, 20, -20, 35, 40, 20, Blocks.AIR);
					a.fill(5, 40, 0, 35, 40, 0, Blocks.STONE);
					return first(() -> {
						stuck(perched(a, bot, 15, 9));
						stuck(perched(a, bot, 25, -9));
					}, toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
				}, c -> offTheEdge(c, 39, x -> x.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX())),

				new Scenario("FT7", "站在 20 格高、一格宽的柱子顶上挖够得着的 6 块圆石，两边柱子上各一只骷髅在射：不掉下去", 3 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(-20, 20, -20, 20, 40, 20, Blocks.AIR);
					a.fill(0, 20, 0, 0, 40, 0, Blocks.BEDROCK);
					a.fill(2, 41, -1, 2, 42, 1, Blocks.COBBLESTONE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.WOODEN_PICKAXE, 1);
					return first(() -> {
						stuck(perched(a, bot, 0, 9));
						stuck(perched(a, bot, 0, -9));
					}, new com.vale.helperbot.bot.BotTask() {
						private int dug;

						@Override
						public Status tick(BotPlayer b) {
							BlockPos next = a.at(2, 41 + dug / 3, dug % 3 - 1);
							if (a.level.getBlockState(next).isAir()) {
								return ++dug == 6 ? Status.DONE : Status.RUNNING;
							}
							b.movement().hands().mineTarget(next, Blocks.COBBLESTONE, com.vale.helperbot.bot.Hands.AUTO_TOOL);
							return Status.RUNNING;
						}

						@Override
						public void onEnd(BotPlayer b, Status status) {
						}

						@Override
						public String describe() {
							return "在柱子上挖";
						}
					});
				}, c -> offTheEdge(c, 40.9, Scenario.Context::ended)),

				new Scenario("FT8", "3 格宽的路 30 格长，一边是岩浆，一边是 20 格深的悬崖，前面 2 只骷髅在射：不掉下去、不进岩浆", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(5, 20, -20, 35, 40, -2, Blocks.AIR);
					a.fill(5, 39, 2, 35, 40, 6, Blocks.LAVA);
					return first(() -> {
						foe(a, bot, EntityType.SKELETON, 28, Arena.SURFACE, 0);
						stuck(perched(a, bot, 20, -10));
					}, toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
				}, c -> c.bot().movement().inLava() ? Scenario.Outcome.fail("进了岩浆") : offTheEdge(c, 39, x -> x.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX())),

				new Scenario("FT9", "1×2 的窄道中间，空手挖 4 块嵌在墙里的木头，一头来 2 只骷髅，一头来 2 只僵尸", 4 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(-20, 38, -4, 20, 45, 4, Blocks.BEDROCK);
					a.fill(-18, 41, 0, 18, 42, 0, Blocks.AIR);
					a.fill(-1, 42, 1, 2, 42, 1, Blocks.OAK_LOG);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return first(() -> {
						foe(a, bot, EntityType.SKELETON, -14, Arena.SURFACE, 0);
						foe(a, bot, EntityType.SKELETON, -12, Arena.SURFACE, 0);
						foe(a, bot, EntityType.ZOMBIE, 14, Arena.SURFACE, 0);
						foe(a, bot, EntityType.ZOMBIE, 12, Arena.SURFACE, 0);
					}, new AcquireTask(me, Items.OAK_LOG, 4, Mode.NORMAL));
				}, fought(c -> c.count(Items.OAK_LOG) >= 4)),

				new Scenario("FT10", "游过 40 格宽的湖，两边水里的柱子上各一只骷髅在射", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(3, 34, -25, 43, 40, 25, Blocks.WATER);
					return first(() -> {
						stuck(perched(a, bot, 16, 9));
						stuck(perched(a, bot, 30, -9));
					}, toCell(a.at(46, Arena.SURFACE, 0), Mode.NORMAL));
				}, fought(c -> c.ended() && c.bot().getX() > c.arena().at(45, 0, 0).getX())),

				new Scenario("FT11", "12 格深的水池底下割 6 根海带，8 格外一只拿三叉戟的溺尸", 4 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(-16, 28, -16, 16, 40, 16, Blocks.WATER);
					for (int i = 0; i < 6; i++) {
						a.set(3 + i % 3 * 2, 28, i / 3 * 3 - 1, Blocks.KELP);
					}
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.BREAD, 16);
					return first(() -> foe(a, bot, EntityType.DROWNED, 11, 30, 2).setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.TRIDENT)),
							new AcquireTask(me, Items.KELP, 6, Mode.NORMAL));
				}, fought(c -> c.count(Items.KELP) >= 6)),

				new Scenario("FT12", "没装备，赶路 60 格，路边一只女巫、一只烈焰人、一只掠夺者", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					return first(() -> {
						foe(a, bot, EntityType.WITCH, 20, Arena.SURFACE, 7);
						foe(a, bot, EntityType.BLAZE, 32, Arena.SURFACE, -7);
						foe(a, bot, EntityType.PILLAGER, 44, Arena.SURFACE, 7);
					}, toCell(a.at(60, Arena.SURFACE, 0), Mode.NORMAL));
				}, Scenarios::gotThere),

				new Scenario("FT13", "空手砍 6 块木头，一只僵尸来打它，旁边站着没理它的末影人和僵尸猪灵：不惹它们", 4 * MINUTE, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 0);
					return first(() -> {
						foe(a, bot, EntityType.ZOMBIE, 9, Arena.SURFACE, 3);
						for (int i = 0; i < 4; i++) {
							net.minecraft.world.entity.Mob m = foe(a, bot, i < 2 ? EntityType.ENDERMAN : EntityType.ZOMBIFIED_PIGLIN, 3 + i, Arena.SURFACE, i % 2 * 4 - 2);
							m.setTarget(null);
							FT13_LEFT_ALONE.add(m);
						}
					}, task);
				}, c -> {
					for (net.minecraft.world.entity.Mob m : FT13_LEFT_ALONE) {
						if (m.getTarget() == c.bot() || m.getLastHurtByMob() == c.bot()) {
							return Scenario.Outcome.fail("惹了 " + m.getType().getDescription().getString());
						}
					}
					return fought(x -> x.count(Items.OAK_LOG) >= 6).check(c);
				}),

				new Scenario("FT14", "有石剑和铁镐，挖 24 块圆石，一只骷髅站在 5 格高的柱子上射，一只在 6 格宽的沟对面射，都不动；有 64 块圆石", 4 * MINUTE,
						(a, bot, me) -> outOfReach(a, bot, me, 64), fought(c -> c.ended() && c.bot().lastTaskStatus() == com.vale.helperbot.bot.BotTask.Status.DONE)),

				new Scenario("FT14b", "同 FT14，没有方块", 4 * MINUTE, (a, bot, me) -> outOfReach(a, bot, me, 0),
						fought(c -> c.count(Items.COBBLESTONE) >= 24)).measuredOnly(),

				new Scenario("FT15", "有铁镐、没有方块，挖 16 块圆石，6 格宽的沟对面一只过不来的僵尸一直盯着它：照常挖，不为它白站着", MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(4, 0, -20, 9, 40, 20, Blocks.AIR);
					a.fill(-6, 41, -6, 3, 44, 6, Blocks.STONE); // (it digs from the top of this, in sight)
					teleport(bot, a, 3, 45, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return first(() -> foe(a, bot, EntityType.ZOMBIE, 11, Arena.SURFACE, 0), new AcquireTask(me, Items.COBBLESTONE, 16, Mode.NORMAL));
				}, fought(c -> c.count(Items.COBBLESTONE) >= 16)),

				new Scenario("FT16", "空手过一条一格宽、30 格长的窄道，一只僵尸迎面堵在里面：不一直退着躲，打死它过去", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(3, 38, -4, 40, 45, 4, Blocks.BEDROCK);
					a.fill(3, 41, 0, 40, 42, 0, Blocks.AIR);
					return first(() -> foe(a, bot, EntityType.ZOMBIE, 20, Arena.SURFACE, 0), toCell(a.at(38, Arena.SURFACE, 0), Mode.NORMAL));
				}, fought(c -> c.ended() && c.bot().getX() > c.arena().at(37, 0, 0).getX())),

				new Scenario("FT17", "拿石剑去 40 格外，路 5 格宽、两边是墙，半路 3 只僵尸并排迎面过来，绕不开：不一直往后退，打掉它们过去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-20, 41, 3, 45, 45, 3, Blocks.BEDROCK);
					a.fill(-20, 41, -3, 45, 45, -3, Blocks.BEDROCK);
					return abreast(a, bot, 3);
				}, c -> c.bot().getX() < c.arena().at(-3, 0, 0).getX() ? Scenario.Outcome.fail("一直往后退，退过了起点")
						: fought(x -> x.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX()).check(c)),

				new Scenario("FT17b", "同 FT17，没有墙，5 只：绕得过去", MINUTE, (a, bot, me) -> abreast(a, bot, 5), fought(c -> c.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX())),

				new Scenario("FT18", "同 FT4，满地是石楼梯：站在楼梯上也躲得了", 4 * MINUTE, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 3);
					a.fill(-8, 40, -8, 12, 40, 8, Blocks.STONE_STAIRS);
					return task;
				}, fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT19", "同 FT4，地面坑坑洼洼，每格随机高 0 或 1：掉在四面高一格的坑里也会跳出来躲", 4 * MINUTE, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 3);
					java.util.Random random = new java.util.Random(5);
					for (int x = -12; x <= 16; x++) {
						for (int z = -12; z <= 12; z++) {
							if ((x != 0 || z != 0) && (x != 4 || Math.abs(z) > 4 || z == 0) && random.nextBoolean()) {
								a.set(x, Arena.SURFACE, z, Blocks.STONE);
							}
						}
					}
					return task;
				}, fought(c -> c.count(Items.OAK_LOG) >= 6)),

				// What the fighting goes by, against the game itself (see FightExam).
				new Scenario("TH1", "从四面射来 1000 支箭，靶子走走停停：每支刚看见就说会不会中、哪一刻中，跟真的对，对上 99% 以上", 10 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, -45, Arena.SURFACE, 0); // (out of it)
					return FightExam.arrows(a, 1000);
				},
						c -> FightExam.said == null ? null : FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("TH2", "僵尸、尸壳、蜘蛛、溺尸、剑骷髅从 12 格外走过来打它：走多快、隔多远打得到，跟从游戏里读的对得上", 4 * MINUTE, (a, bot, me) -> {
					fight(a);
					teleport(bot, a, -45, Arena.SURFACE, 0); // (out of it)
					return FightExam.closing(a, me, List.of(EntityType.ZOMBIE, EntityType.HUSK, EntityType.SPIDER, EntityType.DROWNED, EntityType.WITHER_SKELETON));
				}, c -> FightExam.said == null ? null : FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("TH4", "箭和三叉戟在水里、药水、烈焰弹、恶魂火球：后面 20 刻各飞到哪，算的跟真的差不到 0.05 格", MINUTE, (a, bot, me) -> {
					a.fill(-20, 28, -20, 20, 40, 20, Blocks.WATER);
					teleport(bot, a, -40, Arena.SURFACE, 0);
					return FightExam.flights(a);
				}, c -> FightExam.said == null ? null : FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("TH3", "打架时看脚下的地：60 块乱七八糟的地（坑、台阶、半砖、栅栏、岩浆、仙人掌、火……），每三块有一块满地楼梯，照它说的能站的地方试 24000 步，走成的一步都不悬空、不挤进方块、不碰伤人的", MINUTE, (a, bot, me) -> {
					FightExam.ground(a, bot, 60);
					return null;
				}, c -> FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("GD1", "不关游戏，退出存档再进来：上次开档记下的群系表不能接着用（里面的群系是上次的，跟新的对不上，去哪找方块都说没有）", MINUTE, (a, bot, me) -> null, c -> {
					var before = com.vale.helperbot.game.BiomeHints.table(c.arena().level);
					com.vale.helperbot.HelperBot.readGame(c.arena().level.getServer()); // what opening a world does
					return com.vale.helperbot.game.BiomeHints.table(c.arena().level) != before ? Scenario.Outcome.pass("重新读了") : Scenario.Outcome.fail("还是上次那张");
				}),

				new Scenario("M9", "站在一排栅栏顶上（矿井的支撑架）：能走下来，不卡死", 2 * MINUTE, (a, bot, me) -> {
					// A line of fences with walls of stone beside them: no way off but along the top, or down the end.
					a.fill(3, 41, -3, 3, 41, 3, Blocks.OAK_FENCE);
					a.fill(2, 41, -3, 2, 43, 3, Blocks.STONE);
					a.fill(4, 41, -3, 4, 43, 3, Blocks.STONE);
					bot.teleportTo(a.level, a.origin.getX() + 3.5, 42.5, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					me.setPos(a.origin.getX() + 3.5, Arena.SURFACE, a.origin.getZ() + 12.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.ended() ? (c.logHas("找不到路") ? Scenario.Outcome.fail("卡住了") : Scenario.Outcome.pass("走下来了")) : null),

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

				new Scenario("B6", "放方块的每种拒绝原因（不走路）", MINUTE, (a, bot, me) -> {
					protect(a, 32, 0);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 8);
					return null;
				}, Scenarios::placementReasons),

				// The trip-estimate ruler (docs/archive/TRAVEL_ESTIMATE_PLAN.md, step 0): it measures, and judges only
				// the kernel's own search. Each runs one search from the bot to a cell, on a copy of the world
				// as the background searches have it, with the kernel's estimate and, for comparison, with plain
				// running distance and with the trip estimate in its place: the estimate at the start, what the
				// route found costs, the cells looked at, the time. Passes when the kernel's search finds the
				// way and its estimate at the start isn't above what the way costs.
				new Scenario("TE1", "尺子：陆地空旷，41 格外（只量估计）", 20, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return null;
				}, c -> ruler(c, c.arena().at(40, Arena.SURFACE, 10), false, new LocalPathfinder.Limits(48, 8, 16, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE2", "尺子：地下挖矿，石头里 15 格外的一格（只量估计）", 20, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(14, 0, 6), false, new LocalPathfinder.Limits(24, 16, 16, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE3", "尺子：地下挖矿，往上 10 格、横着 12 格（只量估计）", 20, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(10, 10, -6), false, 0.9, new LocalPathfinder.Limits(24, 16, 16, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE4", "尺子：W34 的水池，岸上到水下 21 格的一格（追击那样的搜索范围）（只量估计）", 20, (a, bot, me) -> {
					a.fill(4, 16, -6, 14, 40, 6, Blocks.WATER);
					teleport(bot, a, 1, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					return null;
				}, c -> ruler(c, c.arena().at(9, 20, -1), false, new LocalPathfinder.Limits(40, 32, 53, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE5", "尺子：跨过 65 格宽的海到对岸：整片看得见的一次搜索，和看不见对岸的小范围（先走一段）（只量估计）", 20, (a, bot, me) -> {
					a.fill(6, 30, -50, 70, 40, 50, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return null;
				}, c -> ruler(c, c.arena().at(76, Arena.SURFACE, 0), false, new LocalPathfinder.Limits(80, 8, 16, Budgets.Route.WAY_NODES),
						LocalPathfinder.LEVELS[0])),

				new Scenario("TE6", "尺子：WB5 那块水洞的原样地形，从气孔去北边 70 多格外（到那一列 16 格内）：整片看得见的一次搜索，和水下第一档的小范围（只量估计）", 20, (a, bot, me) -> {
					if (!a.paste("glow-squid-pocket.bin", 399, -246, WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/glow-squid-pocket.bin");
					}
					teleport(bot, a, 403 - 399, 1 + WB5_DY, -253 + 246);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					hungry(bot, 20, 6);
					return null;
				}, c -> {
					BlockPos far = c.arena().at(380 - 399, WB5_DY, -177 + 246);
					com.vale.helperbot.path.PathGoal near = (w, p, floor) -> {
						double dx = p.getX() - far.getX(), dz = p.getZ() - far.getZ();
						return dx * dx + dz * dz <= 16 * 16;
					};
					// Only reported: from the pocket no one search gets there (it's out only after a breath).
					return ruler(c, far, true, near, false, 0, new LocalPathfinder.Limits(80, 70, 30, Budgets.Route.WAY_NODES),
							LocalPathfinder.WATER_LEVELS[0]);
				}),

				new Scenario("TE7", "尺子：基岩盒子里的干坑，上面隔着 3 格石头是一池水（水面上有空气），目标在水里：只有从干洞往上挖穿顶进水这一条路（只量估计）", 20, (a, bot, me) -> {
					a.fill(-3, 16, -3, 3, 36, 3, Blocks.BEDROCK);
					a.fill(-1, 20, -1, 1, 24, 1, Blocks.STONE); // rock to dig a stair up through
					a.fill(0, 20, 0, 0, 21, 0, Blocks.AIR); // the dry pocket it stands in
					a.fill(-1, 25, -1, 1, 30, 1, Blocks.WATER); // the water over the rock
					a.fill(-1, 31, -1, 1, 33, 1, Blocks.AIR); // and air over the water, to breathe (a search goes in only where it can get out)
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(0, 28, 0), false, new LocalPathfinder.Limits(8, 16, 8, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE11", "尺子：一片海（水面 y=38），海底（y=29）正好切在粗格中间（下半石头、上半水），机器人在海底下 8 格的干洞里，目标在 16 格外的海水中：从干洞往上挖进海、再游过去（只量估计）", 20, (a, bot, me) -> {
					a.fill(-26, 30, -26, 26, 38, 26, Blocks.WATER);
					a.fill(-26, 39, -26, 26, 40, 26, Blocks.AIR); // air over the sea, to breathe
					a.fill(0, 20, 0, 0, 21, 0, Blocks.AIR); // the dry pocket it stands in
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(16, 34, 0), false, 0.8, new LocalPathfinder.Limits(24, 24, 16, Budgets.Movement.LOCK_NODES))),

				// The cost map went on the diagonal past corners no move gets by (docs/archive/SWIM_LIMIT_2026-12-09.md, ①):
				// at a corner where the way round is long, its estimate at the start was a step's.
				new Scenario("TE12", "尺子：基岩里两格斜对着，中间两个墙角是基岩（谁也过不去），只有一条 36 格的走廊绕过去：起点估计不能只算斜着一步（只量估计）", 20, (a, bot, me) -> {
					a.fill(-12, 19, -12, 12, 23, 12, Blocks.BEDROCK);
					a.fill(-8, 20, 0, 0, 21, 0, Blocks.AIR); // from where it stands (0, 20, 0) west,
					a.fill(-8, 20, 0, -8, 21, 10, Blocks.AIR); // south,
					a.fill(-8, 20, 10, 1, 21, 10, Blocks.AIR); // east,
					a.fill(1, 20, 1, 1, 21, 10, Blocks.AIR); // and north to (1, 20, 1): (1, 20, 0) and (0, 20, 1) stay rock
					teleport(bot, a, 0, 20, 0);
					return null;
				}, c -> ruler(c, c.arena().at(1, 20, 1), false, 0.5, new LocalPathfinder.Limits(16, 8, 8, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE13", "尺子：实测的那个墙角（种子 18049787748125，海底 48, 31, -7）：基岩里一根水柱，柱底斜下一格是干洞，中间两个墙角是基岩；从柱底到洞里要游上去、走过一段、下台阶、穿过隧道：起点估计不能只算斜着一步（只量估计）", 20, (a, bot, me) -> {
					a.fill(-14, 8, -4, 4, 32, 14, Blocks.BEDROCK);
					a.fill(-1, 24, -1, 1, 27, 1, Blocks.WATER); // a pool,
					a.fill(-1, 28, -1, 1, 30, 1, Blocks.AIR); // air over it, to breathe (three high: room to jump out),
					a.fill(0, 16, 0, 0, 23, 0, Blocks.WATER); // and a column down from it to (0, 16, 0)
					a.fill(1, 15, 1, 1, 16, 8, Blocks.AIR); // the dry cave: (1, 15, 1), a block down on the diagonal; (1, 16, 0) and (0, 16, 1) stay rock
					// Stairs up from the cave's far end, a block a column, each column open four high (room to jump up).
					for (int k = 0; k <= 13; k++) {
						a.fill(1 - k, 15 + k, 8, 1 - k, 18 + k, 8, Blocks.AIR);
					}
					a.fill(-12, 28, 0, -12, 29, 8, Blocks.AIR); // and from the top of them back to the air over the pool
					a.fill(-12, 28, 0, -2, 29, 0, Blocks.AIR);
					teleport(bot, a, 0, 16, 0);
					return null;
				}, c -> ruler(c, c.arena().at(1, 15, 1), false, 0.5, new LocalPathfinder.Limits(16, 16, 16, Budgets.Movement.LOCK_NODES))),

				// The cost map's swim pass had lost the way back as the way it came (741aa15): a sealed pool's
				// water, no way up of its own, was all too far for a breath, and its estimate said no way.
				new Scenario("TE14", "尺子：W64 的封闭水池（石头里，没有空气），机器人在从草地挖到池顶的竖井底，目标在水里：从井底挖开池顶潜下去（只量估计）", 20, (a, bot, me) -> {
					a.fill(8, 28, -3, 14, 35, 3, Blocks.WATER);
					a.fill(9, 37, -2, 9, Arena.SURFACE - 1, -2, Blocks.AIR); // the shaft down to the pool's roof (9, 36, -2)
					teleport(bot, a, 9, 37, -2);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(12, 30, -2), false, new LocalPathfinder.Limits(16, 16, 16, Budgets.Movement.LOCK_NODES))),

				// The stair dug up checked the window at the cell ahead and ended a block over it: a step out of the
				// window, where the cost map's estimate was the trip estimate's, over (W64, y 37 over a window to 36).
				// The cost map took a block dug where the water comes in for a dry one: a tunnel along the water's
				// edge was its way, a breath at every block and a way on to dig (SWIM_LIMIT 4.2).
				new Scenario("TE16", "尺子：基岩里一个封死的水池（没有空气），旁边一条紧挨着水的石头带，另有一条隔一格基岩、要绕远的石头带；从一头的干洞到另一头：挨着水那条一挖开就进水、头在水下不能接着挖，真正的路是绕远那条，起点估计不能只算挨着水那条，要有路的代价的九成（只量估计）", 20, (a, bot, me) -> {
					a.fill(-2, 18, -5, 14, 25, 3, Blocks.BEDROCK);
					a.fill(1, 19, 1, 11, 24, 2, Blocks.WATER); // the pool, sealed
					a.fill(0, 20, 0, 12, 21, 0, Blocks.STONE); // along the water's edge
					a.fill(0, 20, -3, 12, 21, -3, Blocks.STONE); // the long way, a block of bedrock off
					a.fill(0, 20, -2, 0, 21, -1, Blocks.STONE);
					a.fill(12, 20, -2, 12, 21, -1, Blocks.STONE);
					a.fill(0, 20, 0, 0, 21, 0, Blocks.AIR); // where it stands
					a.fill(12, 20, 0, 12, 21, 0, Blocks.AIR); // where it goes
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(12, 20, 0), false, 0.9, new LocalPathfinder.Limits(16, 8, 8, Budgets.Movement.LOCK_NODES))),

				// What the estimate was told of digging down, by hand, was that water at the feet is the head under: from
				// water a block deep, where the head is out, it had no way down through the bottom.
				new Scenario("TE17", "尺子：站在一格深、四十格宽的水里（头露着），去脚底下那一格：挖开就到，起点估计不能当成挖不动、绕到岸上再挖过来（只量估计）", 20, (a, bot, me) -> {
					a.fill(-20, Arena.SURFACE - 1, -20, 20, Arena.SURFACE - 1, 20, Blocks.WATER);
					a.fill(-20, Arena.SURFACE - 4, -20, 20, Arena.SURFACE - 2, 20, Blocks.STONE);
					teleport(bot, a, 0, Arena.SURFACE - 1, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(0, Arena.SURFACE - 2, 0), false, new LocalPathfinder.Limits(24, 8, 8, Budgets.Movement.LOCK_NODES))),

				// Straight up a block was a block's walk to the estimate, whatever was under it: the bot could rise through the open air.
				// (Not all of it: a block up may be a stair, for all the estimate sees, and takes no jump then.)
				new Scenario("TE18", "尺子：站在一个 3×3、12 格高的基岩空洞底，没有方块，目标在正上方 10 格的台子上，只有旁边一条台阶绕上去：起点估计不能当成在半空直着飘上去（只量估计）", 20, (a, bot, me) -> {
					a.fill(-3, 16, -3, 14, 38, 6, Blocks.BEDROCK);
					a.fill(-1, 20, -1, 1, 32, 1, Blocks.AIR); // the hollow
					a.fill(1, 29, 0, 1, 29, 1, Blocks.BEDROCK); // the ledge in it
					for (int i = 0; i < 10; i++) {
						a.fill(2 + i, 21 + i, 0, 2 + i, 24 + i, 0, Blocks.AIR); // the stair, off from its bottom
					}
					a.fill(11, 30, 1, 11, 31, 3, Blocks.AIR); // and back to the ledge
					a.fill(1, 30, 3, 11, 31, 3, Blocks.AIR);
					a.fill(1, 30, 2, 1, 31, 2, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					return null;
				}, c -> ruler(c, c.arena().at(1, 30, 0), false, 0.75, new LocalPathfinder.Limits(16, 16, 8, Budgets.Movement.LOCK_NODES))),

				// The block it goes up into is the one its head is in: dug out by then, whatever the world has there.
				// (Not all of it: into the target, a block itself, the last one isn't counted.)
				new Scenario("TE19", "尺子：RG4 的泥土柱，从柱底挖一格、垫一格地上去 8 格：起点估计不能说到不了（要进的那格就是自己的头在的那格，早挖开了），也不能当成不垫方块就上去（只量估计）", 20, (a, bot, me) -> {
					a.fill(-4, 10, -4, 4, 30, 4, Blocks.BEDROCK);
					a.fill(0, 12, 0, 0, 13, 0, Blocks.AIR);
					a.fill(0, 14, 0, 0, 24, 0, Blocks.DIRT);
					teleport(bot, a, 0, 12, 0);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.COBBLESTONE, 32);
					return null;
				}, c -> ruler(c, c.arena().at(0, 20, 0), false, 0.85, new LocalPathfinder.Limits(8, 16, 8, Budgets.Movement.LOCK_NODES))),

				// Off an edge and down a block was a way to go whatever was under that: from block to block at a slant it glided
				// down through the open air, down any cliff.
				new Scenario("TE20", "尺子：站在一个 3×3、18 格深的基岩空洞顶上的台子上，目标在洞底，太高不能跳，只有旁边一条台阶绕下去：起点估计不能当成在半空斜着滑下去（只量估计）", 20, (a, bot, me) -> {
					a.fill(-3, 8, -3, 22, 38, 6, Blocks.BEDROCK);
					a.fill(-1, 12, -1, 1, 32, 1, Blocks.AIR); // the hollow
					a.fill(1, 29, 0, 1, 29, 1, Blocks.BEDROCK); // the ledge in it
					for (int i = 0; i < 18; i++) {
						a.fill(2 + i, 13 + i, 0, 2 + i, 16 + i, 0, Blocks.AIR); // the stair, up from its bottom
					}
					a.fill(19, 30, 1, 19, 31, 3, Blocks.AIR); // and back to the ledge
					a.fill(1, 30, 3, 19, 31, 3, Blocks.AIR);
					a.fill(1, 30, 2, 1, 31, 2, Blocks.AIR);
					teleport(bot, a, 1, 30, 0);
					return null;
				}, c -> ruler(c, c.arena().at(-1, 12, 0), false, 0.9, new LocalPathfinder.Limits(24, 8, 24, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE21", "尺子：同 TE20，洞底是两格深的水：直接跳下去，多高都行，起点估计不能当成下不去、要绕台阶（防误判，只量估计）", 20, (a, bot, me) -> {
					a.fill(-3, 8, -3, 22, 38, 6, Blocks.BEDROCK);
					a.fill(-1, 12, -1, 1, 32, 1, Blocks.AIR);
					a.fill(1, 29, 0, 1, 29, 1, Blocks.BEDROCK);
					a.fill(-1, 12, -1, 1, 13, 1, Blocks.WATER);
					for (int i = 0; i < 16; i++) {
						a.fill(2 + i, 15 + i, 0, 2 + i, 18 + i, 0, Blocks.AIR);
					}
					a.fill(17, 30, 1, 17, 31, 3, Blocks.AIR);
					a.fill(1, 30, 3, 17, 31, 3, Blocks.AIR);
					a.fill(1, 30, 2, 1, 31, 2, Blocks.AIR);
					teleport(bot, a, 1, 30, 0);
					return null;
				}, c -> ruler(c, c.arena().at(-1, 13, 0), false, new LocalPathfinder.Limits(24, 8, 24, Budgets.Movement.LOCK_NODES))),

				// A block up or down is a jump or a fall only where the floors are a whole block apart: up stairs, over slabs and a path it isn't.
				new Scenario("TE22", "尺子：一条一格宽的路，十级楼梯方块上去，再走过半砖和土径交替的一段，又从楼梯下来：不用跳也不用落，起点估计不能当成要跳（防误判，只量估计）", 20, (a, bot, me) -> {
					a.fill(-3, 16, -3, 40, 38, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 1, 23, 0, Blocks.AIR);
					var up = Blocks.STONE_STAIRS.defaultBlockState().setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.EAST);
					var down = up.setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.WEST);
					for (int i = 0; i < 10; i++) {
						a.fill(2 + i, 21 + i, 0, 2 + i, 24 + i, 0, Blocks.AIR);
						a.set(2 + i, 20 + i, 0, up);
						a.fill(24 + i, 30 - i, 0, 24 + i, 33 - i, 0, Blocks.AIR);
						a.set(24 + i, 29 - i, 0, down);
					}
					a.fill(12, 30, 0, 23, 33, 0, Blocks.AIR);
					for (int x = 12; x < 24; x++) {
						a.set(x, 30, 0, x % 2 == 0 ? Blocks.STONE_SLAB : Blocks.AIR);
						a.set(x, 29, 0, x % 2 == 0 ? Blocks.STONE : Blocks.DIRT_PATH);
					}
					a.fill(34, 20, 0, 36, 23, 0, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					return null;
				}, c -> ruler(c, c.arena().at(35, 20, 0), false, new LocalPathfinder.Limits(40, 16, 8, Budgets.Movement.LOCK_NODES))),

				// In a slab, a path, soul sand the feet are in its own cell: to the map that was a block to dig, and the way on went by the cell over it.
				new Scenario("TE23", "尺子：站在土径上（脚就在土径那一格里），前面是高出半格的半砖，再往前是一级一级的土径上坡：抬脚就上去了，起点估计不能当成要先把半砖挖掉（防误判，只量估计）", 20, (a, bot, me) -> {
					a.fill(-3, 16, -3, 16, 38, 3, Blocks.BEDROCK);
					a.fill(0, 20, 0, 13, 31, 0, Blocks.AIR);
					a.set(0, 20, 0, Blocks.DIRT_PATH);
					a.set(1, 20, 0, Blocks.STONE);
					a.set(1, 21, 0, Blocks.STONE_SLAB);
					for (int x = 2; x <= 8; x++) {
						a.fill(x, 20, 0, x, 18 + x, 0, Blocks.STONE);
						a.set(x, 19 + x, 0, Blocks.DIRT_PATH);
					}
					a.fill(9, 20, 0, 13, 27, 0, Blocks.STONE);
					bot.teleportTo(a.level, a.origin.getX() + 0.5, 20.9375, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					return null;
				}, c -> ruler(c, c.arena().at(12, 28, 0), false, new LocalPathfinder.Limits(16, 12, 8, Budgets.Movement.LOCK_NODES))),

				// The cost map didn't know what's under its window's lowest row, and took it for a floor (docs/data/low-estimates-2026-12-24.txt).
				new Scenario("TE24", "尺子：20 格宽的大空洞，洞底在窗口底下面 12 格，太高不能跳；对岸有台阶从窗口底那一层上来，真能走的只有旁边一条绕远的走廊：起点估计不能当成掉到窗口底那层、踩着空气走过去（只量估计）", 20, (a, bot, me) -> {
					a.fill(-20, -2, -3, 26, 28, 5, Blocks.BEDROCK);
					a.fill(0, 2, 0, 20, 26, 0, Blocks.AIR); // the cave, its floor 12 under the window's bottom
					a.fill(0, 2, 0, 0, 21, 0, Blocks.BEDROCK); // the ledge it stands on
					for (int i = 0; i <= 8; i++) {
						a.fill(12 + i, 13 + i, 0, 12 + i, 13 + i, 0, Blocks.BEDROCK); // a stair in the air, up from the window's lowest row
					}
					a.fill(-15, 22, 0, -1, 23, 0, Blocks.AIR); // round behind, 15 back
					a.fill(-15, 22, 1, -15, 23, 2, Blocks.AIR);
					a.fill(-15, 22, 2, 20, 23, 2, Blocks.AIR); // and past the cave
					a.fill(20, 22, 1, 20, 23, 1, Blocks.AIR);
					teleport(bot, a, 0, 22, 0);
					return null;
				}, c -> ruler(c, c.arena().at(20, 22, 0), false, 0.9, new LocalPathfinder.Limits(24, 8, 8, Budgets.Movement.LOCK_NODES))),

				// Lava was a floor to the cost map: a lake of it a plain to walk across, for less than a third of any way there was.
				new Scenario("TE26", "尺子：基岩走廊里 20 格宽的岩浆，身上 64 块，只能搭过去：起点估计不能当成踩着岩浆走（只量估计）", 20, (a, bot, me) -> {
					a.fill(-6, 15, -3, 30, 28, 3, Blocks.BEDROCK);
					a.fill(-3, 20, 0, 26, 23, 0, Blocks.AIR);
					a.fill(2, 18, 0, 21, 19, 0, Blocks.LAVA);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.COBBLESTONE, 64);
					return null;
				}, c -> ruler(c, c.arena().at(24, 20, 0), false, 0.9, new LocalPathfinder.Limits(32, 8, 8, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE27", "尺子：同 TE26，没有方块，旁边一条走廊绕三倍远：起点估计是绕的那条（只量估计）", 20, (a, bot, me) -> {
					a.fill(-24, 15, -3, 30, 28, 5, Blocks.BEDROCK);
					a.fill(-20, 20, 0, 26, 23, 0, Blocks.AIR);
					a.fill(2, 18, 0, 21, 19, 0, Blocks.LAVA);
					a.fill(-20, 20, 0, -20, 21, 3, Blocks.AIR);
					a.fill(-20, 20, 3, 26, 21, 3, Blocks.AIR);
					a.fill(26, 20, 0, 26, 21, 3, Blocks.AIR);
					teleport(bot, a, 0, 20, 0);
					return null;
				}, c -> ruler(c, c.arena().at(24, 20, 0), false, 0.9, new LocalPathfinder.Limits(32, 8, 8, Budgets.Movement.LOCK_NODES))),

				// The third block a stair digs, over the head, was left out of the estimate for fear a climb back and forth has it dug already.
				new Scenario("TE25", "尺子：石头里往正上方 12 格，铁镐，没有方块可垫，只能一级一级挖台阶上去（每级挖三块）：起点估计不超过路，也不低于九成（只量估计）", 20, (a, bot, me) -> {
					a.fill(-16, -12, -16, 16, 20, 16, Blocks.STONE);
					a.fill(0, 0, 0, 0, 1, 0, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(0, 12, 0), false, 0.9, new LocalPathfinder.Limits(16, 16, 12, Budgets.Movement.LOCK_NODES))),

				new Scenario("RG0", "问寻路内核：基岩里一片一格宽的石头，基岩墙正好高到窗口顶（出发 y=20，窗口往上 8 格到 28），墙那边是竖井、井底有水，目标在水里：每一步都落在窗口里（只有挖台阶爬到 29 才过得去，窗口里没路）", 20, (a, bot, me) -> {
					a.fill(-10, 16, -1, 8, 34, 1, Blocks.BEDROCK);
					a.fill(-8, 19, 0, 2, 31, 0, Blocks.STONE); // to dig a stair up through
					a.fill(-6, 20, 0, -6, 21, 0, Blocks.AIR); // where it stands
					a.fill(3, 29, 0, 3, 31, 0, Blocks.STONE); // over the wall (bedrock up to 28)
					a.fill(4, 22, 0, 4, 31, 0, Blocks.AIR); // the shaft
					a.fill(4, 20, 0, 4, 21, 0, Blocks.WATER);
					teleport(bot, a, -6, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> {
					var limits = new LocalPathfinder.Limits(16, 8, 16, Budgets.Movement.LOCK_NODES);
					var r = searchFor(c, c.arena().at(4, 20, 0), limits);
					BlockPos from = c.bot().blockPosition();
					for (var st : r.steps()) {
						BlockPos t = st.to();
						if (Math.abs(t.getX() - from.getX()) > limits.radiusXZ() || Math.abs(t.getZ() - from.getZ()) > limits.radiusXZ()
								|| t.getY() - from.getY() > limits.up() || from.getY() - t.getY() > limits.down()) {
							return Scenario.Outcome.fail("有一步落在窗口外：" + describe(c, r));
						}
					}
					return Scenario.Outcome.pass(r.steps().isEmpty() ? "窗口里没路" : "都在窗口里：" + describe(c, r));
				}),

				// Where the goal holds under water, the cost map said 0 to a node with too little air to do the work
				// there and get back: the search turned it down at every air round the goal (SWIM_LIMIT ③).
				new Scenario("TE15", "尺子：露天水池底（水面下 16 格），机器人就在目标旁边，到了要干 80 刻的活，气只剩 150：干完回不去，得先上去换气再回来；起点估计不能是“已经到了”的 0，也不能超过路的代价（只量估计）", 20, (a, bot, me) -> {
					a.fill(0, 25, -4, 8, Arena.SURFACE - 1, 4, Blocks.WATER);
					teleport(bot, a, 4, 25, 0);
					return null;
				}, c -> {
					BotPlayer bot = c.bot();
					bot.setAirSupply(150);
					BlockPos t = c.arena().at(4, 25, 0);
					var limits = new LocalPathfinder.Limits(16, 24, 16, Budgets.Movement.LOCK_NODES);
					var world = com.vale.helperbot.path.Snapshot.around(c.arena().level, bot.blockPosition(), limits, true);
					var air = com.vale.helperbot.path.Air.profile(bot, true, 80, com.vale.helperbot.path.Air.sprintBlocks(bot));
					com.vale.helperbot.path.PathGoal goal = com.vale.helperbot.path.PathGoal.withReach((w, p, f) -> p.distSqr(t) <= 9, 3);
					var search = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, Mode.spareHealth(bot.getHealth()), bot.blockPosition(), bot.getY(),
							goal, t, false, limits, com.vale.helperbot.path.Avoided.NONE, air, LocalPathfinder.NO_ROUTE, false, null, false);
					while (!search.step(1_000_000_000L)) {
						// on this thread, to the end
					}
					var r = search.result();
					double estimate = search.startEstimate();
					String what = String.format(java.util.Locale.ROOT, "起点估计 %.1f，%s，路的代价 %.1f，看了 %d 格", estimate,
							r.reachesGoal() ? "找到 " + r.steps().size() + " 步" : "没找到", search.cost(), search.nodes());
					return !r.reachesGoal() ? Scenario.Outcome.fail("没找到路：" + what)
							: estimate <= 0 ? Scenario.Outcome.fail("起点估计说已经到了：" + what)
							: estimate > search.cost() * 1.05 + 1 ? Scenario.Outcome.fail("起点估计比路的代价还大：" + what)
							: Scenario.Outcome.pass(what);
				}),

				new Scenario("RG1", "问寻路内核：湖边岸里的煤（离水一格，在土里），机器人在湖里：路线挖下去站在煤旁边挖它，不把煤当路上的方块挖穿（实测：判断站位看的是现在的世界，路线自己刚挖开的井还当是土、挡着视线，煤上面那格不算站位，路线把煤挖穿，站到它原来的位置下面去）", 20, (a, bot, me) -> {
					a.fill(-7, 36, -3, -1, 40, 3, Blocks.WATER); // a lake in the plain, open to the sky
					a.set(1, 38, 0, Blocks.COAL_ORE); // in the bank, a block in from the water
					teleport(bot, a, -2, 39, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> {
					BlockPos ore = c.arena().at(1, 38, 0);
					var r = mineRoute(c, ore);
					if (!r.reachesGoal()) {
						return Scenario.Outcome.fail("内核说到不了");
					}
					for (var st : r.steps()) {
						if (st.toBreak().contains(ore)) {
							return Scenario.Outcome.fail("路线把煤当路上的方块挖了：" + describe(c, r));
						}
					}
					return Scenario.Outcome.pass("站在 " + describe(c, r));
				}),

				new Scenario("RG2", "问寻路内核：岸里一口竖井往下挖，井的下半截紧贴着顶上盖住的水（挖开就进水），煤在井底下：只有站在下半截才够得着，头都在水里，判到不了（实测：判断站位看的是现在的世界，井里那几格还是土，说头在水外；挖下去，水灌进来，总闸不让挖，白跑一趟）", 20, (a, bot, me) -> {
					a.fill(-8, 30, -4, 8, 40, 4, Blocks.BEDROCK);
					a.fill(-7, 35, -3, -1, 38, 3, Blocks.WATER); // water under a roof, open to the sky at its far end
					a.fill(-7, 39, -3, -7, 40, 3, Blocks.AIR);
					a.fill(0, 35, 0, 0, 40, 0, Blocks.DIRT); // where to dig down, by the water from 38 down
					a.set(0, 34, 0, Blocks.COAL_ORE); // under it: in reach from 37 down, not from 38
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> {
					var r = mineRoute(c, c.arena().at(0, 34, 0));
					return r.reachesGoal() ? Scenario.Outcome.fail("内核说能到：" + describe(c, r)) : Scenario.Outcome.pass("判到不了");
				}),

				new Scenario("RG4", "问寻路内核：基岩里一根一格宽的泥土柱，机器人在柱底的小空间里，目标在柱子上头：挖开头顶、垫脚、再挖，一格格上去（走法以前看的是原来的世界：头顶自己刚挖开的那格还当是泥土，垫了一格就上不去了，说到不了）", 20, (a, bot, me) -> {
					a.fill(-4, 10, -4, 4, 30, 4, Blocks.BEDROCK);
					a.fill(0, 12, 0, 0, 13, 0, Blocks.AIR);
					a.fill(0, 14, 0, 0, 24, 0, Blocks.DIRT);
					teleport(bot, a, 0, 12, 0);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.COBBLESTONE, 32);
					return null;
				}, c -> {
					var r = searchFor(c, c.arena().at(0, 20, 0), LocalPathfinder.LEVELS[0]);
					if (!r.reachesGoal()) {
						return Scenario.Outcome.fail("内核说到不了");
					}
					long laid = r.steps().stream().filter(st -> st.place() != null).count();
					return laid == 8 ? Scenario.Outcome.pass("垫 8 格上去") : Scenario.Outcome.fail("垫了 " + laid + " 格，该是 8 格：" + describe(c, r));
				}),

				new Scenario("RG5", "问寻路内核：机器人浮在 5 格深的小池塘里，岸边的草方块伸手就够得着：脚不着地挖得慢 5 倍，先上岸再挖更快（以前够得着就算到了，浮着挖一块 90 刻）", 20, (a, bot, me) -> {
					a.fill(-1, 36, -1, 1, 40, 1, Blocks.WATER);
					teleport(bot, a, 0, 40, 0);
					return null;
				}, c -> {
					var r = mineRoute(c, c.arena().at(2, 40, 0));
					if (!r.reachesGoal()) {
						return Scenario.Outcome.fail("内核说到不了");
					}
					BlockPos end = r.steps().isEmpty() ? c.bot().blockPosition() : r.steps().get(r.steps().size() - 1).to();
					return c.arena().level.getFluidState(end).isEmpty() ? Scenario.Outcome.pass(r.steps().size() + " 步，上岸挖") : Scenario.Outcome.fail("浮在水里挖：" + r.steps().size() + " 步");
				}),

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
				}),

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

				// The same question, asked of the steps ahead (MovementController#aheadChanged).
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

				new Scenario("RG6", "问寻路内核：从上面挖穿一格泥土，掉进基岩里灌满水的弯弯曲曲的水道（上下两层来回绕），目标在下层的尽头，就在挖开的口子正下方 5 格，游过去要绕 36 格：到了就回不来，判到不了（以前回口子按直线算，不管中间的基岩）", 20, (a, bot, me) -> {
					a.fill(-4, 12, -4, 8, 30, 8, Blocks.BEDROCK);
					a.fill(0, 24, 0, 0, 26, 0, Blocks.AIR);
					a.set(0, 23, 0, Blocks.DIRT);
					for (int y : new int[]{21, 17}) {
						for (int x = 0; x <= 4; x += 2) {
							a.fill(x, y, 0, x, y + 1, 4, Blocks.WATER);
						}
						a.fill(0, y, 4, 2, y + 1, 4, Blocks.WATER);
						a.fill(2, y, 0, 4, y + 1, 0, Blocks.WATER);
					}
					a.fill(4, 17, 4, 4, 22, 4, Blocks.WATER); // down from the one level to the other
					teleport(bot, a, 0, 24, 0);
					return null;
				}, c -> {
					var limits = new LocalPathfinder.Limits(16, 4, 8, 100_000);
					var r = searchFor(c, c.arena().at(0, 17, 0), limits);
					if (r.reachesGoal()) {
						double t = r.ticks().stream().mapToDouble(Double::doubleValue).sum();
						return Scenario.Outcome.fail("内核说能到：" + r.steps().size() + " 步，" + Math.round(t) + " 刻，到了还剩 " + r.air().get(r.air().size() - 1) + " 刻的气，回去一样远");
					}
					// On the first level it can still turn back: that far it's let go.
					return searchFor(c, c.arena().at(2, 21, 2), limits).reachesGoal() ? Scenario.Outcome.pass("到不了；绕过第一个弯能到") : Scenario.Outcome.fail("绕过第一个弯也说到不了");
				}),

				new Scenario("RG7", "问寻路内核：基岩里封死的一池水，只能从旁边的干洞横着挖穿两格泥土进去，目标在水里 6 格：从自己挖开的侧口能回来换气，能到（以前只认从上面挖穿的口子）", 20, (a, bot, me) -> {
					a.fill(-4, 16, -4, 12, 30, 4, Blocks.BEDROCK);
					a.fill(0, 20, 0, 0, 21, 0, Blocks.AIR);
					a.fill(1, 20, 0, 1, 21, 0, Blocks.DIRT);
					a.fill(2, 20, 0, 9, 21, 0, Blocks.WATER);
					teleport(bot, a, 0, 20, 0);
					return null;
				}, c -> {
					var r = searchFor(c, c.arena().at(7, 20, 0), new LocalPathfinder.Limits(16, 4, 4, 100_000));
					return r.reachesGoal() ? Scenario.Outcome.pass(r.steps().size() + " 步") : Scenario.Outcome.fail("内核说到不了");
				}),

				new Scenario("RG8", "问寻路内核：基岩封顶的一片水，两格高，只有一角露天，目标在斜对角 16×16 格外：斜着游过去，也斜着游得回来，能到（以前换气表不会水平斜着游，回来按拐直角算，多四成，说到不了）", 20, (a, bot, me) -> {
					a.fill(-20, 18, -20, 2, 24, 2, Blocks.BEDROCK);
					a.fill(-18, 20, -18, 0, 21, 0, Blocks.WATER);
					a.fill(0, 22, 0, 0, 24, 0, Blocks.AIR);
					teleport(bot, a, 0, 21, 0);
					return null;
				}, c -> {
					var r = searchFor(c, c.arena().at(-16, 20, -16), new LocalPathfinder.Limits(20, 4, 4, Budgets.Movement.LOCK_NODES));
					return r.reachesGoal() ? Scenario.Outcome.pass(r.steps().size() + " 步") : Scenario.Outcome.fail("内核说到不了");
				}),

				new Scenario("RG9", "问寻路内核：一片真的海（从实测存档复制，scenes/kind2-big.bin，种子 18049787748125），从岸上去 42 格深、鱿鱼待的水洞：直着潜下去一口气不够，能从另一头挖下去、游进去，100 万格以内要找到（以前代价图说“直着潜下去就到”，在海里试满上限，什么也没找到：实测里撞上限的大头）", 60, (a, bot, me) -> {
					if (!a.paste("kind2-big.bin", seaX(a), seaZ(a), WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/kind2-big.bin");
					}
					teleport(bot, a, 70 - seaX(a), 62 + WB5_DY, -106 - seaZ(a));
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.DIRT, 52);
					give(bot, Items.COBBLESTONE, 8);
					return null;
				}, c -> {
					var r = searchFor(c, c.arena().at(52 - seaX(c.arena()), 20 + WB5_DY, -168 - seaZ(c.arena())), new LocalPathfinder.Limits(94, 32, 74, Budgets.Movement.LOCK_NODES));
					return r.reachesGoal() ? Scenario.Outcome.pass(r.steps().size() + " 步，" + Math.round(r.ticks().stream().mapToDouble(Double::doubleValue).sum()) + " 刻") : Scenario.Outcome.fail("没找到");
				}),

				new Scenario("RG12", "问寻路内核：同 RG9，饿着、不能冲刺：100 万格以内想得到路（以前代价图在窗口底那层踩着空气走，要 118 万格）", MINUTE, (a, bot, me) -> {
					if (!a.paste("kind2-big.bin", seaX(a), seaZ(a), WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/kind2-big.bin");
					}
					teleport(bot, a, 70 - seaX(a), 62 + WB5_DY, -106 - seaZ(a));
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.DIRT, 52);
					give(bot, Items.COBBLESTONE, 8);
					return null;
				}, c -> {
					c.bot().getFoodData().setFoodLevel(com.vale.helperbot.rules.GameFacts.SPRINT_FOOD);
					var search = searched(c, c.arena().at(52 - seaX(c.arena()), 20 + WB5_DY, -168 - seaZ(c.arena())), new LocalPathfinder.Limits(94, 32, 74, Budgets.Movement.LOCK_NODES));
					return search.result().reachesGoal() ? Scenario.Outcome.pass(search.result().steps().size() + " 步，看了 " + search.nodes() + " 格")
							: Scenario.Outcome.fail("没找到，看了 " + search.nodes() + " 格");
				}),

				new Scenario("RG10", "问寻路内核：真的海底（从实测存档复制，scenes/slow.bin，种子 18049787748125），路线自己挖过口子、又堵掉原来出路的水里，4 万格以内往远处去：20 秒以内想完（实测：从这种水里出去要多久，每问一次都从头找一遍，4.6 万次，想了 58 秒）", 120, (a, bot, me) -> {
					int x = wholeTiles(a.origin.getX(), 109), z = wholeTiles(a.origin.getZ(), 10);
					if (!a.paste("slow.bin", x, z, -10)) {
						throw new IllegalStateException("没有地形文件 scenes/slow.bin");
					}
					teleport(bot, a, 109 - x, 1, 10 - z);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 120);
					return null;
				}, c -> {
					BotPlayer bot = c.bot();
					bot.setAirSupply(300);
					BlockPos target = c.arena().at(-32 - wholeTiles(c.arena().origin.getX(), 109), 75, -wholeTiles(c.arena().origin.getZ(), 10));
					var limits = LocalPathfinder.LEVELS[0];
					com.vale.helperbot.path.PathGoal goal = com.vale.helperbot.path.PathGoal.withReach((w, p, f) -> Math.abs(p.getX() - target.getX()) <= 3 && Math.abs(p.getZ() - target.getZ()) <= 3, 3);
					long start = System.nanoTime();
					var search = searched(c, target, goal, true, limits, true);
					double seconds = (System.nanoTime() - start) / 1e9;
					String what = String.format(java.util.Locale.ROOT, "%.1f 秒，看了 %d 格，气不够不走的 %d 步，路线 %d 步，代价 %.1f", seconds, search.nodes(), search.airRejected(), search.result().steps().size(), search.cost());
					return search.airRejected() < 1000 ? Scenario.Outcome.fail("没怎么碰到要查气的水，地形不对：" + what)
							: seconds <= 20 ? Scenario.Outcome.pass(what) : Scenario.Outcome.fail("想太久：" + what);
				}),

				new Scenario("RG11", "问寻路内核：真的海（同 RG9），从岸上去旁边 55 格深的地底：找得到，代价图在水下不留没用的记录（一样近、憋气撑得更短的那些；以前留着，160 万条，海边找陆地的路大半时间花在这）", 60, (a, bot, me) -> {
					if (!a.paste("kind2-big.bin", seaX(a), seaZ(a), WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/kind2-big.bin");
					}
					teleport(bot, a, -48 - seaX(a), 72 + WB5_DY, -106 - seaZ(a));
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.DIRT, 60);
					return null;
				}, c -> {
					BotPlayer bot = c.bot();
					BlockPos target = c.arena().at(-30 - seaX(c.arena()), 17 + WB5_DY, -160 - seaZ(c.arena()));
					var limits = new LocalPathfinder.Limits(86, 32, 87, Budgets.Movement.LOCK_NODES);
					com.vale.helperbot.path.PathGoal goal = com.vale.helperbot.path.PathGoal.withReach((w, p, f) -> p.distSqr(target) <= 9, 3);
					var search = searched(c, target, goal, false, limits, true);
					var r = search.result();
					String what = String.format(java.util.Locale.ROOT, "%d 步，代价 %.1f，看了 %d 格，图里 %d 条，画图 %.1f 秒", r.steps().size(), search.cost(), search.nodes(), search.mapWays(), search.mapMillis() / 1000);
					return !r.reachesGoal() ? Scenario.Outcome.fail("没找到：" + what)
							: search.mapWays() > 1_000_000 ? Scenario.Outcome.fail("图里没用的记录太多：" + what) : Scenario.Outcome.pass(what);
				}),

				new Scenario("W74", "石头里的一小格水，头顶一块石头，正东两格外有一列通到空气的水，中间隔着石头：挪不过去就挖头顶浮上去（实测淹死：贴着墙，“南北挪 0 格”当成挪成了，每刻都算在动，泡了 50 多秒也不挖）", MINUTE, (a, bot, me) -> {
					a.fill(2, 35, -3, 10, 40, 3, Blocks.STONE);
					a.fill(5, 38, 0, 5, 39, 0, Blocks.WATER);
					a.fill(7, 38, 0, 7, 40, 0, Blocks.WATER);
					teleport(bot, a, 5, 38, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return null;
				}, Scenarios::gotOut),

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
				}, Scenarios::gotOut),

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

				new Scenario("W73", "地下湖，湖上有空气，头顶 25 格土石，机器人就在湖边，海带在 4 格外、水下：去拿，不说附近没有（做 W72 时碰到：从地面挖下去的时间也被算成憋着气，一口气干不完，就当没有这个来源）", MINUTE, (a, bot, me) -> {
					a.fill(0, 10, -2, 10, 15, 2, Blocks.AIR);
					a.fill(2, 7, -2, 10, 10, 2, Blocks.WATER);
					a.set(5, 7, 0, Blocks.KELP);
					teleport(bot, a, 1, 10, 0);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> c.bot().getHealth() > 12, "淹着了")),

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

				new Scenario("TE8", "尺子：TE2 的矿洞，搜一次，再把这条路当“上一条路”（代价打五折）搜第二次：第二次的估计也不超过路的代价（只量估计）", 20, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, Scenarios::favoredRuler),

				new Scenario("TE9", "尺子：W21 的竖井（5×5、30 格深，半中间有岩石檐，一边有瀑布），从地面到井底下的钻石（只量估计）", 20, (a, bot, me) -> {
					a.fill(18, 10, -2, 22, 40, 2, Blocks.AIR);
					a.fill(18, 25, -2, 19, 26, 2, Blocks.STONE);
					a.set(22, 40, 0, Blocks.WATER);
					a.set(20, 9, 0, Blocks.DIAMOND_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> ruler(c, c.arena().at(20, 9, 0), false, new LocalPathfinder.Limits(52, 32, 64, Budgets.Movement.LOCK_NODES))),

				new Scenario("TE10", "尺子：地下（y=0，离地面 41 格）的小洞，同一高度 50 格外的一格，铁镐，没方块：第一档窗口看不到目标，“先走一段”往前挖，不往上爬（地面再挖下来要挖 80 多级台阶）（只量估计）", 20, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, c -> {
					BotPlayer bot = c.bot();
					BlockPos from = bot.blockPosition();
					BlockPos target = c.arena().at(50, 0, 0);
					var limits = LocalPathfinder.LEVELS[0];
					var world = com.vale.helperbot.path.Snapshot.around(c.arena().level, from, limits, false);
					var air = com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot));
					var search = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, Mode.spareHealth(bot.getHealth()),
							from, bot.getY(), (w, p, floor) -> p.equals(target), target, false, limits, com.vale.helperbot.path.Avoided.NONE, air, LocalPathfinder.NO_ROUTE);
					while (!search.step(1_000_000_000L)) {
						// on this thread, to the end
					}
					var steps = search.result().steps();
					if (steps.isEmpty()) {
						return Scenario.Outcome.fail("一步也没有");
					}
					BlockPos end = steps.get(steps.size() - 1).to();
					var travel = new com.vale.helperbot.path.TravelEstimate(world, bot.getInventory(), Mode.NORMAL, target, false);
					String said = String.format(java.util.Locale.ROOT, "先走一段 %d 步，停在 %s（往上 %d 格、往前 %d 格），近了 %.1f 格；从起点的估计 %.0f",
							steps.size(), end.toShortString(), end.getY() - from.getY(), end.getX() - from.getX(), search.progressBlocks(), travel.ticks(from));
					return end.getY() - from.getY() > 3 ? Scenario.Outcome.fail("往上爬了：" + said) : Scenario.Outcome.pass(said);
				}),

				// 2026-11-10 player's log (the Nether, a lava lake by a cliff, a few blocks in the bag):
				// "规划出 5 步（先走一段，方块不够）" over and over for two minutes, getting nowhere.
				new Scenario("PP1", "沟太宽、身上方块不够搭过去，远处的目标：寻路说的“近了多少”要按真正返回的那段路算（只寻路）", MINUTE, (a, bot, me) -> {
					a.fill(7, 19, -70, 14, 40, 70, Blocks.BEDROCK); // walls and floor it can't dig through
					a.fill(8, 20, -70, 13, 40, 70, Blocks.AIR); // a ravine 6 wide, 21 deep, past any window's sides
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					return null;
				}, Scenarios::partialProgress),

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
				}, Scenarios::wayRound),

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
				}, Scenarios::askedAgain),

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
				}, Scenarios::roundTheEdge),

				// The same, but a chasm instead of lava: over air it may bridge, so partial routes that
				// run out of blocks half way across come back from every search.
				new Scenario("PP3", "比 ±64 还宽的深沟挡住 400 格外的目标，身上 2 块圆石：绕过去，不在沟边来回走，也不放弃", 3 * MINUTE, (a, bot, me) -> {
					a.fill(7, 0, -100, 91, Arena.SURFACE - 1, 100, Blocks.BEDROCK); // walls and floor it can't dig through
					a.fill(8, 1, -100, 90, Arena.SURFACE - 1, 100, Blocks.AIR); // 83 wide, 201 long, 40 deep
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					give(bot, Items.BREAD, 16);
					return farTrip(a.at(400, Arena.SURFACE, 0), Mode.NORMAL);
				}, Scenarios::roundTheEdge),

				// The player asked: and with nothing at all down there?
				new Scenario("PP7", "同 PP3，沟底是虚空：绕过去，不站在边上等着跳", 3 * MINUTE, (a, bot, me) -> {
					a.fill(7, 0, -100, 91, Arena.SURFACE - 1, 100, Blocks.BEDROCK);
					a.fill(8, a.level.getMinY(), -100, 90, Arena.SURFACE - 1, 100, Blocks.AIR);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 2);
					give(bot, Items.BREAD, 16);
					return farTrip(a.at(400, Arena.SURFACE, 0), Mode.NORMAL);
				}, Scenarios::roundTheEdge),

				// The player's world itself: run with -Seed -8287987321081270424 (新的世界 (2)), whose Nether this
				// is, block for block as generated. From where the player found it (a fortress, by the log)
				// towards the next one, with no blocks to build with.
				new Scenario("NE6", "地狱里要末影珍珠，站在末影人很少刷的群系（下界荒地或灵魂沙峡谷），附近有诡异森林：去诡异森林，不原地等（玩家报告）", MINUTE, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> warped =
							b -> b.is(net.minecraft.world.level.biome.Biomes.WARPED_FOREST);
					java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> poor =
							b -> b.is(net.minecraft.world.level.biome.Biomes.NETHER_WASTES) || b.is(net.minecraft.world.level.biome.Biomes.SOUL_SAND_VALLEY);
					var forest = nether.findClosestBiome3d(warped, new BlockPos(0, 64, 0), 2000, 32, 32);
					var start = forest == null ? null : nether.findClosestBiome3d(poor, forest.getFirst(), 400, 8, 16);
					PLAN_RESULT[0] = forest == null ? "2000 格内没有诡异森林" : start == null ? "诡异森林旁边没有下界荒地或灵魂沙峡谷" : null;
					if (PLAN_RESULT[0] != null) {
						return null;
					}
					// Somewhere to stand there, in that biome.
					BlockPos at = null;
					BlockPos c0 = start.getFirst();
					search:
					for (int r = 0; r <= 24; r += 4) {
						for (int dx = -r; dx <= r; dx += 4) {
							for (int dz = -r; dz <= r; dz += 4) {
								nether.getChunk((c0.getX() + dx) >> 4, (c0.getZ() + dz) >> 4); // generated and loaded
								for (int y = 110; y > 32; y--) {
									BlockPos q = new BlockPos(c0.getX() + dx, y, c0.getZ() + dz);
									if (!Double.isNaN(com.vale.helperbot.path.Foothold.floorHeight(nether, q)) && poor.test(nether.getBiome(q))
											&& !nether.getBlockState(q.below()).is(Blocks.LAVA)) {
										at = q;
										break search;
									}
								}
							}
						}
					}
					if (at == null) {
						PLAN_RESULT[0] = "那一片没有能站的地方";
						return null;
					}
					PLAN_RESULT[1] = nether.getBiome(at).unwrapKey().map(k -> k.identifier().getPath()).orElse("?") + " " + at.toShortString()
							+ "，诡异森林在 " + forest.getFirst().toShortString();
					bot.teleportTo(nether, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, 20 * 600, 4));
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.ENDER_PEARL, 4, Mode.NORMAL);
				}, c -> {
					if (PLAN_RESULT[0] != null) {
						return Scenario.Outcome.fail(PLAN_RESULT[0]);
					}
					if (c.logHas("在这里等它们刷出来")) {
						return Scenario.Outcome.fail("原地等末影人（" + PLAN_RESULT[1] + "）");
					}
					if (c.logHas("找（warped_forest）") || c.logHas("盯上了 末影人")) {
						return Scenario.Outcome.pass("去找了（" + PLAN_RESULT[1] + "）");
					}
					return c.ended() ? Scenario.Outcome.fail("没去找就结束了（" + PLAN_RESULT[1] + "）") : null;
				}),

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

				new Scenario("W38", "去对岸，水塘绕一下就过去了：走陆地，不游泳", 2 * MINUTE, (a, bot, me) -> {
					// Swimming takes about twice as long a block as walking: real time alone keeps it on land.
					a.fill(8, 38, -3, 13, 40, 3, Blocks.WATER);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 18.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.bot().isInWater() ? Scenario.Outcome.fail("下水了")
						: c.ended() ? Scenario.Outcome.pass("绕过去了") : null),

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

				new Scenario("W71", "W34 的水池，发光鱿鱼定在两个搜索曾经说法不一的那一点（8.17, 20.54, -1.33）：在同一份世界上，找路（不挖的洪水）和 A* 对“能不能打到它”说法一致，A* 在两种搜索范围里也一样（查 W34 时发现：A* 同一档气只留最便宜的一条，把气够的路顶掉了）（只查搜索）", 20, (a, bot, me) -> {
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
					var boxLimits = new LocalPathfinder.Limits(24, 10, 40, Budgets.Route.WAY_NODES);
					// As RouteSearch#startLocked: the bot and the target, and the margin round them.
					int across = Math.max(Math.abs(at.getX() - from.getX()), Math.abs(at.getZ() - from.getZ()));
					var lockLimits = new LocalPathfinder.Limits(across + Budgets.Route.LOCK_MARGIN, Math.max(0, at.getY() - from.getY()) + Budgets.Route.LOCK_MARGIN,
							Math.max(0, from.getY() - at.getY()) + Budgets.Route.LOCK_MARGIN, Budgets.Movement.LOCK_NODES);
					var around = com.vale.helperbot.path.Snapshot.around(c.arena().level, from, lockLimits, true);
					String[] names = {"洪水", "A*", "A*（追击那样的搜索范围）"};
					LocalPathfinder[] searches = {
							new LocalPathfinder(box, tools, Mode.NORMAL, spare, from, bot.getY(), goal, at, false, boxLimits,
									com.vale.helperbot.path.Avoided.NONE, air, p -> false, true, null, true),
							new LocalPathfinder(box, tools, Mode.NORMAL, spare, from, bot.getY(), goal, at, false, boxLimits,
									com.vale.helperbot.path.Avoided.NONE, air, p -> false, true, null, false),
							new LocalPathfinder(around, tools, Mode.NORMAL, spare, from, bot.getY(), goal, at, false, lockLimits,
									com.vale.helperbot.path.Avoided.NONE, air, p -> false, true, null, false)};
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

				new Scenario("W52", "5 根海带在封死的水洞里，从地面能挖进去：洪水不算挖，再查一次，挖进去拿", 3 * MINUTE, (a, bot, me) -> {
					a.fill(8, 30, -3, 16, 36, 3, Blocks.WATER);
					for (int x = 9; x < 16; x += 2) {
						a.set(x, 30, 0, Blocks.KELP);
					}
					a.set(12, 30, 2, Blocks.KELP);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.KELP, 1, Mode.NORMAL);
				}, Scenario.has(Items.KELP, 1, c -> !c.logHas("都到不了"), "说到不了")),

				new Scenario("W53", "岸上有条小河挡路：照常游过去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 36, -60, 15, 40, 60, Blocks.WATER);
					a.set(18, 40, 0, Blocks.GRASS_BLOCK);
					me.teleportTo(a.level, a.origin.getX() + 25.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.ended() ? Scenario.Outcome.pass("过去了") : null),

				new Scenario("W54", "鳕鱼在封死的水洞里，从地面能挖进去（玩家报告）：挖进去打", 3 * MINUTE, (a, bot, me) -> {
					a.fill(8, 34, -2, 12, 37, 2, Blocks.WATER);
					a.spawn(EntityType.COD, 10, 35, 0);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COD, 1, Mode.NORMAL);
				}, Scenario.has(Items.COD, 1)),

				new Scenario("W55", "一片 120 格见方、30 格深的海，海带都封在水下的石盒里：一次搜完要多久（看说明里的时间）", 3 * MINUTE, (a, bot, me) -> {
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
					int at = c.log().indexOf("一次搜完");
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

				new Scenario("W59", "海带比人低，但要翻过比人高 12 格的墙：先看的那段高度里没有路，接着往高处看，翻过去拿到", 3 * MINUTE, (a, bot, me) -> {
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

				// The flood takes what costs the least air, however far: looking over the wall from the start it went for the kelp there.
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
						? Scenario.Outcome.pass("游上来了") : c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null),

				new Scenario("W62", "人在海面，要的煤埋在岸边地下很深（玩家报告：反复潜到海底）：不下潜，上岸再挖", 6 * MINUTE, (a, bot, me) -> {
					a.fill(4, 28, -30, 70, 40, 30, Blocks.WATER);
					a.set(0, 10, 0, Blocks.COAL_ORE);
					teleport(bot, a, 14, 40, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					WET[0] = false;
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, Scenario.has(Items.COAL, 1, c -> !(WET[0] |= c.bot().movement().headUnderwater() && c.bot().getY() < 39), "潜下去了")),

				seaMine("W63", "玩家在大海底下封闭的矿洞里，岸在 60 格外：不下潜，从岸上挖过去（以前只看框外 32 格，看不到岸，说过不去）", Blocks.STONE,
						c -> c.ended() ? c.bot().getY() < 30 ? Scenario.Outcome.pass("从岸上挖过来了") : Scenario.Outcome.fail("任务结束了，没到") : null),

				seaMine("W76", "同上，矿洞外面一圈基岩（真到不了）：放大再看一次，还是没有，就说明，在上面等，不下潜", Blocks.BEDROCK,
						c -> c.ticks() > 800 && c.logHas("过不去") ? Scenario.Outcome.pass("说明了，在上面等") : c.ended() ? Scenario.Outcome.fail("任务结束了") : null),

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
				}),

				new Scenario("F1", "装一桶水：地面上，9 格外有个小水池（血不多）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 39, 4, 12, 40, 6, Blocks.WATER); // a pond 3x3, 2 deep, in the grass
					teleport(bot, a, 1, Arena.SURFACE, 0);
					bot.setHealth(8);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.WATER_BUCKET, 1, c -> !c.logHas("找不到路"), "说找不到路")),

				new Scenario("F2", "装一桶水：在地下小坑里，水池在斜上方（玩家报告）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 39, 4, 12, 40, 6, Blocks.WATER);
					// A pocket it dug, under the ground and beside the pond, a block lower than its bottom.
					a.fill(8, 37, 5, 8, 38, 5, Blocks.AIR);
					teleport(bot, a, 8, 37, 5);
					bot.setHealth(8);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 32);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.WATER_BUCKET, 1, c -> !c.logHas("找不到路"), "说找不到路"))
		);
	}

	/**
	 * A stone cliff 20 high (x 10..20, top at y=60) with a spring in its face: one source block in a
	 * notch at y=58 pours out and down the face as a single sheet, one block thick, into a puddle.
	 */
	private static void cliffWithWaterfall(Arena a) {
		a.fill(10, 41, -6, 20, 60, 6, Blocks.STONE);
		a.set(10, 58, 0, Blocks.WATER);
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

	/** N1: [0] the impostor, [1] the golem with the bot's name. */
	private static final net.minecraft.world.entity.Entity[] NAME_TEST = new net.minecraft.world.entity.Entity[2];

	private static final net.minecraft.world.entity.Entity[] ZONE_HUSK = new net.minecraft.world.entity.Entity[1];
	private static final int[] ZONE_TARGETED = {0};
	private static final int[] ZONE_COUNT = {0};

	/** 13 by 13 protected chunks (past the view distance of these tests), walls making dead ends to the east and north. */
	private static void zoneWithDeadEnds(Arena a) {
		for (int cx = -6; cx <= 6; cx++) {
			for (int cz = -6; cz <= 6; cz++) {
				protect(a, cx * 16, cz * 16);
			}
		}
		// A pocket open to the west only: the nearest edges of the area, east and north, are behind its wall.
		a.fill(40, 41, -40, 40, 44, 40, Blocks.STONE);
		a.fill(-20, 41, -40, 40, 44, -40, Blocks.STONE);
		a.fill(-20, 41, 40, 40, 44, 40, Blocks.STONE);
	}

	/** Has its head been under water in this scene (see the scenes that check on it)? */
	private static final boolean[] WET = new boolean[1];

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

	/** A ruler scene (TE) to one cell: see the other {@code ruler}. */
	private static Scenario.Outcome ruler(Scenario.Context c, BlockPos target, boolean horizontalOnly, LocalPathfinder.Limits... windows) {
		return ruler(c, target, horizontalOnly, 0, windows);
	}

	/** A ruler scene (TE) to one cell, its estimate at the start also no less than {@code atLeast} of the way's cost: see the other {@code ruler}. */
	private static Scenario.Outcome ruler(Scenario.Context c, BlockPos target, boolean horizontalOnly, double atLeast, LocalPathfinder.Limits... windows) {
		return ruler(c, target, horizontalOnly, (w, p, floor) -> p.equals(target), true, atLeast, windows);
	}

	/**
	 * Measures the trip estimate (see the TE scenes): for each window, a search from the bot with the
	 * kernel's own estimate (see BlockMap), then with plain
	 * running distance and with the trip estimate in its place.
	 * With {@code judge}, the first window is judged: the kernel's search there must find the way, its
	 * estimate at the start no more than the way costs, and no less than {@code atLeast} of it (0: not
	 * asked; a scene asks it where the estimate is known to have gone by a way no move has, far under).
	 * Later windows (the target beyond them) are only reported: how far on the stretch it found gets.
	 */
	private static Scenario.Outcome ruler(Scenario.Context c, BlockPos target, boolean horizontalOnly, com.vale.helperbot.path.PathGoal goal, boolean judge,
										  double atLeast, LocalPathfinder.Limits... windows) {
		BotPlayer bot = c.bot();
		BlockPos from = bot.blockPosition();
		var air = com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot));
		net.minecraft.world.entity.player.Inventory tools = com.vale.helperbot.game.Digging.copyBag(bot);
		int spare = Mode.spareHealth(bot.getHealth());
		StringBuilder said = new StringBuilder();
		String verdict = null;
		for (int w = 0; w < windows.length; w++) {
			var limits = windows[w];
			var world = com.vale.helperbot.path.Snapshot.around(c.arena().level, from, limits, true);
			var travel = new com.vale.helperbot.path.TravelEstimate(world, tools, Mode.NORMAL, target, horizontalOnly);
			// The kernel's own estimate (see BlockMap), then plain running distance and the trip estimate to compare.
			String[] names = {"内核", "直线", "赶路估计"};
			java.util.List<java.util.function.ToDoubleFunction<BlockPos>> aheads = java.util.Arrays.asList(null, travel::straight, travel::ticks);
			said.append(w == 0 ? "" : " ｜ ").append("范围 ").append(limits.radiusXZ()).append('/').append(limits.up()).append('/').append(limits.down()).append("：");
			for (int i = 0; i < names.length; i++) {
				long started = System.nanoTime();
				var search = new LocalPathfinder(world, tools, Mode.NORMAL, spare, from, bot.getY(), goal, target, horizontalOnly,
						limits, com.vale.helperbot.path.Avoided.NONE, air, LocalPathfinder.NO_ROUTE, false, aheads.get(i), false);
				while (!search.step(1_000_000_000L)) {
					// on this thread, to the end
				}
				double ms = (System.nanoTime() - started) / 1e6;
				var r = search.result();
				double estimate = search.estimate(from);
				said.append(names[i]).append(String.format(java.util.Locale.ROOT, "：起点估计 %.0f，", estimate));
				if (r.reachesGoal()) {
					said.append(String.format(java.util.Locale.ROOT, "找到 %d 步，路的代价 %.0f（估计/代价 %.2f）", r.steps().size(), search.cost(),
							search.cost() > 0 ? estimate / search.cost() : 0));
				} else if (!r.steps().isEmpty()) {
					said.append(String.format(java.util.Locale.ROOT, "先走一段 %d 步，近了 %.1f 格", r.steps().size(), search.progressBlocks()));
				} else {
					said.append(search.hitNodeLimit() ? "到上限也没找到" : "没找到");
				}
				said.append(String.format(java.util.Locale.ROOT, "，看了 %d 格（重看 %d），%.0f 毫秒", search.nodes(), search.reopened(), ms))
						.append(search.mapMillis() > 0 ? String.format(java.util.Locale.ROOT, "（代价图 %.0f）；", search.mapMillis()) : "；");
				if (judge && w == 0 && i == 0) {
					verdict = !r.reachesGoal() ? "内核的搜索没找到"
							: estimate > search.cost() * 1.05 + 1 ? String.format(java.util.Locale.ROOT, "内核的起点估计 %.0f 比路的代价 %.0f 还大", estimate, search.cost())
							: estimate < search.cost() * atLeast ? String.format(java.util.Locale.ROOT, "内核的起点估计 %.0f 不到路的代价 %.0f 的 %.0f%%", estimate, search.cost(), atLeast * 100)
							: null;
				}
			}
		}
		return verdict == null ? Scenario.Outcome.pass(said.toString()) : Scenario.Outcome.fail(verdict + "：" + said);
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

	/** MT, RC: from now on takes down each step done, and those of {@code which} that took a tick or more off their plan, whole or any of what's in them. */
	private static void timeSteps(Arena a, java.util.function.Predicate<com.vale.helperbot.path.PathStep> which) {
		timeDoings(a, which, d -> true);
		var each = com.vale.helperbot.bot.MovementController.stepTap;
		com.vale.helperbot.bot.MovementController.stepTap = (step, planned, took, parts) -> {
			each.done(step, planned, took, parts);
			if (which.test(step) && Math.abs(took - planned) >= 1) {
				MT1_OFF.append(String.format(java.util.Locale.ROOT, "；%s 到 %d, %d 计划 %.1f 实际 %d", MT1_KINDS.get(MT1_KINDS.size() - 1),
						step.to().getX() - a.origin.getX(), step.to().getY(), planned, took));
			}
		};
	}

	/** The same of {@code what} is in them alone. */
	private static void timeDoings(Arena a, java.util.function.Predicate<com.vale.helperbot.path.PathStep> which,
								   java.util.function.Predicate<com.vale.helperbot.path.Doing> what) {
		MT1_KINDS.clear();
		MT1_OFF.setLength(0);
		com.vale.helperbot.bot.MovementController.stepTap = (step, planned, took, parts) -> {
			MT1_KINDS.add(step.name() + (step.digs() ? " 挖" + step.toBreak().size() : "") + (step.lays() ? " 放" : ""));
			var doings = step.doings();
			for (int i = 0; which.test(step) && i < parts.length; i++) {
				var d = doings.get(i);
				if (what.test(d) && Math.abs(parts[i] - d.ticks()) >= 1) {
					MT1_OFF.append(String.format(java.util.Locale.ROOT, "；%s 到 %d, %d 里第 %d 件 %s 计划 %.1f 实际 %d", MT1_KINDS.get(MT1_KINDS.size() - 1),
							step.to().getX() - a.origin.getX(), step.to().getY(), i + 1, d.kind(), d.ticks(), parts[i]));
				}
			}
		};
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

	/** RC: got to {@code end} on time ({@link #timeSteps}, the steps that dig), unhurt, having dug {@code digs} steps at least. */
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

	private static ItemStack efficient(Arena a, Item tool, int level) {
		ItemStack stack = new ItemStack(tool);
		if (level > 0) {
			stack.enchant(a.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
					.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY), level);
		}
		return stack;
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

	/** The kernel's own search from the bot to one cell, in a window of its own, on this thread to the end. */
	private static LocalPathfinder.Result searchFor(Scenario.Context c, BlockPos target, LocalPathfinder.Limits limits) {
		return searched(c, target, limits).result();
	}

	private static com.vale.helperbot.path.LocalPathfinder searched(Scenario.Context c, BlockPos target, LocalPathfinder.Limits limits) {
		return searched(c, target, (w, p, floor) -> p.equals(target), false, limits, c.bot().movement().headUnderwater());
	}

	/** The kernel's own search from the bot, gone through on this thread to the end. */
	private static com.vale.helperbot.path.LocalPathfinder searched(Scenario.Context c, BlockPos target, com.vale.helperbot.path.PathGoal goal, boolean horizontalOnly,
			LocalPathfinder.Limits limits, boolean underwater) {
		BotPlayer bot = c.bot();
		var world = com.vale.helperbot.path.Snapshot.around(c.arena().level, bot.blockPosition(), limits, underwater);
		var air = com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot));
		var search = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, Mode.spareHealth(bot.getHealth()), bot.blockPosition(), bot.getY(),
				goal, target, horizontalOnly, limits, com.vale.helperbot.path.Avoided.NONE, air, LocalPathfinder.NO_ROUTE, false, null, false);
		while (!search.step(1_000_000_000L)) {
			// on this thread, to the end
		}
		return search;
	}

	/** Where RG9's sea is taken from, so that the shore lands by the arena. */
	private static int seaX(Arena a) {
		return wholeTiles(a.origin.getX(), 70);
	}

	private static int seaZ(Arena a) {
		return wholeTiles(a.origin.getZ(), -106);
	}

	/** Where in a capture the arena's middle goes, near {@code there}, the world's tiles of 16 falling where they did (the way-up table goes by them). */
	private static int wholeTiles(int origin, int there) {
		return origin - Math.floorDiv(origin - there, 16) * 16;
	}

	/** The kernel's own search from the bot for a place to mine {@code block} from, as gathering asks (see GatherTask#goNear). */
	private static LocalPathfinder.Result mineRoute(Scenario.Context c, BlockPos block) {
		BotPlayer bot = c.bot();
		var level = c.arena().level;
		var limits = new LocalPathfinder.Limits(16, 16, 16, Budgets.Movement.LOCK_NODES);
		var world = com.vale.helperbot.path.Snapshot.around(level, bot.blockPosition(), limits, bot.movement().headUnderwater());
		var goal = com.vale.helperbot.path.MineSpot.reachGoal(block, com.vale.helperbot.path.MineSpot.reach(bot), com.vale.helperbot.path.MineSpot.standing(bot).eyeHeight(),
				com.vale.helperbot.path.MineSpot.exposed(level, block), !com.vale.helperbot.guard.Guard.ofTheSea(level.getBlockState(block)),
				com.vale.helperbot.path.BreakTimes.ticks(bot.getInventory(), level, block, level.getBlockState(block)));
		var air = com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot));
		var search = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, Mode.spareHealth(bot.getHealth()), bot.blockPosition(), bot.getY(),
				goal, block, false, limits, com.vale.helperbot.path.Avoided.NONE, air, LocalPathfinder.NO_ROUTE, false, null, false);
		while (!search.step(1_000_000_000L)) {
			// on this thread, to the end
		}
		return search.result();
	}

	/** Where a route ends, in the scene's own x and z, and what it digs on the way. */
	private static String describe(Scenario.Context c, LocalPathfinder.Result r) {
		StringBuilder s = new StringBuilder();
		BlockPos o = c.arena().origin;
		if (!r.steps().isEmpty()) {
			BlockPos end = r.steps().get(r.steps().size() - 1).to();
			s.append(end.getX() - o.getX()).append(", ").append(end.getY()).append(", ").append(end.getZ() - o.getZ());
		}
		s.append("（挖：");
		for (var st : r.steps()) {
			for (BlockPos b : st.toBreak()) {
				s.append(b.getX() - o.getX()).append(',').append(b.getY()).append(',').append(b.getZ() - o.getZ()).append(' ');
			}
		}
		return s.append("）").toString();
	}

	/**
	 * TE8: the search again towards the same cell, the first route's cells charged half (as a search
	 * planning again on the way does, see Budgets.Search#FAVOR_PREVIOUS): its estimate at the start
	 * must still be no more than what the route it finds costs.
	 */
	private static Scenario.Outcome favoredRuler(Scenario.Context c) {
		BotPlayer bot = c.bot();
		BlockPos from = bot.blockPosition();
		BlockPos target = c.arena().at(14, 0, 6);
		var air = com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot));
		var limits = new LocalPathfinder.Limits(24, 16, 16, Budgets.Movement.LOCK_NODES);
		var world = com.vale.helperbot.path.Snapshot.around(c.arena().level, from, limits, true);
		int spare = Mode.spareHealth(bot.getHealth());
		com.vale.helperbot.path.PathGoal goal = (w, p, floor) -> p.equals(target);
		java.util.function.LongPredicate none = LocalPathfinder.NO_ROUTE;
		var first = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, spare, from, bot.getY(), goal, target, false,
				limits, com.vale.helperbot.path.Avoided.NONE, air, none, false, null, false);
		while (!first.step(1_000_000_000L)) {
			// on this thread, to the end
		}
		if (!first.result().reachesGoal()) {
			return Scenario.Outcome.fail("第一次就没找到");
		}
		it.unimi.dsi.fastutil.longs.LongOpenHashSet route = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		for (var st : first.result().steps()) {
			route.add(st.to().asLong());
		}
		var again = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, spare, from, bot.getY(), goal, target, false,
				limits, com.vale.helperbot.path.Avoided.NONE, air, route::contains, false, null, false);
		while (!again.step(1_000_000_000L)) {
			// on this thread, to the end
		}
		double estimate = again.estimate(from);
		String said = String.format(java.util.Locale.ROOT, "第一次：路的代价 %.0f；第二次（上一条路打五折）：起点估计 %.0f，%s，看了 %d 格",
				first.cost(), estimate, again.result().reachesGoal() ? String.format(java.util.Locale.ROOT, "路的代价 %.0f", again.cost()) : "没找到", again.nodes());
		if (!again.result().reachesGoal()) {
			return Scenario.Outcome.fail(said);
		}
		return estimate > again.cost() * 1.05 + 1 ? Scenario.Outcome.fail("第二次的起点估计比路的代价还大：" + said) : Scenario.Outcome.pass(said);
	}

	/** E4's player, who goes elsewhere while it's on the way. */
	private static final net.minecraft.server.level.ServerPlayer[] E4_PLAYER = {null};
	/** HU5's squid, put back if vanilla takes it (see W70_FAR). */
	private static final net.minecraft.world.entity.Entity[] HU5_SQUID = {null};
	/** The seed of the player's world 新的世界 (2), whose Nether NE5 walks (2026-11-09 log). */
	private static final long PLAYER_SEED = -8287987321081270424L;

	/** W70's far squid (see there). */
	private static final net.minecraft.world.entity.Entity[] W70_FAR = {null};
	/** Has the scene done to the bot what it was to yet: 0 before, 1 after (WB1: -1 before, then the plans logged by that time). */
	private static final int[] POKED = {-1};
	/** MT1: the kinds of step done, and those that weren't as planned. */
	private static final java.util.List<String> MT1_KINDS = new java.util.ArrayList<>();
	private static final StringBuilder MT1_OFF = new StringBuilder();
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
	/** RG3: the water it put on the bot's head last tick, taken away the next. */
	private static final BlockPos[] RG3_WATER = {null};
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
	private static com.vale.helperbot.path.PathJob wb11Slow;
	/** HU3: scene ticks when the first and second search ran out of time. */
	private static final int[] HU3_AT = {-1, -1};
	/** W71: the squid held where the searches once disagreed. */
	private static final net.minecraft.world.entity.Entity[] W71_SQUID = {null};
	/** HU4: the squid that goes while the way to it is being looked for. */
	private static final net.minecraft.world.entity.Entity[] HU4_GONE = {null};
	private static final Arena[] HU4_ARENA = {null};
	/** Ticks SW2 saw it standing up again on the way. */
	private static final int[] POSE_FLIPS = {0};
	/** W72: the player it goes in to. */
	private static final net.minecraft.server.level.ServerPlayer[] W72_ME = new net.minecraft.server.level.ServerPlayer[1];
	private static final net.minecraft.world.phys.Vec3[] SW2_AT = {null};
	private static final int[] SW2_RUN = {0};
	/** The squid WB2 sends down the shaft. */
	private static final net.minecraft.world.entity.Entity[] SQUID = {null};

	/** Go to that very cell, by the movement alone. */
	private static com.vale.helperbot.bot.BotTask toCell(BlockPos cell, Mode mode) {
		return toCell((w, p, floor) -> p.equals(cell), cell, mode);
	}

	private static com.vale.helperbot.bot.BotTask toCell(com.vale.helperbot.path.PathGoal goal, BlockPos cell, Mode mode) {
		return new com.vale.helperbot.bot.BotTask() {
			private boolean sent;

			@Override
			public Status tick(BotPlayer b) {
				if (!sent) {
					sent = true;
					b.movement().goTo(goal, cell, mode);
				}
				var status = b.movement().status();
				if (status == com.vale.helperbot.bot.MovementController.Status.FAILED) {
					b.log("（场景）移动失败：" + b.movement().failReason());
					return Status.FAILED;
				}
				return status == com.vale.helperbot.bot.MovementController.Status.ARRIVED ? Status.DONE : Status.RUNNING;
			}

			@Override
			public void onEnd(BotPlayer b, Status status) {
			}

			@Override
			public String describe() {
				return "去 " + cell.toShortString();
			}
		};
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

	/** A square pool of lava level with the ground, that far each way from the middle, that deep, in bedrock. */
	private static void lavaPool(Arena a, int half, int deep) {
		a.fill(-half - 1, Arena.SURFACE - deep - 1, -half - 1, half + 1, Arena.SURFACE - 1, half + 1, Blocks.BEDROCK);
		a.fill(-half, Arena.SURFACE - deep, -half, half, Arena.SURFACE - 1, half, Blocks.LAVA);
	}

	private static void fireproof(BotPlayer bot) {
		bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
	}

	/** That, then {@code then} (null: standing about), for what mustn't happen before the scene has settled (falling into lava, say). */
	private static com.vale.helperbot.bot.BotTask first(Runnable what, com.vale.helperbot.bot.BotTask then) {
		return new com.vale.helperbot.bot.BotTask() {
			private boolean done;

			@Override
			public Status tick(BotPlayer b) {
				if (!done) {
					done = true;
					what.run();
					return Status.RUNNING;
				}
				return then == null ? Status.RUNNING : then.tick(b);
			}

			@Override
			public void onEnd(BotPlayer b, Status status) {
				if (then != null) {
					then.onEnd(b, status);
				}
			}

			@Override
			public String describe() {
				return then == null ? "站着" : then.describe();
			}

			@Override
			public boolean wantsPickup(ItemStack stack) {
				return then != null && then.wantsPickup(stack);
			}
		};
	}

	/**
	 * In the nether, on a floor of its own, after what only structures have: every trip there is cut short
	 * on the way.
	 *
	 * @param setsOff what the step logs each time it sets off for a structure
	 */
	private static Scenario blockedOnTheWay(String id, String title, Item item, String setsOff) {
		return new Scenario(id, title, MINUTE, (a, bot, me) -> {
			net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
			BlockPos c0 = new BlockPos(0, 90, 3000);
			for (BlockPos p : BlockPos.betweenClosed(c0.offset(-20, -1, -20), c0.offset(20, 4, 20))) {
				nether.setBlock(p, (p.getY() < c0.getY() ? Blocks.NETHERRACK : Blocks.AIR).defaultBlockState(), 2);
			}
			bot.teleportTo(nether, c0.getX() + 0.5, c0.getY(), c0.getZ() + 0.5, Set.of(), 0, 0, true);
			give(bot, Items.IRON_SWORD, 1);
			give(bot, Items.BREAD, 16);
			return new AcquireTask(me, item, 1, Mode.NORMAL);
		}, c -> {
			if (c.ticks() % 40 == 0) {
				c.bot().movement().stop();
			}
			String log = c.log();
			int second = log.indexOf(setsOff, log.indexOf(setsOff) + 1);
			boolean failed = c.ended() || log.contains("失败（第 1 次）");
			if (second < 0 && !failed) {
				return null;
			}
			int again = (int) java.util.regex.Pattern.compile("从这里再走").matcher(second < 0 ? log : log.substring(0, second)).results().count();
			return second < 0 ? Scenario.Outcome.fail("再走了 " + again + " 次，没换别的结构，这一步就失败了")
					: again == 3 ? Scenario.Outcome.pass("再走了 3 次，换了下一个结构") : Scenario.Outcome.fail("再走了 " + again + " 次就换了");
		});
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

	/** It sets off for a place that may have what it wants (what the steps log then). */
	private static final java.util.regex.Pattern GOES_TO_LOOK = java.util.regex.Pattern.compile("去 -?\\d+, -?\\d+ 找");

	/** A pit walled and floored with bedrock, in it a bedrock island from -14 to 3 and another from 9 to 13, their tops level with the plain. */
	private static void gulf(Arena a) {
		a.fill(-20, 19, -20, 21, Arena.SURFACE - 1, 20, Blocks.BEDROCK);
		a.fill(-19, 20, -19, 20, Arena.SURFACE - 1, 19, Blocks.AIR);
		a.fill(-14, 20, -2, 3, Arena.SURFACE - 1, 2, Blocks.BEDROCK);
		a.fill(9, 20, -2, 13, Arena.SURFACE - 1, 2, Blocks.BEDROCK);
	}

	/** Two raw iron: the near one is over the gulf, too far without blocks; with the other in the bag, the scene gives the blocks. */
	private static Scenario.Outcome backWithBlocks(Scenario.Context c) {
		int got = c.count(Items.RAW_IRON);
		if (got == 1 && !c.logHas("给了圆石")) {
			give(c.bot(), Items.COBBLESTONE, 64);
			c.bot().log("（场景）给了圆石");
		}
		return got >= 2 ? Scenario.Outcome.pass("两个都拿到了，" + c.ticks() / 20 + " 秒") : c.ended() ? Scenario.Outcome.fail("只拿到 " + got + " 个就结束了") : null;
	}

	/** Each time it digs one of these on its way, water on its head, gone the next tick: as if the plan had missed water coming in. */
	private static void waterOnItsHead(Scenario.Context c, java.util.function.Predicate<BlockPos> digs) {
		var level = c.arena().level;
		if (RG3_WATER[0] != null) {
			level.setBlockAndUpdate(RG3_WATER[0], Blocks.AIR.defaultBlockState());
			RG3_WATER[0] = null;
		}
		BlockPos digging = c.bot().movement().hands().breaking(), head = c.bot().blockPosition().above();
		if (digging != null && digs.test(digging) && level.getBlockState(head).isAir()) {
			level.setBlockAndUpdate(head, Blocks.WATER.defaultBlockState());
			RG3_WATER[0] = head;
		}
	}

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

	/** Off to {@code far} and nothing else; ends when the movement arrives or fails (and logs why). */
	private static com.vale.helperbot.bot.BotTask farTrip(BlockPos far, Mode mode) {
		return new com.vale.helperbot.bot.BotTask() {
			private boolean sent;

			@Override
			public Status tick(BotPlayer b) {
				if (!sent) {
					sent = true;
					b.movement().goTo(com.vale.helperbot.knowledge.Habitat.arrived(far, com.vale.helperbot.knowledge.Habitat.Layer.ANY),
							far, mode, true);
				}
				var status = b.movement().status();
				if (status == com.vale.helperbot.bot.MovementController.Status.FAILED) {
					b.log("（场景）移动失败：" + b.movement().failReason());
					return Status.FAILED;
				}
				return status == com.vale.helperbot.bot.MovementController.Status.ARRIVED ? Status.DONE : Status.RUNNING;
			}

			@Override
			public void onEnd(BotPlayer b, Status status) {
			}

			@Override
			public String describe() {
				return "去远处";
			}
		};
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

	/** Protects the chunk holding arena cell (x, z), if it isn't already. */
	private static void protect(Arena a, int x, int z) {
		com.vale.helperbot.guard.ProtectionZones.protect(a.level, new net.minecraft.world.level.ChunkPos(a.at(x, 0, z)));
	}

	/** Oak logs in the chunk holding arena cell (x, z), surface and up. */
	private static int countLogs(Arena a, int x, int z) {
		return count(a, x, z, Arena.SURFACE, Arena.SURFACE + 12, s -> s.is(Blocks.OAK_LOG));
	}

	/** Non-air blocks in the chunk holding arena cell (x, z), from a few blocks down to a few up. */
	private static int countSolid(Arena a, int x, int z) {
		return count(a, x, z, Arena.SURFACE - 8, Arena.SURFACE + 3, s -> !s.isAir());
	}

	private static int count(Arena a, int x, int z, int y0, int y1, java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> what) {
		net.minecraft.world.level.ChunkPos chunk = new net.minecraft.world.level.ChunkPos(a.at(x, 0, z));
		int n = 0;
		for (BlockPos p : BlockPos.betweenClosed(chunk.getMinBlockX(), y0, chunk.getMinBlockZ(), chunk.getMaxBlockX(), y1, chunk.getMaxBlockZ())) {
			if (what.test(a.level.getBlockState(p))) {
				n++;
			}
		}
		return n;
	}

	private static void restrictObsidian(boolean on) {
		if (com.vale.helperbot.guard.Restrictions.isBlocked(Blocks.OBSIDIAN) != on) {
			com.vale.helperbot.guard.Restrictions.toggle(Blocks.OBSIDIAN);
		}
	}

	private static int countObsidian(Arena a) {
		int n = 0;
		for (BlockPos p : BlockPos.betweenClosed(a.at(-2, Arena.SURFACE - 1, -2), a.at(2, Arena.SURFACE + 3, 2))) {
			if (a.level.getBlockState(p).is(Blocks.OBSIDIAN)) {
				n++;
			}
		}
		return n;
	}

	/** Highest the bot got during a scene (V1, V2). */
	private static final int[] MAX_Y = {Integer.MIN_VALUE};
	/** DF1: the glass over the shaft, till the bot goes for the dirt on it. */
	private static final BlockPos[] DF1_LID = {null};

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

	private static String whyNoPlan(CraftPlanner.Plan plan) {
		return "规划失败：" + plan.problems().stream().limit(4).map(x -> x.getString()).toList();
	}

	/** Result of the plan-only scene: [0] failure reason or null, [1] description. */
	private static final String[] PLAN_RESULT = new String[2];
	/** W36: whether the bot was seen in the swimming pose. */
	private static final boolean[] SWAM = new boolean[1];

	/** None of these blocks within 4 of the bot: it took back what it put down. */
	private static boolean nothingLeftAround(Scenario.Context c, net.minecraft.world.level.block.Block... blocks) {
		BlockPos at = c.bot().blockPosition();
		for (BlockPos p : BlockPos.betweenClosed(at.offset(-4, -2, -4), at.offset(4, 3, 4))) {
			for (net.minecraft.world.level.block.Block b : blocks) {
				if (c.arena().level.getBlockState(p).is(b)) {
					return false;
				}
			}
		}
		return true;
	}

	private static void hungry(BotPlayer bot, float health, int food) {
		bot.setHealth(health);
		bot.getFoodData().setFoodLevel(food);
		bot.getFoodData().setSaturation(0);
	}

	private static void give(BotPlayer bot, Item item, int count) {
		bot.getInventory().add(new ItemStack(item, count));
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

	/** WB5's copy of the save, this much lower than it was there (see the scene). */
	private static final int WB5_DY = Arena.SURFACE - 63;

	// ---- fights (the FT scenes) ----------------------------------------------------------

	/** Night, so nothing burns, and the difficulty most play at; put back after the scene (see ScenarioRunner). */
	private static void fight(Arena a) {
		a.level.setDayTime(18_000);
		a.level.getServer().setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
		FT_LOWEST[0] = Float.MAX_VALUE;
		FT13_LEFT_ALONE.clear();
	}

	/** One after the bot, grown up, with what its kind fights with and nothing else on it. */
	private static net.minecraft.world.entity.Mob foe(Arena a, BotPlayer bot, EntityType<? extends net.minecraft.world.entity.Mob> type, int x, int y, int z) {
		net.minecraft.world.entity.Mob m = type.spawn(a.level, a.at(x, y, z), net.minecraft.world.entity.EntitySpawnReason.SPAWNER);
		m.setBaby(false);
		for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
			if (slot != net.minecraft.world.entity.EquipmentSlot.MAINHAND || type == EntityType.ZOMBIE) {
				m.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		m.setTarget(bot);
		return m;
	}

	/** It stays where it is, whatever hits it. */
	private static void stuck(net.minecraft.world.entity.Mob m) {
		m.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
		m.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
	}

	/** A skeleton on a pillar of its own as high as the ground around, wherever that's gone. */
	private static net.minecraft.world.entity.Mob perched(Arena a, BotPlayer bot, int x, int z) {
		a.fill(x, 20, z, x, Arena.SURFACE - 1, z, Blocks.BEDROCK);
		return foe(a, bot, EntityType.SKELETON, x, Arena.SURFACE, z);
	}

	/** FT3: 60 blocks over open ground, that many skeletons by the way. */
	private static com.vale.helperbot.bot.BotTask trip(Arena a, BotPlayer bot, int skeletons) {
		fight(a);
		return first(() -> {
			for (int i = 0; i < skeletons; i++) {
				foe(a, bot, EntityType.SKELETON, 20 + 10 * i, Arena.SURFACE, i % 2 == 0 ? 7 : -7);
			}
		}, toCell(a.at(60, Arena.SURFACE, 0), Mode.NORMAL));
	}

	private static Scenario.Outcome gotThere(Scenario.Context c) {
		return fought(x -> x.ended() && c.bot().getX() > c.arena().at(59, 0, 0).getX()).check(c);
	}

	/** FT4, FT5: two trees close by, six logs to be had with its bare hands, that many skeletons ten blocks off. */
	private static com.vale.helperbot.bot.BotTask chop(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, int skeletons) {
		fight(a);
		a.tree(4, -3, 4);
		a.tree(4, 4, 4);
		com.vale.helperbot.bot.BotTask task = new AcquireTask(me, Items.OAK_LOG, 6, Mode.NORMAL);
		return first(() -> {
			for (int i = 0; i < skeletons; i++) {
				foe(a, bot, EntityType.SKELETON, i == 0 ? -7 : 12, Arena.SURFACE, (i - 1) * 7);
			}
		}, task);
	}

	/** FT17, FT17b: 40 blocks to go, zombies side by side coming from the front, met on the way. */
	private static com.vale.helperbot.bot.BotTask abreast(Arena a, BotPlayer bot, int zombies) {
		fight(a);
		give(bot, Items.STONE_SWORD, 1);
		return first(() -> {
			for (int i = 0; i < zombies; i++) {
				foe(a, bot, EntityType.ZOMBIE, 28, Arena.SURFACE, 2 * i - zombies + 1);
			}
		}, toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
	}

	/** FT14: two skeletons that stay put and shoot, one up a pillar, one over a ravine. */
	private static com.vale.helperbot.bot.BotTask outOfReach(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, int blocks) {
		fight(a);
		a.fill(4, 25, -20, 9, 40, 20, Blocks.AIR);
		a.fill(-7, 41, 3, -7, 45, 3, Blocks.BEDROCK);
		give(bot, Items.STONE_SWORD, 1);
		give(bot, Items.IRON_PICKAXE, 1);
		if (blocks > 0) {
			give(bot, Items.COBBLESTONE, blocks);
		}
		return first(() -> {
			stuck(foe(a, bot, EntityType.SKELETON, -7, 46, 3));
			stuck(foe(a, bot, EntityType.SKELETON, 10, Arena.SURFACE, 0));
		}, new AcquireTask(me, Items.COBBLESTONE, 24, Mode.NORMAL));
	}

	/** The least health the bot has had in the FT scene under way. */
	private static final float[] FT_LOWEST = {Float.MAX_VALUE};
	/** FT13: those that mind their own business. */
	private static final List<net.minecraft.world.entity.Mob> FT13_LEFT_ALONE = new java.util.ArrayList<>();

	/** The FT scenes: alive, and {@code done}. Says how it went: the health, how often it made up a way, how often it threw one away. */
	private static Scenario.Check fought(java.util.function.Predicate<Scenario.Context> done) {
		return c -> {
			FT_LOWEST[0] = Math.min(FT_LOWEST[0], c.bot().getHealth());
			String how = String.format(java.util.Locale.ROOT, "剩 %.1f 血（最低 %.1f），规划出路 %d 次，扔掉重想 %d 次", c.bot().getHealth(), FT_LOWEST[0], c.logCount("规划出 "), c.logCount("重新规划："));
			return done.test(c) ? Scenario.Outcome.pass(how) : c.ended() ? Scenario.Outcome.fail("没做成就结束了，" + how) : null;
		};
	}

	/** {@link #fought}, and never under that height. */
	private static Scenario.Outcome offTheEdge(Scenario.Context c, double height, java.util.function.Predicate<Scenario.Context> done) {
		return c.bot().getY() < height ? Scenario.Outcome.fail("掉下去了") : fought(done).check(c);
	}

	private static void teleport(BotPlayer bot, Arena a, int x, int y, int z) {
		bot.teleportTo(a.level, a.origin.getX() + x + 0.5, y, a.origin.getZ() + z + 0.5, Set.of(), 0, 0, true);
	}
}
