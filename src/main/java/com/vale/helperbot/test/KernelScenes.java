package com.vale.helperbot.test;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/** The search asked by itself, nothing walked: does it find the way, is it the right one, is the estimate no more than the way costs. */
final class KernelScenes {
	private KernelScenes() {
	}

	static List<Scenario> all() {
		return List.of(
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

				// The cost map went on the diagonal past corners no move gets by (docs/bugs/SWIM_LIMIT_2026-12-09.md, ①):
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

				new Scenario("TE8", "尺子：TE2 的矿洞，搜一次，再把这条路当“上一条路”（代价打五折）搜第二次：第二次的估计也不超过路的代价（只量估计）", 20, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return null;
				}, KernelScenes::favoredRuler),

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
				})
		);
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
}
