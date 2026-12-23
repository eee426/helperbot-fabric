package com.vale.helperbot.path;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.moves.Least;
import com.vale.helperbot.path.moves.Moves;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.IdentityHashMap;

/**
 * Rough ticks left to a far target, for what no search has seen: beyond its window (the cost map
 * starts from it at the window's edge, see {@link BlockMap}), and for the walker's "is it getting
 * closer" (see MovementController#remaining). Two ways on: tunnel the whole way, or up to the open air,
 * across, and down to the target at the far end. The cheaper one counts, so going up pays off by
 * itself on long trips and doesn't on short ones; there's no "go up past N blocks" rule.
 *
 * <p>Every block on the way is priced by asking the moves what going into it costs at the least (see
 * Moves#least), the one question the cost map asks too: it has no prices or rules of its own. The
 * blocks are the ones there where they're known; where they aren't (beyond a search's copy, a chunk not
 * loaded) water down to world generation's sea bed and rock below it. What's beside each is taken to be
 * the same: up through rock without blocks to lay is a stair, two blocks dug a level (see {@link #climb}).
 * (It used to have its own: three blocks a level, a jump, two blocks a block of tunnel, the tool's wear on
 * top (the wear is the moves' now, in what digging a block costs, see BlockMap#read); and before that it took
 * the sea for rock, 21 blocks down in a pool some 10000 ticks off, not 140: TE4.)
 *
 * <p>All in path costs, like the search's. To where the goal may hold, not the target itself (see
 * PathGoal#reach): a trip to within 16 blocks of a place priced to the place was 16 blocks of running
 * over what it costs, at the cost map's window edge too, with the goal's ring reaching into the window
 * (E2: the search's estimate 59 ticks over a route of 23).
 */
public final class TravelEstimate {

	private final BlockGetter level;
	private final Inventory inventory;
	private final Mode mode;
	private final BlockPos target;
	private final boolean horizontalOnly;
	/** How far from the target the goal may hold already (see PathGoal#reach). */
	private final double reach;
	private final boolean ceiling;
	private final double walk;
	/**
	 * What its moves may do here: the mode's speed and drop (its health isn't known: the most it may drop),
	 * sprinting as the mode does (its food isn't known), blocks to lay if it has any it may.
	 */
	private final Least.Speeds speeds;
	/** Rock, as taken to be where nothing's known (stone, with what it would dig it with). */
	private final Least.Cell rock = new Least.Cell();
	/** Per block of tunnel through rock; infinite if it can't. */
	private final double tunnel;
	/** Per block across, worked out on the first ask from where it was asked: see {@link #across}. */
	private double across = Double.NaN;
	/** The cheapest of {@link #tunnel} and across over land or sea: see {@link #leastTicks}. */
	private double cheapest = Double.NaN;
	/** Going down at the far end to the target: worked out once. */
	private double descent = Double.NaN;
	private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<double[]> rises = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
	private final IdentityHashMap<BlockState, Double> digs = new IdentityHashMap<>();

	public TravelEstimate(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly) {
		this(level, inventory, mode, target, horizontalOnly, 0);
	}

	/** @param reach how far from the target the goal may hold already (see PathGoal#reach): what's left is to there */
	public TravelEstimate(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly, double reach) {
		this.reach = Math.max(0, reach);
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.target = target;
		this.horizontalOnly = horizontalOnly;
		this.ceiling = Worlds.hasCeiling(level);
		this.walk = 1.0 / mode.speed();
		boolean canBuild = BuildingBlocks.count(inventory) > 0;
		this.speeds = new Least.Speeds(walk, mode.sprint, com.vale.helperbot.path.moves.MoveTimes.off(1, walk), mode.maxDrop, canBuild);
		rock.dig = BlockMap.dig(level, target, Blocks.STONE.defaultBlockState(), inventory, mode, digs);
		this.tunnel = Moves.least(Least.Way.ACROSS, rock, rock, Least.Stance.of(false), speeds);
	}

	/** Running speed the whole way: a lower bound, as nothing goes across faster. */
	public double straight(BlockPos from) {
		return shorter(distance(from)) * walk;
	}

	/**
	 * No more than {@link #ticks} from here, and cheap: the way across alone, at the cheapest rate either
	 * way across has (through rock, over land, over the sea), up and down left out. For the block map,
	 * which starts the window's faces at this and works out what {@link #ticks} says only for those it
	 * gets to (see BlockMap).
	 */
	public double leastTicks(BlockPos from) {
		if (Double.isNaN(cheapest)) {
			Least.Cell open = new Least.Cell(), water = new Least.Cell();
			open.open = true;
			open.dig = 0;
			water.water = true;
			water.dig = 0;
			cheapest = Math.min(tunnel, Math.min(Moves.least(Least.Way.ACROSS, open, open, Least.Stance.of(false), speeds),
					Moves.least(Least.Way.ACROSS, water, open, Least.Stance.of(false), speeds)));
		}
		double horizontal = Math.sqrt(sq(from.getX() - target.getX()) + sq(from.getZ() - target.getZ()));
		return shorter(horizontal) * cheapest;
	}

	/** Ticks left from {@code from}: the cheaper of tunnelling on, or up, across and down. */
	public double ticks(BlockPos from) {
		double horizontal = Math.sqrt(sq(from.getX() - target.getX()) + sq(from.getZ() - target.getZ()));
		if (Double.isNaN(across)) {
			across = across(from);
		}
		double overland = rise(from) + shorter(horizontal) * across + descent();
		return Math.min(shorter(distance(from)) * tunnel, overland);
	}

	/**
	 * A way this long to the target, short by the reach: as far as the goal may already hold. Across and
	 * down at the far end (see {@link #descent}) are each cut short by all of it, which together is less
	 * than any way to the goal, never more.
	 */
	private double shorter(double blocks) {
		return Math.max(0, blocks - reach);
	}

	/**
	 * Up from here to the open air, level by level (see {@link #climb}). In a dimension with a roof there's no
	 * going up: across from where it is.
	 */
	private double rise(BlockPos from) {
		if (ceiling) {
			return 0;
		}
		// Per column, from the lowest asked up, what's left up from each height: the block map asks every
		// height of a column at the window's faces, and from each again up the column was the most of its
		// time (TE6: 6000 asks, 46 ms).
		long key = BlockPos.asLong(from.getX(), 0, from.getZ());
		double[] known = rises.get(key);
		int y = from.getY();
		if (known == null || y < (int) known[0]) {
			int top = top(from.getX(), from.getZ());
			Least.Cell[] column = column(from.getX(), from.getZ(), y + 1, top + 1, false);
			// [0] the height it's from, then from each height up (the last: nothing over it to go into).
			known = new double[Math.max(1, column.length) + 1];
			known[0] = y;
			for (int i = column.length - 2; i >= 0; i--) {
				known[i + 1] = known[i + 2] + climb(column[i], column[i + 1]);
			}
			rises.put(key, known);
		}
		int i = y - (int) known[0] + 1;
		return i < known.length ? known[i] : 0;
	}

	/**
	 * A level up some way or other, its feet to where {@code feet} is: straight up (a block laid, or swum), or by
	 * a step up beside, whatever's there taken to be the same, with a floor to it for all that's known, and the
	 * head under water if that cell is water; the cheaper (see Moves#least). (A step up the target's way has its
	 * block across counted twice, here and in {@link #ticks}: a block's walk a level at the most. Left out, a level
	 * in the open was nothing at all, as up a stair it may be.)
	 */
	private double climb(Least.Cell feet, Least.Cell head) {
		Least.Stance off = Least.Stance.of(feet.water);
		return Math.min(Moves.least(Least.Way.UP, feet, head, off, speeds), Moves.least(Least.Way.ACROSS_UP, feet, head, off, speeds));
	}

	/**
	 * Down at the far end, from the open air to the target: each level going into it from over (see
	 * Moves#least), with the head under water if the cell it leaves is water. Where it can't drop (a fall
	 * onto something hard too far), it digs down beside, through the rock taken to be round it.
	 */
	private double descent() {
		if (!Double.isNaN(descent)) {
			return descent;
		}
		descent = 0;
		if (horizontalOnly || ceiling) {
			return descent;
		}
		int top = top(target.getX(), target.getZ());
		Least.Cell[] column = column(target.getX(), target.getZ(), target.getY(), top + 1, true);
		// Not the levels within reach over the target: the goal may hold with the feet there already.
		int last = Math.max(1, (int) Math.floor(reach) + 1);
		for (int i = column.length - 2; i >= last && descent < Double.POSITIVE_INFINITY; i--) {
			double c = Moves.least(Least.Way.DOWN, column[i], column[i + 1], Least.Stance.of(column[i + 1].water), speeds);
			if (c == Double.POSITIVE_INFINITY) {
				c = Moves.least(Least.Way.DOWN, rock, column[i + 1], Least.Stance.of(false), speeds);
			}
			descent += c;
		}
		return descent;
	}

	/**
	 * The cells of a column from {@code fromY} up to {@code toY}, as the moves see them (see BlockMap#read),
	 * with {@code falls} each with the fall under it (open cells under it in the column, and what they end on), else that's not known.
	 */
	private Least.Cell[] column(int x, int z, int fromY, int toY, boolean falls) {
		int n = Math.max(0, toY - fromY + 1);
		Least.Cell[] cells = new Least.Cell[n];
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int seaFloor = Integer.MIN_VALUE;
		int depth = 0;
		Least.Landing under = Least.Landing.UNKNOWN;
		for (int i = 0; i < n; i++) {
			int y = fromY + i;
			p.set(x, y, z);
			Least.Cell c = new Least.Cell();
			BlockState state = known(p);
			if (state != null) {
				BlockMap.read(level, p, state, inventory, mode, digs, c);
			} else {
				if (seaFloor == Integer.MIN_VALUE) {
					seaFloor = Worlds.seaFloorY(level, x, z);
				}
				if (y >= seaFloor) {
					c.water = true;
					c.dig = 0;
				} else {
					c.dig = rock.dig;
				}
			}
			if (falls) {
				c.drop = depth;
				c.landing = under;
			}
			if (i > 0) {
				cells[i - 1].underWater = cells[i - 1].solid() && c.water;
			}
			if (c.open) {
				depth++;
			} else {
				depth = 0;
				under = c.water ? Least.Landing.WATER : state != null && BlockTable.water(state) ? Least.Landing.UNKNOWN : Least.Landing.HARD;
			}
			cells[i] = c;
		}
		return cells;
	}

	/**
	 * Where the open air starts over this column: the highest of it and a few around. The column alone
	 * is wrong in a shaft (its own, while digging down, was "the surface" all the way down) or a narrow
	 * hole; the cells of the shaft itself are priced on the way up as the open cells they are.
	 */
	private int top(int x, int z) {
		int y = Worlds.surfaceY(level, x, z);
		for (int[] o : new int[][]{{Budgets.Travel.AROUND, 0}, {-Budgets.Travel.AROUND, 0}, {0, Budgets.Travel.AROUND}, {0, -Budgets.Travel.AROUND}}) {
			y = Math.max(y, Worlds.surfaceY(level, x + o[0], z + o[1]));
		}
		return y - 1;
	}

	/**
	 * Per block across, from {@code from} to the target: over land or over the sea, as the moves price
	 * going across into open ground or into water at the top (see Moves#least), by the share of columns
	 * along the way that are sea (one every {@link Budgets.Travel#SAMPLE_EVERY} blocks). Where the chunk is there it's
	 * the block on top; elsewhere world generation's sea bed.
	 */
	private double across(BlockPos from) {
		double dx = target.getX() - from.getX(), dz = target.getZ() - from.getZ();
		int n = (int) Math.max(1, Math.min(Budgets.Travel.MAX_SAMPLES, Math.sqrt(dx * dx + dz * dz) / Budgets.Travel.SAMPLE_EVERY));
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
		Least.Cell open = new Least.Cell(), water = new Least.Cell();
		open.open = true;
		open.dig = 0;
		water.water = true;
		water.dig = 0;
		double overLand = Moves.least(Least.Way.ACROSS, open, open, Least.Stance.of(false), speeds);
		double overSea = Moves.least(Least.Way.ACROSS, water, open, Least.Stance.of(false), speeds);
		double share = sea / (double) n;
		return share * overSea + (1 - share) * overLand;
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

	private double distance(BlockPos from) {
		double dx = from.getX() - target.getX(), dz = from.getZ() - target.getZ();
		double dy = horizontalOnly ? 0 : from.getY() - target.getY();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static double sq(double v) {
		return v * v;
	}
}
