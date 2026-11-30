package com.vale.helperbot.path;

import com.vale.helperbot.path.moves.MoveRules;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Rough ticks left to a far target, for what no search has seen: beyond its window (the cost map
 * starts from it at the window's edge, see {@link CostMap}), and for the walker's "is it getting
 * closer" (see MovementController#remaining). Two ways on: tunnel the whole way at digging speed,
 * or up to the open air, across, and down to the target at the far end. The cheaper one counts, so
 * going up pays off by itself on long trips and doesn't on short ones; there's no "go up past N
 * blocks" rule.
 *
 * <p>Up and down go by the blocks that are there where they're known: water is swum, open cells
 * are walked (or fallen), rock is dug, and what can't be dug can't be gone through. (It used to
 * take everything under the surface for rock, the sea too: 21 blocks down in a pool was some
 * 10000 ticks off, not 140, and a search steering by that never found the way; see TE4.) Across
 * goes at walking speed, or swimming over what's sea along the way.
 *
 * <p>All in path costs, like the search's, with the same prices for walking, swimming and digging.
 */
public final class TravelEstimate {
	/** Climbing one block up through rock: a step dug out of three blocks, and the jump. */
	private static final int CLIMB_BLOCKS = 3;
	private static final double CLIMB_EXTRA = MoveRules.ASCEND_EXTRA;
	/** Columns this far off count for where the open air is: see {@link #top}. */
	private static final int AROUND = 2;
	/** Along the way, a column looked at every this many blocks, and at most so many, for sea or land. */
	private static final int SAMPLE_EVERY = 16, MAX_SAMPLES = 16;

	private final BlockGetter level;
	private final Inventory inventory;
	private final Mode mode;
	private final BlockPos target;
	private final boolean horizontalOnly;
	private final boolean ceiling;
	private final double walk;
	/** Per block of tunnel: walking it plus digging feet and head (stone, best tool); infinite if it can't. */
	private final double tunnel;
	/** Per block across, worked out on the first ask from where it was asked: see {@link #across}. */
	private double across = Double.NaN;
	/** Going down at the far end to the target: worked out once. */
	private double descent = Double.NaN;
	private final Long2DoubleOpenHashMap rises = new Long2DoubleOpenHashMap();
	private final java.util.IdentityHashMap<BlockState, Double> digs = new java.util.IdentityHashMap<>();

	public TravelEstimate(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly) {
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.target = target;
		this.horizontalOnly = horizontalOnly;
		this.ceiling = Worlds.hasCeiling(level);
		this.walk = 1.0 / mode.speed();
		this.tunnel = walk + 2 * dig(Blocks.STONE.defaultBlockState(), target);
		rises.defaultReturnValue(Double.NaN);
	}

	/** Running speed the whole way: a lower bound, as nothing goes across faster. */
	public double straight(BlockPos from) {
		return distance(from) * walk;
	}

	/** Ticks left from {@code from}: the cheaper of tunnelling on, or up, across and down. */
	public double ticks(BlockPos from) {
		double horizontal = Math.sqrt(sq(from.getX() - target.getX()) + sq(from.getZ() - target.getZ()));
		if (Double.isNaN(across)) {
			across = across(from);
		}
		double overland = rise(from) + horizontal * across + descent();
		return Math.min(distance(from) * tunnel, overland);
	}

	/**
	 * Up from here to the open air: each block above priced as what it is. Where nothing is known (above
	 * a search's copy of the world), it's water down to world generation's sea bed and rock below that.
	 * In a dimension with a roof there's no going up: across from where it is.
	 */
	private double rise(BlockPos from) {
		if (ceiling) {
			return 0;
		}
		long key = from.asLong();
		double known = rises.get(key);
		if (!Double.isNaN(known)) {
			return known;
		}
		int top = top(from.getX(), from.getZ());
		double cost = 0;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int seaFloor = Integer.MIN_VALUE;
		for (int y = from.getY() + 1; y < top + 1 && cost < Double.POSITIVE_INFINITY; y++) {
			p.set(from.getX(), y, from.getZ());
			BlockState state = known(p);
			if (state == null) {
				if (seaFloor == Integer.MIN_VALUE) {
					seaFloor = Worlds.seaFloorY(level, from.getX(), from.getZ());
				}
				cost += y >= seaFloor ? 1 / Vanilla.SWIM_UP_SPEED : climb(Blocks.STONE.defaultBlockState(), p);
			} else if (LocalPathfinder.isWater(level, p)) {
				cost += 1 / Vanilla.SWIM_UP_SPEED;
			} else if (LocalPathfinder.isPassable(level, p)) {
				cost += walk;
			} else {
				cost += climb(state, p);
			}
		}
		rises.put(key, cost);
		return cost;
	}

	/**
	 * Where the open air starts over this column: the highest of it and a few around. The column alone
	 * is wrong in a shaft (its own, while digging down, was "the surface" all the way down) or a narrow
	 * hole; the cells of the shaft itself are priced on the way up as the open cells they are.
	 */
	private int top(int x, int z) {
		int y = Worlds.surfaceY(level, x, z);
		for (int[] o : new int[][]{{AROUND, 0}, {-AROUND, 0}, {0, AROUND}, {0, -AROUND}}) {
			y = Math.max(y, Worlds.surfaceY(level, x + o[0], z + o[1]));
		}
		return y - 1;
	}

	/** Down at the far end, from the open air to the target: water swum, open cells fallen, rock dug. */
	private double descent() {
		if (!Double.isNaN(descent)) {
			return descent;
		}
		descent = 0;
		if (horizontalOnly || ceiling) {
			return descent;
		}
		int top = top(target.getX(), target.getZ());
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int seaFloor = Integer.MIN_VALUE;
		for (int y = top; y > target.getY(); y--) {
			p.set(target.getX(), y, target.getZ());
			BlockState state = known(p);
			boolean unknown = state == null;
			if (unknown && seaFloor == Integer.MIN_VALUE) {
				seaFloor = Worlds.seaFloorY(level, target.getX(), target.getZ());
			}
			if (unknown ? y >= seaFloor : LocalPathfinder.isWater(level, p)) {
				descent += 1 / Vanilla.SWIM_UP_SPEED;
			} else if (!unknown && LocalPathfinder.isPassable(level, p)) {
				descent += Vanilla.fallTicks(1);
			} else {
				descent += Vanilla.fallTicks(1) + dig(unknown ? Blocks.STONE.defaultBlockState() : state, p);
			}
		}
		return descent;
	}

	/**
	 * Per block across, from {@code from} to the target: walking, or swimming at the surface over the
	 * columns along the way that are sea (a column every {@link #SAMPLE_EVERY} blocks, the share that's
	 * water). Where the chunk is there it's the block on top; elsewhere world generation's sea bed.
	 */
	private double across(BlockPos from) {
		double dx = target.getX() - from.getX(), dz = target.getZ() - from.getZ();
		int n = (int) Math.max(1, Math.min(MAX_SAMPLES, Math.sqrt(dx * dx + dz * dz) / SAMPLE_EVERY));
		int sea = 0;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int i = 0; i < n; i++) {
			double t = (i + 0.5) / n;
			int x = (int) Math.floor(from.getX() + dx * t), z = (int) Math.floor(from.getZ() + dz * t);
			int surface = Worlds.surfaceY(level, x, z);
			p.set(x, surface - 1, z);
			boolean water = known(p) == null ? Worlds.seaFloorY(level, x, z) < surface - 1 : LocalPathfinder.isWater(level, p);
			if (water) {
				sea++;
			}
		}
		double share = sea / (double) n;
		return share / Vanilla.SWIM_SPEED + (1 - share) * walk;
	}

	/**
	 * The block there, or null where it isn't known: a chunk not loaded (asking the live world would load
	 * it, on the server thread), or outside a search's copy.
	 */
	private BlockState known(BlockPos p) {
		if (!Worlds.loaded(level, p)) {
			return null;
		}
		BlockState state = level.getBlockState(p);
		return state.is(Blocks.VOID_AIR) ? null : state;
	}

	/** Up one block through this: a step dug out of three blocks like it, and the jump. */
	private double climb(BlockState state, BlockPos pos) {
		return walk + CLIMB_EXTRA + CLIMB_BLOCKS * dig(state, pos);
	}

	/** Digging one block like this, as the search prices it; infinite if it can't be. */
	private double dig(BlockState state, BlockPos pos) {
		Double known = digs.get(state);
		if (known != null) {
			return known;
		}
		double cost;
		if (BlockTable.dangerous(state)) {
			cost = Double.POSITIVE_INFINITY;
		} else {
			int ticks = BreakTimes.estimateTicks(inventory, level, pos, state);
			cost = ticks == Integer.MAX_VALUE ? Double.POSITIVE_INFINITY
					: (ticks + MoveRules.BREAK_OVERHEAD) * mode.digCostFactor + BreakTimes.wearCost(inventory, state);
		}
		digs.put(state, cost);
		return cost;
	}

	private double distance(BlockPos from) {
		double dx = from.getX() - target.getX(), dz = from.getZ() - target.getZ();
		double dy = horizontalOnly ? 0 : from.getY() - target.getY();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static double sq(double v) {
		return v * v;
	}
}
