package com.vale.helperbot.path;

import com.vale.helperbot.path.moves.MoveRules;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.function.LongPredicate;

import com.vale.helperbot.path.moves.Least;

/**
 * What's left from a cell to the target, for the order the search looks at cells in (see
 * LocalPathfinder#heuristic): worked out from the blocks of the window, in coarse cells of
 * {@link #size} blocks a side.
 *
 * <p>Each coarse cell gets what crossing it costs at the least, one figure each way (across in x,
 * across in z, up, down), from the blocks in it: across, each slice of it has to be gone through
 * somewhere, so it's the cheapest cell of each slice, added up; up and down, layer by layer, each
 * block reached from the one under (over) it or from beside it (see {@link #vertical}). Water over
 * rock is then cheap across (swum along the top) and dear down (the rock has to be dug), not one
 * figure for the lot. What going into a block costs is what the moves say of themselves: each move
 * in {@link com.vale.helperbot.path.moves.Moves#ALL} gives the least a step of it costs there (see
 * Move#least), and the least of those counts; the map has no rules of its own about walking,
 * swimming, digging or falling, so a new move is known to it by being a move. Blocks are read for
 * them as the search reads them: open, water, or dug with the best tool there is (see
 * {@link BreakTimes}); lava and what can't be dug can't be gone through.
 *
 * <p>Two ways to be: dry (the head out of the water, where it may dig) and wet (the head under, where
 * only what's of the sea is dug, see Guard#ofTheSea). Going into a block, it's wet after if the head
 * is in water there, dry if not: so from the sea it comes up into the air before it digs, and under
 * an island the way is up onto it and down through it, not down the sea bed beside it, which the map
 * took for a way in while it had one figure for both (W66: some 200 ticks for what takes 700, and
 * the search went through a million cells of sea). Crossing a coarse cell dry, it stays dry (to go on
 * dry from the next: let it go wet in there and dig on from the one after, and the sea bed was a way
 * in again); wet, it stays wet, or comes out into a cell with open air in it. One more figure for out
 * of a dry mine up into the sea: dry while it digs the roof, wet after, on into the cell over it wet
 * (that once counted as no way, dry and wet both being shut to it).
 *
 * <p>From the target out (or, with the target beyond the window, in from the window's edge, each
 * edge cell starting at what's left from there by {@link TravelEstimate}), the cheapest way between
 * the centres of coarse cells is worked out, only as far as the search asks: an A* from the target
 * towards the bot (see {@link #steer}), resumed for each cell asked about that isn't settled yet. A
 * block's figure is the cheapest of: straight to the middle of a coarse cell round it, and on from
 * there.
 *
 * <p>Towards the bot, not out every way: the search's first question is the bot's own cell, the one
 * furthest from the target, and out every way (Dijkstra) that settled every cell nearer the target
 * than the bot first, near enough the whole window for a target 100 blocks off on open ground (E2:
 * 0.7 s a search, for an A* that then went 1000 cells along a straight line). Steered by
 * {@link #steer}, which never says more than the moves cost, a cell once settled has the same figure
 * Dijkstra gave it; only fewer are worked out.
 *
 * <p>The least each way, so it errs low: the search can't be steered off a way that's there by it
 * (as the trip estimate did under water, W34), and it's close enough in rock and water that the
 * search goes much straighter than by distance alone (see the TE scenes). It doesn't know the breath:
 * the search checks that step by step, the map only says where to look first.
 */
final class CostMap {
	/** Blocks a side of a coarse cell (a test can set it to measure others: see the TE scenes). */
	static volatile int size = 4;
	private static final double INF = Double.POSITIVE_INFINITY;
	/** Steered by when nothing better is known (a cell the map can't get to the target from). */
	private static final double FAR = 1e7;
	private static final int ACROSS_X = 0, ACROSS_Z = 1, UP = 2, DOWN = 3;
	/** The head out of the water (may dig), or under (only swims): see the class's doc. */
	private static final int DRY = 0, WET = 1;

	private final BlockGetter level;
	private final Inventory inventory;
	private final Mode mode;
	private final TravelEstimate beyond;
	private final BlockPos target;
	private final boolean horizontalOnly;
	/** The target is in the window; its coarse cell (y -1 if its height isn't known). */
	private final boolean inside;
	private final int tx, ty, tz;
	/** How far from the target the goal may hold (see PathGoal#reach), and in coarse cells round its own. */
	private final double reach;
	private final int ring;
	private final int s;
	private final int minX, minY, minZ, maxX, maxY, maxZ;
	private final int nx, ny, nz;
	/** Per coarse cell, dry and wet (cell * 2 + DRY or WET): the cheapest way to the target from its centre. */
	private final double[] dist;
	private final boolean[] settled;
	/** Per coarse cell, four figures dry, four wet (cell * 8 + layer * 4 + ACROSS_X...): NaN until worked out. */
	private final float[] crossing;
	/** Per coarse cell: there's open air in it, where wet turns dry (worked out with the figures). */
	private final boolean[] airy;
	/**
	 * Per coarse cell, dry and wet (cell * 2 + DRY or WET): some block in it can be gone into across by
	 * a move that goes on the diagonal (see Move#diagonal). Where none can, across it both ways is a
	 * zigzag (see {@link #across(int, int, double, double)}).
	 */
	private final boolean[] diagonal;
	/** Per coarse cell: up through it setting off dry and coming out wet (out of a dry mine into the sea). */
	private final float[] upIntoWater;
	/**
	 * Per coarse cell, dry and wet, each way (cell * 6 + layer * 3 + way): the least going into any one of
	 * its blocks costs. For moving a little inside it where it can't be crossed whole (half of it a wall):
	 * at what crossing it costs a block, that was "no way", and a block in a pit by a bedrock wall had no
	 * estimate at all (TE7).
	 */
	private final float[] leastInto;
	/**
	 * Per coarse cell, dry and wet ((cell * 2 + layer) * 4): up from its bottom to its middle, up from its
	 * middle to its top, down from its top to its middle, down from its middle to its bottom (see
	 * {@link #vertical}). Straight up or down from one cell's middle to the next one's, the way goes through
	 * the half of each between them, not all of both. Taken so where one of the two can't be crossed whole:
	 * a cell with rock under and water over had no way down into it with the head under (the rock), nor any
	 * other, and a dry pocket under the sea bed had no way into the sea at all (TE11: "no way", 10 million,
	 * for a route of 596). Not everywhere: taken for every way up and down, the estimate in a sea cave
	 * changed enough that the search, which keeps a route or two a cell for each band of breath, kept the
	 * wrong ones first and found no way out of the air hole at all (WB5, 0 of 3).
	 */
	private final float[] halves;
	private static final int UP_IN = 0, UP_OUT = 1, DOWN_IN = 2, DOWN_OUT = 3;
	/**
	 * Ways to go on from, by their figure and what's left from there to the bot at the least (see
	 * {@link #steer}): bits of the double, positive doubles sort like their bits.
	 */
	private final LongHeapPriorityQueue queue = new LongHeapPriorityQueue();
	/** Where the search sets off from, the middle of the bot's block (x and z): what the map is steered to. */
	private final double fromX, fromZ;
	/**
	 * Per block across, the least any move says going into any block costs (see {@link #steer}), the
	 * previous route's share and a hair for the figures kept as floats taken off: never more than a
	 * coarse cell's figure across over its width.
	 */
	private final double perBlock;
	/** The moves' speeds for this search (see Least.Speeds). */
	private final Least.Speeds speeds;
	/**
	 * Cells of the previous route, which the search charges a share of (see LocalPathfinder#FAVOR_PREVIOUS):
	 * so the map does too, or along that route it said more than the search pays (it once did).
	 */
	private final LongPredicate favored;
	private final double favor;
	private final IdentityHashMap<BlockState, Double> digs = new IdentityHashMap<>();
	private final Least.Cell feetCell = new Least.Cell(), headCell = new Least.Cell();
	private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
	/** Time it took (for the TE scenes). */
	long nanos;

	/**
	 * @param from where the search sets off (the map is worked out towards it, see {@link #steer})
	 * @param minX the window, inclusive, in blocks; {@code target} may be anywhere
	 * @param sprintSwim it may sprint-swim on the food it has (see Planner#sprintSwim)
	 * @param reach how far from the target the goal may hold (see PathGoal#reach)
	 * @param favored cells of the previous route, charged {@code favor} of the cost (see {@link #favored})
	 * @param maxDrop the highest drop onto something hard it may take now (see Least.Speeds)
	 * @param canBuild it may lay blocks (see Least.Speeds)
	 */
	CostMap(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly, TravelEstimate beyond, BlockPos from,
			int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean sprintSwim, double reach,
			LongPredicate favored, double favor, int maxDrop, boolean canBuild) {
		long t0 = System.nanoTime();
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.beyond = beyond;
		this.s = size;
		this.reach = Math.max(0, reach);
		this.ring = (int) Math.ceil(this.reach / s) + 1;
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.maxX = maxX;
		this.maxY = maxY;
		this.maxZ = maxZ;
		nx = (maxX - minX) / s + 1;
		ny = (maxY - minY) / s + 1;
		nz = (maxZ - minZ) / s + 1;
		int n = nx * ny * nz;
		dist = new double[n * 2];
		Arrays.fill(dist, INF);
		settled = new boolean[n * 2];
		airy = new boolean[n];
		diagonal = new boolean[n * 2];
		upIntoWater = new float[n];
		leastInto = new float[n * 6];
		halves = new float[n * 8];
		crossing = new float[n * 8];
		Arrays.fill(crossing, Float.NaN);
		this.favored = favored;
		this.favor = favor;
		// Sprinting it may swim faster: the least of both (see Air#swimTicks). A fall gets faster as it
		// goes: per block, the least is over the whole height of the window.
		int height = maxY - minY + 1;
		speeds = new Least.Speeds(1.0 / mode.speed(), sprintSwim, Vanilla.fallTicks(height) / height, maxDrop, canBuild, false);
		fromX = point(from.getX());
		fromZ = point(from.getZ());
		perBlock = leastAcross(speeds) * Math.min(1, favor) * (1 - 1e-6);

		boolean inside = target.getX() >= minX && target.getX() <= maxX && target.getZ() >= minZ && target.getZ() <= maxZ
				&& (horizontalOnly || (target.getY() >= minY && target.getY() <= maxY));
		this.target = target;
		this.horizontalOnly = horizontalOnly;
		this.inside = inside;
		if (inside) {
			// The target's coarse cell and those round it, as far as the goal reaches and one more, start at
			// what's left straight from their middle to where the goal may hold: from the middle of its own
			// the target can be 2 blocks off, and the cells next to it nearer than that middle (from its
			// middle alone the start was 12 ticks over, TE1).
			tx = (target.getX() - minX) / s;
			ty = horizontalOnly ? -1 : (target.getY() - minY) / s;
			tz = (target.getZ() - minZ) / s;
			for (int ix = Math.max(0, tx - ring); ix <= Math.min(nx - 1, tx + ring); ix++) {
				for (int iz = Math.max(0, tz - ring); iz <= Math.min(nz - 1, tz + ring); iz++) {
					for (int iy = horizontalOnly ? 0 : Math.max(0, ty - ring); iy <= (horizontalOnly ? ny - 1 : Math.min(ny - 1, ty + ring)); iy++) {
						int cell = index(ix, iy, iz);
						boolean own = ix == tx && iz == tz && (horizontalOnly || iy == ty);
						for (int layer = DRY; layer <= WET; layer++) {
							// From the cell's middle, as the ways between cells and on to a block go (see #between):
							// from the block by it, half a block off each way, a cell beside the target started up
							// to most of a block's way too dear (E2, 1 tick over by the target on open land).
							double d = straight(middle(minX, maxX, ix), middle(minY, maxY, iy), middle(minZ, maxZ, iz), cell, layer);
							// The target's own cell may be one there's no way across (half of it a wall), and
							// straight from its middle then is "no way": nothing, which is never too much, or the
							// map has nowhere to start from (TE7, in a box of bedrock).
							seed(cell * 2 + layer, own && d == INF ? 0 : d);
						}
					}
				}
			}
		} else {
			tx = ty = tz = -1;
			// In from the edge: each edge cell at what's left from its middle, as far as anyone knows.
			for (int ix = 0; ix < nx; ix++) {
				for (int iy = 0; iy < ny; iy++) {
					for (int iz = 0; iz < nz; iz++) {
						if (ix == 0 || iy == 0 || iz == 0 || ix == nx - 1 || iy == ny - 1 || iz == nz - 1) {
							double d = beyond.ticks(blockAtMiddle(ix, iy, iz));
							seed(index(ix, iy, iz) * 2 + DRY, d);
							seed(index(ix, iy, iz) * 2 + WET, d);
						}
					}
				}
			}
			// And where the goal may hold inside the window already (its reach coming into it from a target
			// beyond): each cell it may reach into starts at what's left from there too. From the edge alone
			// those cells were a stretch more off than they are, the way on from the edge counted on top
			// (E2: a trip to within 16 blocks of a place, 28 ticks over a route of 23).
			if (this.reach > 0) {
				for (int ix = 0; ix < nx; ix++) {
					for (int iy = 0; iy < ny; iy++) {
						for (int iz = 0; iz < nz; iz++) {
							if (mayHold(ix, iy, iz)) {
								double d = beyond.ticks(blockAtMiddle(ix, iy, iz));
								seed(index(ix, iy, iz) * 2 + DRY, d);
								seed(index(ix, iy, iz) * 2 + WET, d);
							}
						}
					}
				}
			}
		}
		nanos += System.nanoTime() - t0;
	}

	/** What's left from here: by the middles of the coarse cells round it (and by the target, straight to it). */
	double ticks(BlockPos pos) {
		long t0 = System.nanoTime();
		int own = own(pos);
		int ox = own / (ny * nz), oy = (own / nz) % ny, oz = own % nz;
		// Wet with the head under water there.
		at.set(pos.getX(), pos.getY() + 1, pos.getZ());
		int layer = Worlds.loaded(level, at) && LocalPathfinder.isWater(level, at) ? WET : DRY;
		double near = INF;
		if (inside) {
			// By the target, straight to it from the block itself too: the figures of the middles round it
			// don't come down to nothing at the target.
			if (Math.abs(ox - tx) <= ring && Math.abs(oz - tz) <= ring && (horizontalOnly || Math.abs(oy - ty) <= ring)) {
				near = straight(pos, own, layer);
			}
		} else if (ox == 0 || oy == 0 || oz == 0 || ox == nx - 1 || oy == ny - 1 || oz == nz - 1) {
			// At the window's edge, what's left beyond it from the block itself, not only from the middle of
			// its coarse cell: by the middles alone the least was 2 blocks in from the edge, never at it, and
			// a search that stops once the nearest cell is at the edge went on to its limit every time (40000
			// cells for each stretch of a walk on open land, where 1500 did).
			near = beyond.ticks(pos);
		} else if (reach > 0 && mayHold(ox, oy, oz)) {
			// Where the goal's reach comes into the window from a target beyond: from the block itself too,
			// as at the edge. By the middles round it alone, a block where the goal holds already was still
			// some way off (E2: 2.5 ticks at the end of a route).
			near = beyond.ticks(pos);
		}
		// Straight to the middle of one of the coarse cells round it, then on from there: the cheapest.
		// Smooth (a block on it changes it by no more than a block's cost), and the ground under it, dear to
		// cross, is just not the cheapest. (Between the middles by where it was, it was charged for the
		// rock under it: TE1, 8% over on open land; and kept to its own cell's figure it went in steps a
		// cell high, and the search went through cells again and again.)
		double sum = INF;
		for (int jx = Math.max(0, ox - 1); jx <= Math.min(nx - 1, ox + 1); jx++) {
			for (int jy = Math.max(0, oy - 1); jy <= Math.min(ny - 1, oy + 1); jy++) {
				for (int jz = Math.max(0, oz - 1); jz <= Math.min(nz - 1, oz + 1); jz++) {
					int cell = index(jx, jy, jz);
					double d = settle(cell * 2 + layer);
					if (d < sum) {
						sum = Math.min(sum, d + between(pos, cell, own, layer));
					}
				}
			}
		}
		nanos += System.nanoTime() - t0;
		sum = Math.min(sum, near);
		return sum == INF ? FAR + beyond.straight(pos) : sum;
	}

	/** Straight from the block to the middle of coarse cell {@code to}, at the cheaper rates of it and the block's own. */
	private double between(BlockPos from, int to, int own, int layer) {
		int jx = to / (ny * nz), jy = (to / nz) % ny, jz = to % nz;
		double dx = Math.abs(middle(minX, maxX, jx) - point(from.getX())), dz = Math.abs(middle(minZ, maxZ, jz) - point(from.getZ()));
		double dy = middle(minY, maxY, jy) - point(from.getY());
		double c = across(times(dx, rate(own, to, layer, 1, 0, 0)), times(dz, rate(own, to, layer, 0, 0, 1)));
		return Math.abs(dy) < 1e-9 ? c : Math.max(c, times(Math.abs(dy), rate(own, to, layer, 0, dy > 0 ? 1 : -1, 0)));
	}

	/**
	 * Blocks to go times the cost of each: none to go is nothing, whatever going that way would cost. (0
	 * times infinite is NaN, and a NaN estimate threw the search's order out: to pick up dirt a block off,
	 * by the bedrock, a route of 20 steps dug round through the stone, RB1.)
	 */
	private static double times(double blocks, double each) {
		return blocks == 0 ? 0 : blocks * each;
	}

	// ---- Points. Every point the map works with is in one frame: a block's own coordinates are its
	// corner, its centre half a block in (see #point). A block becomes a point only by #point, a coarse
	// cell only by #middle; a cell becomes a block only by #blockAtMiddle, for what takes blocks alone.
	// (Two frames side by side once had a cell's middle half a block off each way from where the ways
	// to it went: 1 tick over by the target, E2.)

	/** A block's centre along one way, as a point: the one way a block becomes a point. */
	private static double point(int block) {
		return block + 0.5;
	}

	/**
	 * The middle of coarse cell {@code i} along one way, as a point (see {@link #point}): with 4 blocks a
	 * side, on the line between its second block and its third (cells at the window's end are cut short).
	 */
	private double middle(int min, int max, int i) {
		int lo = min + i * s;
		return (lo + Math.min(max + 1, lo + s)) / 2.0;
	}

	/**
	 * The block coarse cell (ix, iy, iz)'s middle is on the corner of (the one past it each way): for
	 * what takes blocks alone, the trip estimate. Up to half a block off the middle each way, the one
	 * place a cell is taken for a block.
	 */
	private BlockPos blockAtMiddle(int ix, int iy, int iz) {
		return new BlockPos(Math.min(maxX, minX + ix * s + s / 2), Math.min(maxY, minY + iy * s + s / 2), Math.min(maxZ, minZ + iz * s + s / 2));
	}

	/**
	 * Straight to where the goal may hold, short of the target by its reach, from {@code from} (in coarse
	 * cell {@code cell}): along each way, the blocks
	 * to go at the rates of this cell and the target's (see #half), put together as for a move between
	 * coarse cells (see {@link #cost}).
	 */
	private double straight(BlockPos from, int cell, int layer) {
		return straight(point(from.getX()), point(from.getY()), point(from.getZ()), cell, layer);
	}

	/** The same from a point (see {@link #point}), to the target's centre. */
	private double straight(double px, double py, double pz, int cell, int layer) {
		int tcell = index(tx, horizontalOnly ? (cell / nz) % ny : ty, tz);
		double dx = Math.abs(px - point(target.getX())), dz = Math.abs(pz - point(target.getZ()));
		double dy = horizontalOnly ? 0 : point(target.getY()) - py;
		// Only as far as where the goal may hold: the way to the target, short by the reach.
		double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double shorter = length <= reach ? 0 : (length - reach) / length;
		dx *= shorter;
		dy *= shorter;
		dz *= shorter;
		int sy = dy > 0 ? 1 : dy < 0 ? -1 : 0;
		double c = across(times(dx, half(cell, tcell, layer, 1, 0, 0)), times(dz, half(cell, tcell, layer, 0, 0, 1)));
		return sy == 0 ? c : Math.max(c, times(Math.abs(dy), half(cell, tcell, layer, 0, sy, 0)));
	}

	/**
	 * Per block, moving this way, from a cell by the target to the target: half of each (from its middle
	 * the way crosses half of it and some of the target's). Not the cheaper of the two: beside an island
	 * the sea bed's cell, which can't be dug down from the water, went down at the target's cell's rate,
	 * as if it could (W66). Between a block and the middles round it the cheaper still goes (see #rate):
	 * with half of each there, across the sea the route found cost half again the best one (TE5).
	 */
	private double half(int a, int b, int layer, int dx, int dy, int dz) {
		return (cost(a, layer, dx, dy, dz) + cost(b, layer, dx, dy, dz)) / (2.0 * s);
	}

	/**
	 * Per block, moving this way: the cheaper of the two coarse cells' crossings, over the size of a cell;
	 * where neither can be crossed whole, the least going into a block of either (see {@link #leastInto}).
	 */
	private double rate(int a, int b, int layer, int dx, int dy, int dz) {
		double r = Math.min(cost(a, layer, dx, dy, dz), cost(b, layer, dx, dy, dz)) / s;
		if (r < INF) {
			return r;
		}
		int way = dy > 0 ? Least.Way.UP.ordinal() : dy < 0 ? Least.Way.DOWN.ordinal() : Least.Way.ACROSS.ordinal();
		return Math.min(leastInto[a * 6 + layer * 3 + way], leastInto[b * 6 + layer * 3 + way]);
	}

	/** The coarse cell a block is in. */
	private int own(BlockPos pos) {
		return index(clamp((pos.getX() - minX) / s, nx), clamp((pos.getY() - minY) / s, ny), clamp((pos.getZ() - minZ) / s, nz));
	}

	/** Goes on with the cheapest ways out from the target till this one (cell * 2 + DRY or WET) is known. */
	private double settle(int state) {
		while (!settled[state] && !queue.isEmpty()) {
			long top = queue.dequeueLong();
			int ms = (int) (top & 0xFFFFFFL);
			if (settled[ms] || top >>> 24 > key(ms, dist[ms]) >>> 24) {
				continue; // (a way here since found cheaper)
			}
			settled[ms] = true;
			int m = ms >> 1, layer = ms & 1;
			// The other way of being here, at no cost: dry goes into the water anywhere, wet comes out only
			// where there's air. (From the target out, it's the way round: from wet here dry is as near; from
			// dry here wet is, if there's air.)
			int other = m * 2 + (1 - layer);
			if (!settled[other] && (layer == WET || airy(m)) && dist[ms] < dist[other]) {
				dist[other] = dist[ms];
				push(other, dist[ms]);
			}
			int mx = m / (ny * nz), my = (m / nz) % ny, mz = m % nz;
			if (layer == WET) {
				// Dry in the one under, up through a roof into the water.
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						int jx = mx - dx, jy = my - 1, jz = mz - dz;
						if (jx < 0 || jy < 0 || jz < 0 || jx >= nx || jz >= nz) {
							continue;
						}
						int ns = index(jx, jy, jz) * 2 + DRY;
						if (settled[ns]) {
							continue;
						}
						// Out of the dry into the water in the one under, or in this one (the roof and the water
						// over it in this one: from its middle, wet; TE7).
						double nd = dist[ms] + Math.min(upIntoWater(ns >> 1, dx, dz) + cost(m, WET, dx, 1, dz),
								cost(ns >> 1, DRY, dx, 1, dz) + upIntoWater(m, dx, dz)) / 2;
						if (nd < dist[ns]) {
							dist[ns] = nd;
							push(ns, nd);
						}
					}
				}
			}
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						int jx = mx - dx, jy = my - dy, jz = mz - dz;
						if ((dx | dy | dz) == 0 || jx < 0 || jy < 0 || jz < 0 || jx >= nx || jy >= ny || jz >= nz) {
							continue;
						}
						int nb = index(jx, jy, jz);
						int ns = nb * 2 + layer;
						if (settled[ns]) {
							continue;
						}
						// From its centre into this one's (moving dx, dy, dz): half of each, the slowest way it moves;
						// straight up or down, the halves it goes through (see #halves).
						double step = (cost(nb, layer, dx, dy, dz) + cost(m, layer, dx, dy, dz)) / 2;
						if (step == INF && dx == 0 && dz == 0) {
							step = vertically(nb, layer, m, layer, dy); // (one of them can't be crossed whole: see #halves)
						}
						double nd = dist[ms] + step;
						if (nd < dist[ns]) {
							dist[ns] = nd;
							push(ns, nd);
						}
						// Wet there, dry here: out of the water in that one, where there's air.
						int wet = nb * 2 + WET;
						if (layer == DRY && !settled[wet] && airy(nb)) {
							double wstep = (cost(nb, WET, dx, dy, dz) + cost(m, DRY, dx, dy, dz)) / 2;
							if (wstep == INF && dx == 0 && dz == 0) {
								wstep = vertically(nb, WET, m, DRY, dy); // (see #halves)
							}
							double wd = dist[ms] + wstep;
							if (wd < dist[wet]) {
								dist[wet] = wd;
								push(wet, wd);
							}
						}
					}
				}
			}
		}
		return settled[state] ? dist[state] : INF;
	}

	/**
	 * Across in x and z at once, from what each alone costs: as a diagonal goes (both at a time, the root
	 * of the squares), not the slower of the two. With the slower, a block to the side cost nothing, and
	 * the search spread out sideways (TE1: twice the cells of plain distance). Only for what may go on
	 * the diagonal: see the other across.
	 */
	private static double across(double x, double z) {
		return x == 0 ? z : z == 0 ? x : Math.sqrt(x * x + z * z);
	}

	/**
	 * Across coarse cell {@code cell} in x and z at once, from what each alone costs ({@code x}, {@code z}):
	 * as a diagonal goes where some move that goes on the diagonal can go into a block of it; where none
	 * can (all of it to dig, in rock), x + z. There every block is gone into by a move that only goes
	 * straight (see Move#diagonal), each step along one way: into each slice across x by a step along x,
	 * into each across z by another along z, each at least that slice's cheapest block, so the two
	 * figures added up are still the least. (As a diagonal it was 71% of that at worst, and in rock the
	 * search went through more cells for it: TE2.) Where some block can be walked or swum into, the way
	 * may go on the diagonal there, and the diagonal it stays.
	 */
	private double across(int cell, int layer, double x, double z) {
		return diagonal[cell * 2 + layer] ? across(x, z) : x + z;
	}

	/**
	 * Crossing this coarse cell moving (dx, dy, dz), dry or wet: across as a diagonal goes (see
	 * {@link #across}), and up or down at the same time (a stair, a dive): the slower of the two.
	 */
	private double cost(int cell, int layer, int dx, int dy, int dz) {
		if (Float.isNaN(crossing[cell * 8])) {
			work(cell);
		}
		int f = cell * 8 + layer * 4;
		double c = across(cell, layer, dx != 0 ? crossing[f + ACROSS_X] : 0, dz != 0 ? crossing[f + ACROSS_Z] : 0);
		if (dy > 0) {
			c = Math.max(c, crossing[f + UP]);
		} else if (dy < 0) {
			c = Math.max(c, crossing[f + DOWN]);
		}
		return c;
	}

	/**
	 * Straight up ({@code dy} 1) or down (-1) from the middle of coarse cell {@code a} ({@code la}: dry or wet
	 * there) to the middle of {@code b}, the one over or under it ({@code lb}): out of the half of {@code a}
	 * towards {@code b} and into the half of {@code b} towards {@code a} (see {@link #halves}).
	 */
	private double vertically(int a, int la, int b, int lb, int dy) {
		if (Float.isNaN(crossing[a * 8])) {
			work(a);
		}
		if (Float.isNaN(crossing[b * 8])) {
			work(b);
		}
		return dy > 0 ? halves[(a * 2 + la) * 4 + UP_OUT] + halves[(b * 2 + lb) * 4 + UP_IN]
				: halves[(a * 2 + la) * 4 + DOWN_OUT] + halves[(b * 2 + lb) * 4 + DOWN_IN];
	}

	/** Up through this coarse cell (moving dx, dz across too) setting off dry, coming out wet: see {@link #upIntoWater}. */
	private double upIntoWater(int cell, int dx, int dz) {
		if (Float.isNaN(crossing[cell * 8])) {
			work(cell);
		}
		int f = cell * 8 + DRY * 4;
		return Math.max(across(cell, DRY, dx != 0 ? crossing[f + ACROSS_X] : 0, dz != 0 ? crossing[f + ACROSS_Z] : 0), upIntoWater[cell]);
	}

	private boolean airy(int cell) {
		if (Float.isNaN(crossing[cell * 8])) {
			work(cell);
		}
		return airy[cell];
	}

	/**
	 * The figures of a coarse cell, dry and wet, from its blocks (and the row over it, for the head):
	 * across, each slice's cheapest block, added up over the slices; up and down, layer by layer, dry
	 * or wet as it goes (see {@link #vertical}). Going into each block costs what the moves say (see
	 * {@link #enter}).
	 */
	private void work(int cell) {
		int cx = cell / (ny * nz), cy = (cell / nz) % ny, cz = cell % nz;
		int x0 = minX + cx * s, y0 = minY + cy * s, z0 = minZ + cz * s;
		int sx = Math.min(s, maxX - x0 + 1), sy = Math.min(s, maxY - y0 + 1), sz = Math.min(s, maxZ - z0 + 1);
		int blocks = sx * sy * sz;
		// Per block ((i * sy + j) * sz + k), starting dry or wet and going each way; and wet after it or not.
		if (in == null) {
			in = new double[2][3][s * s * s];
			wetAfter = new boolean[s * s * s];
		}
		double[][][] in = this.in;
		boolean[] wetAfter = this.wetAfter;
		for (int i = 0; i < sx; i++) {
			for (int k = 0; k < sz; k++) {
				// Up the column: each block and the one over it.
				Least.Cell feet = feetCell, head = headCell;
				describe(x0 + i, y0, z0 + k, feet);
				for (int j = 0; j < sy; j++) {
					describe(x0 + i, y0 + j + 1, z0 + k, head);
					int b = (i * sy + j) * sz + k;
					boolean cheaper = favored.test(BlockPos.asLong(x0 + i, y0 + j, z0 + k));
					double[] e = entries(feet, head);
					for (int layer = DRY; layer <= WET; layer++) {
						for (int way = 0; way < 3; way++) {
							double c = e[layer * 3 + way];
							in[layer][way][b] = cheaper ? c * favor : c;
						}
					}
					wetAfter[b] = head.water;
					for (int layer = DRY; layer <= WET; layer++) {
						// (Dry, not a block it goes wet in: dry, it doesn't go there, see below.)
						if (e[6 + layer] != 0 && (layer == WET || !head.water)) {
							diagonal[cell * 2 + layer] = true;
						}
					}
					if (!head.water && head.open && feet.clear()) {
						airy[cell] = true; // somewhere to have the head out in the open air
					}
					Least.Cell t = feet;
					feet = head;
					head = t;
				}
			}
		}
		int across = Least.Way.ACROSS.ordinal();
		for (int layer = DRY; layer <= WET; layer++) {
			double[] sliceX = new double[sx], sliceZ = new double[sz];
			Arrays.fill(sliceX, INF);
			Arrays.fill(sliceZ, INF);
			for (int i = 0; i < sx; i++) {
				for (int j = 0; j < sy; j++) {
					for (int k = 0; k < sz; k++) {
						int b = (i * sy + j) * sz + k;
						// Dry, it stays dry: not into a block with the head in water (see the class's doc).
						double c = layer == DRY && wetAfter[b] ? INF : in[layer][across][b];
						sliceX[i] = Math.min(sliceX[i], c);
						sliceZ[k] = Math.min(sliceZ[k], c);
					}
				}
			}
			int f = cell * 8 + layer * 4;
			crossing[f + ACROSS_X] = (float) sum(sliceX);
			crossing[f + ACROSS_Z] = (float) sum(sliceZ);
			int up = Least.Way.UP.ordinal(), down = Least.Way.DOWN.ordinal();
			crossing[f + UP] = (float) vertical(in, wetAfter, up, layer, layer, sx, sy, sz, 0, sy);
			crossing[f + DOWN] = (float) vertical(in, wetAfter, down, layer, layer, sx, sy, sz, 0, sy);
			// Half of it up or down (see #halves). With 4 layers: up in, its layers 0 and 1; up out, 2 and 3;
			// down in, 3 and 2; down out, 1 and 0. Cut short to an odd number at the window's end, the middle
			// layer is going in, not going out (the middle is in it).
			int h = (cell * 2 + layer) * 4;
			halves[h + UP_IN] = (float) vertical(in, wetAfter, up, layer, layer, sx, sy, sz, 0, (sy + 1) / 2);
			halves[h + UP_OUT] = (float) vertical(in, wetAfter, up, layer, layer, sx, sy, sz, (sy + 1) / 2, sy);
			halves[h + DOWN_IN] = (float) vertical(in, wetAfter, down, layer, layer, sx, sy, sz, sy / 2, sy);
			halves[h + DOWN_OUT] = (float) vertical(in, wetAfter, down, layer, layer, sx, sy, sz, 0, sy / 2);
		}
		upIntoWater[cell] = (float) vertical(in, wetAfter, Least.Way.UP.ordinal(), DRY, WET, sx, sy, sz, 0, sy);
		for (int layer = DRY; layer <= WET; layer++) {
			for (int way = 0; way < 3; way++) {
				double least = INF;
				for (int b = 0; b < blocks; b++) {
					if (layer == WET || !wetAfter[b]) {
						least = Math.min(least, in[layer][way][b]);
					}
				}
				leastInto[cell * 6 + layer * 3 + way] = (float) least;
			}
		}
	}

	/** Per coarse cell, reused: see {@link #work}. */
	private double[][][] in;
	private boolean[] wetAfter;
	/**
	 * What the moves said for each kind of feet and head (dry and wet, each way): asked once a kind. A
	 * window has few kinds (air over air, stone over stone, water over water...), and asking every move
	 * about every block made the map twice as slow.
	 */
	private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<double[]>> asked =
			new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();

	private double[] entries(Least.Cell feet, Least.Cell head) {
		long f = kind(feet), h = kind(head);
		var byHead = asked.get(f);
		if (byHead == null) {
			byHead = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
			asked.put(f, byHead);
		}
		double[] e = byHead.get(h);
		if (e == null) {
			// Each way dry and wet, then dry and wet whether a move that goes on the diagonal can go in (1 or 0).
			e = new double[8];
			for (int layer = DRY; layer <= WET; layer++) {
				for (Least.Way way : Least.Way.values()) {
					e[layer * 3 + way.ordinal()] = enter(way, feet, head, layer == WET);
				}
				e[6 + layer] = com.vale.helperbot.path.moves.Moves.diagonalInto(feet, head, layer == WET, speeds) ? 1 : 0;
			}
			byHead.put(h, e);
		}
		return e;
	}

	/**
	 * All a move is told of a cell, in one number: what digging it costs (but for the last bits of it),
	 * whether it's open, water, of the sea, and the fall under it (deeper than any drop it may take is
	 * all the same).
	 */
	private long kind(Least.Cell c) {
		long drop = Math.min(c.drop, speeds.maxDrop() + 1);
		return (Double.doubleToLongBits(c.dig) & ~0xFFFL) | (c.open ? 1 : 0) | (c.water ? 2 : 0) | (c.sea ? 4 : 0)
				| (long) c.landing.ordinal() << 3 | drop << 5;
	}

	/** Going into a block {@code way}: the least any move says it costs (see Moves#least). */
	private double enter(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet) {
		return com.vale.helperbot.path.moves.Moves.least(way, feet, head, wet, speeds);
	}

	/**
	 * Up (or down) through a coarse cell at the least, setting off {@code start}, coming out {@code end}:
	 * a layer of blocks at a time, each reached from the one under (over) it or from beside it in the same
	 * layer; the cheapest at the far side. Dry, going into a block with the head in water makes it wet,
	 * and from there it goes on wet; wet, it stays wet (out of the water is between coarse cells, see
	 * #settle). Not the cheapest block of each layer added up: those needn't be over each other, and with
	 * the sea beside an island the top layers were the water's, the bottom ones under the island, as if
	 * it could go down in the water and on down under the island (W66). Only its layers j0 to j1 (half of
	 * it, see {@link #halves}; none, nothing).
	 */
	private static double vertical(double[][][] in, boolean[] wetAfter, int way, int start, int end, int sx, int sy, int sz, int j0, int j1) {
		boolean up = way == Least.Way.UP.ordinal();
		int across = Least.Way.ACROSS.ordinal();
		int cols = sx * sz;
		// The least to be in each column, dry ([c]) or wet ([cols + c]), so far.
		double[] cur = new double[cols * 2];
		Arrays.fill(cur, INF);
		for (int c = 0; c < cols; c++) {
			cur[start * cols + c] = 0;
		}
		double[] next = new double[cols * 2];
		for (int l = 0; l < j1 - j0; l++) {
			int j = up ? j0 + l : j1 - 1 - l;
			Arrays.fill(next, INF);
			for (int i = 0; i < sx; i++) {
				for (int k = 0; k < sz; k++) {
					int c = i * sz + k, b = (i * sy + j) * sz + k;
					// Dry stays dry, or goes wet with the head in water; wet stays wet.
					int dryAfter = wetAfter[b] ? cols + c : c;
					next[dryAfter] = Math.min(next[dryAfter], cur[c] + in[DRY][way][b]);
					next[cols + c] = Math.min(next[cols + c], cur[cols + c] + in[WET][way][b]);
				}
			}
			// Across in the layer, till nothing gets cheaper (a few goes: 16 blocks at most).
			boolean changed = true;
			for (int pass = 0; changed && pass < cols; pass++) {
				changed = false;
				for (int i = 0; i < sx; i++) {
					for (int k = 0; k < sz; k++) {
						int c = i * sz + k, b = (i * sy + j) * sz + k, dryAfter = wetAfter[b] ? cols + c : c;
						for (int n = 0; n < 4; n++) {
							int ni = i + (n == 0 ? -1 : n == 1 ? 1 : 0), nk = k + (n == 2 ? -1 : n == 3 ? 1 : 0);
							if (ni < 0 || nk < 0 || ni >= sx || nk >= sz) {
								continue;
							}
							int nc = ni * sz + nk;
							double d = next[nc] + in[DRY][across][b], w = next[cols + nc] + in[WET][across][b];
							if (d < next[dryAfter]) {
								next[dryAfter] = d;
								changed = true;
							}
							if (w < next[cols + c]) {
								next[cols + c] = w;
								changed = true;
							}
						}
					}
				}
			}
			double[] t = cur;
			cur = next;
			next = t;
		}
		double least = INF;
		for (int c = 0; c < cols; c++) {
			least = Math.min(least, cur[end * cols + c]);
		}
		return least;
	}

	/**
	 * Per column (x, z) of the window, from its bottom up: for each height, how many open cells are under
	 * it (not counting itself), and what's under those (see Least.Cell#drop). Worked out once a column.
	 */
	private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<int[]> falls = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
	private static final Least.Landing[] LANDINGS = Least.Landing.values();

	private void fallUnder(int x, int y, int z, Least.Cell c) {
		long key = BlockPos.asLong(x, 0, z);
		int[] column = falls.get(key);
		if (column == null) {
			// Two ints a height: open cells under it, and what they end on (a Landing's ordinal). Under
			// the window's bottom isn't known: a fall into there may end anywhere.
			int top = maxY + 2;
			column = new int[(top - minY + 1) * 2];
			int depth = 0;
			Least.Landing under = Least.Landing.UNKNOWN;
			for (int yy = minY; yy <= top; yy++) {
				int i = (yy - minY) * 2;
				column[i] = depth;
				column[i + 1] = under.ordinal();
				at.set(x, yy, z);
				if (!Worlds.loaded(level, at) || level.getBlockState(at).is(Blocks.VOID_AIR)) {
					depth = 0;
					under = Least.Landing.UNKNOWN;
				} else if (LocalPathfinder.isWater(level, at)) {
					depth = 0;
					under = Least.Landing.WATER;
				} else if (LocalPathfinder.isPassable(level, at)) {
					depth++; // open: one more under the cell over it, landing where this one would
				} else {
					depth = 0;
					under = Least.Landing.HARD;
				}
			}
			falls.put(key, column);
		}
		int i = (y - minY) * 2;
		if (i < 0 || i + 1 >= column.length) {
			c.drop = 0;
			c.landing = Least.Landing.UNKNOWN;
			return;
		}
		c.drop = column[i];
		c.landing = LANDINGS[column[i + 1]];
	}

	/** The block there, as the moves see it (see Least.Cell): open, water to swim, or a block and what digging it costs. */
	private void describe(int x, int y, int z, Least.Cell c) {
		at.set(x, y, z);
		c.open = false;
		c.water = false;
		c.dig = INF;
		c.sea = false;
		fallUnder(x, y, z, c);
		at.set(x, y, z);
		if (!Worlds.loaded(level, at)) {
			return;
		}
		BlockState state = level.getBlockState(at);
		if (state.is(Blocks.VOID_AIR)) {
			return;
		}
		read(level, at, state, inventory, mode, digs, c);
	}

	/**
	 * A block as the moves see it (see Least.Cell): open, water to swim, or a block and what digging it
	 * costs as the search prices it (its time with the best tool, the mode's reluctance, the tool's wear).
	 * For the cost map and the trip estimate alike. The fall under it is the caller's.
	 */
	static void read(BlockGetter level, BlockPos at, BlockState state, Inventory inventory, Mode mode,
					 IdentityHashMap<BlockState, Double> digs, Least.Cell c) {
		c.open = false;
		c.water = false;
		c.dig = INF;
		c.sea = false;
		if (LocalPathfinder.isWater(level, at)) {
			if (LocalPathfinder.isOpenWater(level, at)) {
				c.water = true;
				c.dig = 0;
				return;
			}
		} else if (LocalPathfinder.isPassable(level, at)) {
			c.open = true;
			c.dig = 0;
			return;
		}
		c.sea = com.vale.helperbot.guard.Guard.ofTheSea(state);
		c.dig = dig(level, at, state, inventory, mode, digs);
	}

	/** Digging a block like this out, as the estimates price it (see {@link #read}); infinite if it can't be. Kept a state. */
	static double dig(BlockGetter level, BlockPos at, BlockState state, Inventory inventory, Mode mode, IdentityHashMap<BlockState, Double> digs) {
		Double known = digs.get(state);
		if (known == null) {
			double cost;
			if (BlockTable.dangerous(state) || BlockTable.empty(state, level, at)) {
				cost = INF; // lava, fire, a fence's top: nothing to dig
			} else {
				int ticks = BreakTimes.estimateTicks(inventory, level, at, state);
				// The wear as the search charges it for every block it digs (see LocalPathfinder#clearCost):
				// with it left out, a block of rock was 12% under in the cost map (iron pickaxe, TE2).
				cost = ticks == Integer.MAX_VALUE ? INF
						: (ticks + MoveRules.BREAK_OVERHEAD) * mode.digCostFactor + BreakTimes.wearCost(inventory, state);
			}
			digs.put(state, cost);
			known = cost;
		}
		return known;
	}

	private void seed(int state, double d) {
		if (d < dist[state]) {
			dist[state] = d;
			push(state, d);
		}
	}

	private void push(int state, double d) {
		// The order's bits with the index in the low 24 (the figure loses those bits, a hair).
		queue.enqueue((key(state, d) >>> 24 << 24) | state);
	}

	/** What a way to the target from here ({@code d}) is taken in order by: with the least left from the bot to here (see {@link #steer}). */
	private long key(int state, double d) {
		return Double.doubleToLongBits(d + steer(state >> 1));
	}

	/**
	 * The least from where the search sets off to the middle of coarse cell {@code cell}: the straight
	 * line across, at {@link #perBlock}. What steers the map's A* towards the bot.
	 *
	 * <p>Never more than the map's own moves between the cells cost, so a cell settled has the figure it
	 * would have settled out every way: between the middles of two coarse cells side by side is half the
	 * width of each, and crossing half of each costs half its figure across, never less than
	 * {@link #perBlock} a block of width (each slice of it at least one block's least, see {@link #work});
	 * a diagonal, as {@link #across} puts the two ways together, is no less than its straight line; up and
	 * down only add (see {@link #cost}), and dry and wet in the same cell are the same distance off. A
	 * straight line from a fixed point then drops by no more than a move costs from one cell to the next.
	 */
	private double steer(int cell) {
		int jx = cell / (ny * nz), jz = cell % nz;
		double dx = middle(minX, maxX, jx) - fromX, dz = middle(minZ, maxZ, jz) - fromZ;
		return perBlock * Math.sqrt(dx * dx + dz * dz);
	}

	/**
	 * Per block across, the least any move says, over every kind of block there is to go into: open or
	 * water, under open or water, the head under or not. A block to dig only adds to what going into it
	 * costs (see Move#least), so those can only be dearer.
	 */
	private static double leastAcross(Least.Speeds v) {
		double least = INF;
		for (int kind = 0; kind < 8; kind++) {
			Least.Cell feet = new Least.Cell(), head = new Least.Cell();
			feet.water = (kind & 1) != 0;
			feet.open = !feet.water;
			head.water = (kind & 2) != 0;
			head.open = !head.water;
			feet.dig = head.dig = 0;
			least = Math.min(least, com.vale.helperbot.path.moves.Moves.least(Least.Way.ACROSS, feet, head, (kind & 4) != 0, v));
		}
		return least == INF ? 0 : least;
	}

	/**
	 * Some block of coarse cell (ix, iy, iz) is within the goal's reach of the target (see PathGoal#reach):
	 * the nearest of it, across only where the height doesn't count.
	 */
	private boolean mayHold(int ix, int iy, int iz) {
		double dx = gap(minX + ix * s, Math.min(maxX, minX + ix * s + s - 1), target.getX());
		double dz = gap(minZ + iz * s, Math.min(maxZ, minZ + iz * s + s - 1), target.getZ());
		double dy = horizontalOnly ? 0 : gap(minY + iy * s, Math.min(maxY, minY + iy * s + s - 1), target.getY());
		return dx * dx + dy * dy + dz * dz <= reach * reach;
	}

	/** Blocks from {@code at} to the nearest of {@code lo..hi}: 0 inside. */
	private static double gap(int lo, int hi, int at) {
		return at < lo ? lo - at : at > hi ? at - hi : 0;
	}

	private int index(int ix, int iy, int iz) {
		return (ix * ny + iy) * nz + iz;
	}

	private static int clamp(int i, int n) {
		return Math.max(0, Math.min(n - 1, i));
	}

	private static double sum(double[] a) {
		double t = 0;
		for (double v : a) {
			t += v;
		}
		return t;
	}
}
