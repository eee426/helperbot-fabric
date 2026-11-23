package com.vale.helperbot.path;

import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.IdentityHashMap;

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
 * figure for the lot. Every cell is priced like the moves price it: walked, swum (with the game's
 * speeds, see {@link Air}), fallen, or dug feet and head with the best tool there is (see
 * {@link BreakTimes}); lava and what can't be dug can't be gone through.
 *
 * <p>Two ways to be in each coarse cell: dry (the head out of the water, where it may dig) and wet
 * (the head under, where it only swims: no route digs so, see Guard#ofTheSea). Wet turns dry only in
 * a coarse cell with open air in it; dry turns wet anywhere, going in. So from the sea it comes up
 * before it digs: under an island the way is up onto it and down through it, not down the sea bed
 * beside it, which the map took for a way in while it had one figure for both (W66: some 200 ticks
 * for what takes 700, and the search went through a million cells of sea).
 *
 * <p>From the target out (or, with the target beyond the window, in from the window's edge, each
 * edge cell starting at what's left from there by {@link TravelEstimate}), the cheapest way between
 * the centres of coarse cells is worked out, only as far as the search asks: Dijkstra, resumed for
 * each cell asked about that isn't settled yet. A block's figure is the cheapest of: straight to the
 * middle of a coarse cell round it, and on from there.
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
	/** Ways to go on from, by their figure (bits of the double: positive doubles sort like their bits). */
	private final LongHeapPriorityQueue queue = new LongHeapPriorityQueue();
	private final double walk, swimAcross, swimUp, swimDown, fall;
	private final IdentityHashMap<BlockState, Double> digs = new IdentityHashMap<>();
	private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
	/** Time it took (for the TE scenes). */
	long nanos;

	/**
	 * @param minX the window, inclusive, in blocks; {@code target} may be anywhere
	 * @param sprintSwim it may sprint-swim on the food it has (see Planner#sprintSwim)
	 * @param reach how far from the target the goal may hold (see PathGoal#reach)
	 */
	CostMap(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly, TravelEstimate beyond,
			int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean sprintSwim, double reach) {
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
		crossing = new float[n * 8];
		Arrays.fill(crossing, Float.NaN);
		walk = 1.0 / mode.speed();
		// Sprinting it may go faster: the least of both (see Air#swimTicks).
		swimAcross = 1 / (sprintSwim ? Air.SPRINT_SWIM_SPEED : Air.SWIM_SPEED);
		swimUp = 1 / (sprintSwim ? Math.max(Air.SPRINT_SWIM_UP_SPEED, Air.SWIM_UP_SPEED) : Air.SWIM_UP_SPEED);
		swimDown = swimUp;
		// A fall gets faster as it goes: per block, the least is over the whole height of the window.
		int height = maxY - minY + 1;
		fall = LocalPathfinder.fallTicks(height) / height;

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
						for (int layer = DRY; layer <= WET; layer++) {
							seed(cell * 2 + layer, straight(centre(ix, iy, iz), cell, layer));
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
							double d = beyond.ticks(centre(ix, iy, iz));
							seed(index(ix, iy, iz) * 2 + DRY, d);
							seed(index(ix, iy, iz) * 2 + WET, d);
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
		double dx = Math.abs(middle(minX, maxX, jx) - (from.getX() + 0.5)), dz = Math.abs(middle(minZ, maxZ, jz) - (from.getZ() + 0.5));
		double dy = middle(minY, maxY, jy) - (from.getY() + 0.5);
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

	/** The middle of coarse cell {@code i} along one way, in block coordinates (cells at the window's end are cut short). */
	private double middle(int min, int max, int i) {
		int lo = min + i * s;
		return (lo + Math.min(max + 1, lo + s)) / 2.0;
	}

	/**
	 * Straight to where the goal may hold, short of the target by its reach, from {@code from} (in coarse
	 * cell {@code cell}): along each way, the blocks
	 * to go at the rates of this cell and the target's (see #half), put together as for a move between
	 * coarse cells (see {@link #cost}).
	 */
	private double straight(BlockPos from, int cell, int layer) {
		int tcell = index(tx, horizontalOnly ? (cell / nz) % ny : ty, tz);
		double dx = Math.abs(from.getX() - target.getX()), dz = Math.abs(from.getZ() - target.getZ());
		double dy = horizontalOnly ? 0 : target.getY() - from.getY();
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

	/** Per block, moving this way: the cheaper of the two coarse cells' crossings, over the size of a cell. */
	private double rate(int a, int b, int layer, int dx, int dy, int dz) {
		return Math.min(cost(a, layer, dx, dy, dz), cost(b, layer, dx, dy, dz)) / s;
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
			double d = Double.longBitsToDouble(top >>> 24 << 24);
			if (settled[ms] || d > dist[ms]) {
				continue;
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
						// From its centre into this one's (moving dx, dy, dz): half of each, the slowest way it moves.
						double step = (cost(nb, layer, dx, dy, dz) + cost(m, layer, dx, dy, dz)) / 2;
						double nd = dist[ms] + step;
						if (nd < dist[ns]) {
							dist[ns] = nd;
							push(ns, nd);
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
	 * the search spread out sideways (TE1: twice the cells of plain distance). Digging has no diagonal,
	 * so there it's less than the real cost, as it should be.
	 */
	private static double across(double x, double z) {
		return x == 0 ? z : z == 0 ? x : Math.sqrt(x * x + z * z);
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
		double c = across(dx != 0 ? crossing[f + ACROSS_X] : 0, dz != 0 ? crossing[f + ACROSS_Z] : 0);
		if (dy > 0) {
			c = Math.max(c, crossing[f + UP]);
		} else if (dy < 0) {
			c = Math.max(c, crossing[f + DOWN]);
		}
		return c;
	}

	private boolean airy(int cell) {
		if (Float.isNaN(crossing[cell * 8])) {
			work(cell);
		}
		return airy[cell];
	}

	/**
	 * The figures of a coarse cell, dry and wet, from its blocks (and the row over it, for the head):
	 * across, each slice's cheapest cell, added up over the slices; up and down, layer by layer (see
	 * #vertical). Entering a cell across costs moving it plus digging feet and head; going up into it,
	 * the new head cell; down into it, the cell itself. Dry, the head is never in water (in water with the
	 * head out, at the top, it swims); wet, nothing is dug but what's of the sea (see Guard#ofTheSea).
	 */
	private void work(int cell) {
		int cx = cell / (ny * nz), cy = (cell / nz) % ny, cz = cell % nz;
		int x0 = minX + cx * s, y0 = minY + cy * s, z0 = minZ + cz * s;
		int sx = Math.min(s, maxX - x0 + 1), sy = Math.min(s, maxY - y0 + 1), sz = Math.min(s, maxZ - z0 + 1);
		int blocks = sx * sy * sz;
		for (int layer = DRY; layer <= WET; layer++) {
			boolean wetLayer = layer == WET;
			double[] sliceX = new double[sx], sliceZ = new double[sz];
			Arrays.fill(sliceX, INF);
			Arrays.fill(sliceZ, INF);
			// Per block, for going up and down through it (see #vertical): (i * sy + j) * sz + k.
			double[] acrossAt = new double[blocks], upAt = new double[blocks], downAt = new double[blocks];
			for (int i = 0; i < sx; i++) {
				for (int k = 0; k < sz; k++) {
					// Up the column: each cell's own clearing and the one over it.
					double below = clear(x0 + i, y0, z0 + k, wetLayer);
					boolean wet = water;
					for (int j = 0; j < sy; j++) {
						double feet = below, head = clear(x0 + i, y0 + j + 1, z0 + k, wetLayer);
						boolean feetWet = wet, headWet = water;
						wet = water;
						below = head;
						if (!feetWet && !headWet && feet == 0 && head == 0) {
							airy[cell] = true; // somewhere to stand or float in the open air
						}
						// Dry, the head isn't under water there.
						boolean shut = !wetLayer && headWet;
						double across = shut ? INF : feet + head + (feetWet ? swimAcross : walk);
						// Up into it from below: it was the head's cell, now the one over it is.
						double up = shut || feet == INF ? INF : head + (feetWet ? swimUp : walk);
						double down = shut ? INF : feet + (feetWet ? swimDown : fall);
						sliceX[i] = Math.min(sliceX[i], across);
						sliceZ[k] = Math.min(sliceZ[k], across);
						int b = (i * sy + j) * sz + k;
						acrossAt[b] = across;
						upAt[b] = up;
						downAt[b] = down;
					}
				}
			}
			int f = cell * 8 + layer * 4;
			crossing[f + ACROSS_X] = (float) sum(sliceX);
			crossing[f + ACROSS_Z] = (float) sum(sliceZ);
			crossing[f + UP] = (float) vertical(acrossAt, upAt, sx, sy, sz, true);
			crossing[f + DOWN] = (float) vertical(acrossAt, downAt, sx, sy, sz, false);
		}
	}

	/**
	 * Up (or down) through a coarse cell at the least: a layer at a time, each block of it reached from the
	 * one under (over) it, or from beside it in the same layer; the cheapest at the far side. Not the
	 * cheapest block of each layer added up: those needn't be over each other, and with the sea beside an
	 * island the top layers were the water's, the bottom ones under the island, as if it could go down in
	 * the water and on down under the island (W66).
	 */
	private static double vertical(double[] acrossAt, double[] stepAt, int sx, int sy, int sz, boolean up) {
		double[] cur = new double[sx * sz];
		for (int l = 0; l < sy; l++) {
			int j = up ? l : sy - 1 - l;
			for (int i = 0; i < sx; i++) {
				for (int k = 0; k < sz; k++) {
					cur[i * sz + k] += stepAt[(i * sy + j) * sz + k];
				}
			}
			// Across in the layer, till nothing gets cheaper (a few goes: 16 blocks at most).
			boolean changed = true;
			for (int pass = 0; changed && pass < sx * sz; pass++) {
				changed = false;
				for (int i = 0; i < sx; i++) {
					for (int k = 0; k < sz; k++) {
						double in = acrossAt[(i * sy + j) * sz + k];
						if (in == INF) {
							continue;
						}
						double best = cur[i * sz + k];
						if (i > 0) {
							best = Math.min(best, cur[(i - 1) * sz + k] + in);
						}
						if (i < sx - 1) {
							best = Math.min(best, cur[(i + 1) * sz + k] + in);
						}
						if (k > 0) {
							best = Math.min(best, cur[i * sz + k - 1] + in);
						}
						if (k < sz - 1) {
							best = Math.min(best, cur[i * sz + k + 1] + in);
						}
						if (best < cur[i * sz + k]) {
							cur[i * sz + k] = best;
							changed = true;
						}
					}
				}
			}
		}
		double least = INF;
		for (double c : cur) {
			least = Math.min(least, c);
		}
		return least;
	}

	/** Set by {@link #clear}: the cell it priced is water. */
	private boolean water;

	/**
	 * What clearing the cell costs: nothing if it's open or water to swim, digging it if it can be (wet,
	 * only what's of the sea: see Guard#ofTheSea), else infinite.
	 */
	private double clear(int x, int y, int z, boolean wet) {
		at.set(x, y, z);
		water = false;
		if (!Worlds.loaded(level, at)) {
			return INF;
		}
		BlockState state = level.getBlockState(at);
		if (state.is(Blocks.VOID_AIR)) {
			return INF;
		}
		if (LocalPathfinder.isWater(level, at)) {
			water = true;
			if (LocalPathfinder.isOpenWater(level, at)) {
				return 0;
			}
		} else if (LocalPathfinder.isPassable(level, at)) {
			return 0;
		}
		if (wet && !com.vale.helperbot.guard.Guard.ofTheSea(state)) {
			return INF;
		}
		Double known = digs.get(state);
		if (known == null) {
			double cost;
			if (BlockTable.dangerous(state) || BlockTable.empty(state, level, at)) {
				cost = INF; // lava, fire, a fence's top: nothing to dig
			} else {
				int ticks = BreakTimes.estimateTicks(inventory, level, at, state);
				cost = ticks == Integer.MAX_VALUE ? INF : (ticks + LocalPathfinder.BREAK_OVERHEAD) * mode.digCostFactor;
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
		// The figure's bits with the index in the low 24 (the figure loses those bits, a hair).
		queue.enqueue((Double.doubleToLongBits(d) >>> 24 << 24) | state);
	}

	private BlockPos centre(int ix, int iy, int iz) {
		return new BlockPos(Math.min(maxX, minX + ix * s + s / 2), Math.min(maxY, minY + iy * s + s / 2), Math.min(maxZ, minZ + iz * s + s / 2));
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
