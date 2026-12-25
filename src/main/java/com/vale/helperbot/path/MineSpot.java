package com.vale.helperbot.path;

import com.vale.helperbot.game.Rays;
import com.vale.helperbot.guard.ProtectionZones;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;

/**
 * Where a block can be mined from: the one reckoning for choosing a target (the planner, and
 * gathering's MineCost) and for walking to it (see {@link #reachGoal}), so they can't disagree
 * about what's in reach. It holds nothing, and knows only the world and the bot's reach.
 */
public final class MineSpot {
	/** Kept short of the bot's full reach, to be safe of rounding and of standing a bit off the middle. */
	private static final double REACH_MARGIN = 0.3;

	private MineSpot() {
	}

	/**
	 * The bot's size where it will stand to do something, for every goal that plans a spot (in reach to
	 * mine, scoop, hit, pick up): standing, as vanilla has a player (see Player#getDimensions). Not as it
	 * is now: planned while it swam, prone (eyes 0.4 up, 0.6 tall), a spot was reckoned for that, but it
	 * stops to do the thing and stands up; an item under the ice was out of reach of every cell (W42,
	 * W70), a squid hit at was reckoned from the eyes of a swimmer (W64). Standing, since routes only go
	 * where there's room to stand (see LocalPathfinder#floorHeight: the headroom of a player standing),
	 * and so does every spot one ends at; a route through a one-high gap, prone, isn't planned (see
	 * BUGS.md), and if it ever is, the size there is to come from here, by the cell.
	 */
	public static net.minecraft.world.entity.EntityDimensions standing(Player player) {
		return player.getDimensions(net.minecraft.world.entity.Pose.STANDING);
	}

	/** How far it may stand from what it mines. */
	public static double reach(Player player) {
		return player.blockInteractionRange() - REACH_MARGIN;
	}

	/**
	 * Mining it, is the head out of the water? Going by where it would stand, if there's anywhere
	 * near; buried, with nowhere to stand yet, digging a way there is the plan's business.
	 */
	public static boolean headOut(ServerLevel level, BlockPos p, double reach, double eyeHeight) {
		boolean mustSee = exposed(level, p);
		Vec3 center = Vec3.atCenterOf(p);
		int r = (int) Math.ceil(reach);
		boolean anySpot = false;
		for (int dy = -r - 1; dy <= r; dy++) {
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					BlockPos q = p.offset(dx, dy, dz);
					if (isSpot(level, q, p, center, reach, eyeHeight, mustSee)) {
						if (Air.breathable(level, q)) {
							return true;
						}
						anySpot |= stillWater(level, q);
					}
				}
			}
		}
		return !anySpot;
	}

	/**
	 * Can it mine {@code p} with its feet in {@code q}? By the same test the walk there goes by (see
	 * reachGoal). Arm's reach alone counted a kelp in a crack as near: it dived for it again and
	 * again, breath after breath, with a planner that could find nowhere to mine it from.
	 */
	public static boolean isSpot(BlockGetter level, BlockPos q, BlockPos p, Vec3 center, double reach, double eyeHeight, boolean mustSee) {
		InReach in = InReach.eye(eyeHeight, InReach.at(center), center, reach);
		return !q.equals(p) && in.test(level, q, Double.NaN) && holdsAfter(level, q, p) && !Double.isNaN(LocalPathfinder.floorHeight(level, q))
				&& !ProtectionZones.isProtected(level, q) && (!mustSee || blockerOf(level, in.eye(level, q, Double.NaN), p) == null);
	}

	/**
	 * With its feet in {@code q}, has it something to be on once {@code block} is mined? It has, unless that's its own
	 * floor: mining that is a step down into it, so there must be somewhere to be there after, as for a step that
	 * digs down (see DigDownMove; what's asked of a cell a route leads to, LocalPathfinder#footing). Nobody asked:
	 * topping up on blocks on a thin shelf in the Nether, the nearest was the one underfoot, and it fell 45 blocks
	 * into the lava sea (RB3).
	 */
	private static boolean holdsAfter(BlockGetter level, BlockPos q, BlockPos block) {
		return !block.equals(q.below()) || LocalPathfinder.canBeIn(level, block)
				|| !Double.isNaN(LocalPathfinder.footing(AfterRoute.of(level).dug(block, q), block));
	}

	/** In or under water (as opposed to on dry land, or at the water's edge from the shore). */
	public static boolean inWater(ServerLevel level, BlockPos p) {
		return LocalPathfinder.isWater(level, p) || Air.headUnder(level, p);
	}

	public static boolean nearWater(ServerLevel level, BlockPos p) {
		for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
			if (still(level, p.relative(d))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * With feet in {@code q}, the head would be in water that stays. Falling water isn't that: a
	 * cell in a waterfall is no place to mine from, but what's behind it counts as buried, to be got
	 * at through the rock with the head dry.
	 */
	public static boolean stillWater(BlockGetter level, BlockPos q) {
		return still(level, q) || still(level, q.above());
	}

	private static boolean still(BlockGetter level, BlockPos p) {
		var fluid = level.getFluidState(p);
		return fluid.is(FluidTags.WATER) && fluid.isSource();
	}

	/** With a face open to air or water (not buried in rock). */
	public static boolean exposed(BlockGetter level, BlockPos block) {
		for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
			BlockPos n = block.relative(d);
			if (LocalPathfinder.isPassable(level, n) || LocalPathfinder.isWater(level, n)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A spot to mine {@code block} from: within reach, not in a protected chunk, if {@code mustSee}
	 * with it in sight, and if {@code headOut} with the head out of the water.
	 */
	/**
	 * Where the eye is, standing with the feet in {@code q}: over the floor it really stands on there,
	 * not the cell's bottom. On a dirt path (its top 15/16 up the cell) the eye is nearly a block higher
	 * than the cell's bottom says: an ore two down and two along was in reach by the plan (3.86) and out
	 * of it for the mining (4.63), which sent it back to the plan, which said it was there, every tick,
	 * for minutes. Where it can't stand (water), the cell's bottom.
	 */
	public static Vec3 eyeAt(BlockGetter level, BlockPos q, double eyeHeight) {
		return eyeAt(level, q, Double.NaN, eyeHeight);
	}

	/** {@link #eyeAt(BlockGetter, BlockPos, double)} with the feet at {@code floor} in that cell, if known. */
	public static Vec3 eyeAt(BlockGetter level, BlockPos q, double floor, double eyeHeight) {
		return InReach.feetAt(level, q, floor).add(0, eyeHeight, 0);
	}

	/**
	 * In reach of {@code block} from there, at the height the feet are at (see PathGoal#test with a
	 * floor). Where the bot is, that's where it really is: under water, left by the last move most of
	 * a block over the cell's bottom (it doesn't sink while it works), it was "there" by the cell and a
	 * kelp stalk the cell's bottom had in reach was just out of it from its real eye, three times, and
	 * the stalk was given up (W31, about one run in four).
	 *
	 * <p>And in sight: what's in the way is planned with the route, to be mined from there (see
	 * PathGoal#toClear), so the plan answers for that too. With a face open to air or water
	 * ({@code mustSee}) only from where it's already in sight: within reach isn't enough from the
	 * bottom of a hole, with the floor in between.
	 *
	 * @param dig ticks mining it takes standing, with the tool it will be mined with (the asker's to say):
	 *            afloat it's longer (see PathGoal#extraWork)
	 */
	public static PathGoal reachGoal(BlockPos block, double reach, double eyeHeight, boolean mustSee, boolean headOut, double dig) {
		Vec3 center = Vec3.atCenterOf(block);
		// The eye within reach of the block's middle (see InReach).
		InReach in = InReach.eye(eyeHeight, InReach.at(center), center, reach);
		return new PathGoal() {
			private boolean inReach(BlockGetter w, BlockPos p, double floor) {
				return !p.equals(block) && !ProtectionZones.isProtected(w, p) && in.test(w, p, floor)
						&& (!headOut || Air.breathable(w, p)) && holdsAfter(w, p, block);
			}

			@Override
			public boolean test(BlockGetter w, BlockPos p, double floor) {
				return inReach(w, p, floor) && blockerOf(w, in.eye(w, p, floor), block) == null;
			}

			@Override
			public java.util.List<BlockPos> toClear(BlockGetter w, BlockPos p, double floor) {
				if (mustSee) {
					return null;
				}
				return inReach(w, p, floor) ? clearing(w, in.eye(w, p, floor), block) : null;
			}

			@Override
			public double extraWork(BlockGetter w, BlockPos p, double floor) {
				return dig * (Air.digPenalty(w, p) - 1);
			}

			@Override
			public double reach() {
				return in.reach();
			}

			@Override
			public Vec3 measuredFrom() {
				return in.point();
			}
		};
	}

	/** How deep what's in the way of what's in the way is followed (see {@link #clearing}). */
	private static final int CLEARING_DEPTH = 4;

	/**
	 * What to mine, in that order, for {@code block} to be in sight from {@code eye}: each block in
	 * the way, after what's in the way of that one (its centre has to be in sight to be mined, and the
	 * line to it isn't the line to the target: a corner of it in the way, the line to its middle goes
	 * through another block). That other block wasn't in the list; mining went to it, found it wasn't
	 * planned, planned again, got the same list, for three minutes (V1).
	 */
	public static java.util.List<BlockPos> clearing(BlockGetter world, Vec3 eye, BlockPos block) {
		java.util.LinkedHashSet<BlockPos> order = new java.util.LinkedHashSet<>();
		clearing(world, eye, block, order, 0);
		return new java.util.ArrayList<>(order);
	}

	private static void clearing(BlockGetter world, Vec3 eye, BlockPos block, java.util.Set<BlockPos> order, int depth) {
		for (BlockPos b : blockersOf(world, eye, block)) {
			if (order.contains(b)) {
				continue;
			}
			if (depth < CLEARING_DEPTH) {
				clearing(world, eye, b, order, depth + 1);
			}
			order.add(b);
		}
	}

	/**
	 * Every block in the line of sight from {@code eye} to {@code block}, nearest first: what
	 * {@link #blockerOf} would find, one after another as each is mined.
	 */
	public static java.util.List<BlockPos> blockersOf(BlockGetter world, Vec3 eye, BlockPos block) {
		Vec3 to = Vec3.atCenterOf(block);
		java.util.List<BlockPos> found = new java.util.ArrayList<>(4);
		BlockGetter.traverseBlocks(eye, to, found, (list, pos) -> {
			if (pos.equals(block)) {
				return Boolean.TRUE;
			}
			if (world.getBlockState(pos).getShape(world, pos).clip(eye, to, pos) != null) {
				list.add(pos.immutable());
			}
			return null;
		}, list -> Boolean.TRUE);
		return found;
	}

	/**
	 * What's in the line of sight from {@code eye} to the block, or null if nothing: the one check
	 * for both where to stand (goNear) and what to mine first (mine). They used to look differently
	 * (one at the blocks' collision boxes from the middle of the cell, the other at their outlines from
	 * the real eye), and it chose a spot to stand that the mining then found blocked.
	 */
	public static BlockPos blockerOf(net.minecraft.world.level.BlockGetter world, Vec3 eye, BlockPos block) {
		BlockPos hit = Rays.firstBlock(world, eye, Vec3.atCenterOf(block));
		return hit != null && !hit.equals(block) ? hit : null;
	}

}
