package com.vale.helperbot.path;

import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.moves.Least;
import com.vale.helperbot.path.moves.MoveRules;
import com.vale.helperbot.path.moves.Moves;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.function.LongPredicate;

/**
 * What's left from a block to the target, block by block: the cheapest way there through the blocks of
 * the window, each step at the least the moves say going into the block it goes into costs (see
 * Move#least). No coarse cells, only the blocks and the steps between them, so it can only ever say
 * less than a way through them costs, and says as much as the moves let it. (It took the place of a map of coarse cells, 4 blocks a side, each
 * with a figure for crossing it, and ways between their middles: a block's way went by a middle that
 * wasn't on it, and where a cell was half rock, half sea, from under the sea bed into the sea was no
 * way at all, TE11; across the sea and on the previous route it said more than the way cost, TE5, TE8.
 * Ways through each cell between doors on its faces would have cost more than going block by block:
 * of 64 blocks in a cell, 56 are on its faces.)
 *
 * <p>A step goes from a block into one of the 26 round it. Across (x or z) it costs what going into the
 * block across costs; on the diagonal, that times the root of 2 (as a walk on the diagonal is charged),
 * and only where a move that goes on the diagonal can go into it and past the two corners it cuts (see
 * Move#diagonal, Move#pastCorner: it went past corners of rock no move gets by); up or down, what
 * going into it up or down costs; up or down and across at once (a stair, a jump onto a ledge, off one),
 * what the move that makes such a step says it costs (see Least.Way): no rule of the map's own, so it
 * can't say less than the moves do by more than what it can't see. A fall goes through the blocks under it one at
 * a time, each at the least a block of a long fall costs. Wet or dry, setting off: the head under water
 * in the block it sets off from or not (see Guard#ofTheSea: wet, only what's of the sea is dug), which
 * the block says itself, so out of a dry mine up through its roof into the sea is a step like any other.
 *
 * <p>From where the goal may hold out (or, with the target beyond the window, in from the window's faces,
 * each at what's left from there by {@link TravelEstimate}), an A* towards the bot, resumed for each
 * block asked about that isn't settled yet: steered by the straight line across to the bot at the least
 * a block across costs, which no step goes under (across a block at least that, on the diagonal the root
 * of 2 of it, up and down only add), so a block settled has the figure plain Dijkstra would give it.
 *
 * <p>It doesn't know the breath, the blocks laid or dug on the way, or the water let in: the search
 * checks those step by step, the map only says where to look first.
 */
final class BlockMap {
	private static final double INF = Double.POSITIVE_INFINITY;
	/** Steered by when nothing better is known (a block the map can't get to the target from). */
	private static final double FAR = 1e7;
	private static final double ROOT2 = Math.sqrt(2);
	private static final int DRY = 0, WET = 1;
	private static final int WAYS = Least.Way.values().length, ACROSS = Least.Way.ACROSS.ordinal();
	/** Where a block is in the map's A*: not reached, reached, its figure known for good. */
	private static final byte NEW = 0, OPEN = 1, SETTLED = 2;
	/** The low bits of a queue entry: the block's index. */
	private static final long INDEX = (1L << 24) - 1;
	/** In a block's kind: what's said of going into it (see {@link #entries}), where. */
	private static final int INTO = 2 * WAYS, PAST = INTO + 2 * 3, HEAD_WATER = PAST + 1, KIND = HEAD_WATER + 1, FEET_SWIMS = KIND + 1;

	private final BlockGetter level;
	private final Inventory inventory;
	private final Mode mode;
	private final TravelEstimate beyond;
	private final int minX, minY, minZ, maxX, maxY, maxZ;
	private final int nx, ny, nz;
	/** Per block: the cheapest way to where the goal may hold from it, as far as known. */
	private final double[] dist;
	private final byte[] state;
	/**
	 * Per block: 0 till it's read, then its kind's place in {@link #kinds} plus one, times four, plus two
	 * if the head's under water there, plus one if it's on the previous route (see {@link #favored}).
	 */
	private final int[] kind;
	/** Per block: a face of the window, in the queue at the least the trip estimate can say, not yet asked. */
	private final boolean[] face;
	private final ArrayList<double[]> kinds = new ArrayList<>();
	/**
	 * Per block of the window and the layer over it ((x * cy + y) * nz + z, see {@link #cellKind}): 0 till
	 * it's read, then its kind's number plus one.
	 */
	private final int[] cell;
	private final int cy;
	private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap cellIds = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
	private final ArrayList<Least.Cell> cellKinds = new ArrayList<>();
	/**
	 * The open blocks, a binary heap of their entries (see {@link #enqueue}), one per block: a cheaper way
	 * found moves it up where it is (with an entry for each way found, the heap was several times the
	 * blocks it held and putting them in a tenth of the map's time).
	 */
	private long[] heap = new long[1024];
	private int heapSize;
	/** Per block: where its entry is in {@link #heap}, plus one; 0 if it has none. */
	private final int[] slot;
	/** Blocks a slice of the window (y and z) has, for an index's x. */
	private final int nyz;
	/** Per column (x, z) of the window: what {@link #steer} says there, worked out once. */
	private final double[] steerByColumn;
	/** Where the search sets off from, the middle of the bot's block (x and z): what the map is steered to. */
	private final double fromX, fromZ;
	/** Per block across, the least any step goes for (see {@link #leastAcross}), the previous route's share and a hair taken off. */
	private final double perBlock;
	private final Least.Speeds speeds;
	/** Blocks of the previous route, which the search charges a share of (see Budgets.Search#FAVOR_PREVIOUS): so the map does too. */
	private final LongPredicate favored;
	private final double favor;
	private final IdentityHashMap<BlockState, Double> digs = new IdentityHashMap<>();
	private final Least.Cell feetCell = new Least.Cell();
	private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
	/** For reading what a block is once dug (see {@link #entries(int)}). */
	private final BlockPos.MutableBlockPos dugAt = new BlockPos.MutableBlockPos();
	private long nanos;

	/**
	 * @param from where the search sets off (the map is worked out towards it, see {@link #steer})
	 * @param minX the window, inclusive, in blocks; {@code target} may be anywhere
	 * @param sprintSwim it may sprint-swim on the food it has (see Planner#sprintSwim)
	 * @param places where the goal holds round (see PathGoal#places): within each one's reach of where it's
	 *               measured from, the target's cell where that's null
	 * @param favored blocks of the previous route, charged {@code favor} of the cost (see {@link #favored})
	 * @param maxDrop the highest drop onto something hard it may take now (see Least.Speeds)
	 * @param canBuild it may lay blocks (see Least.Speeds)
	 * @param breath the most ticks it may be under water on a breath as the search has it (Air.Profile#full),
	 *               infinite if its breath isn't limited (see {@link #swimOk})
	 * @param work   what it will do at the goal, ticks under water (see Air.Profile#workTicks)
	 */
	BlockMap(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly, TravelEstimate beyond, BlockPos from,
			 int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean sprintSwim, java.util.List<PathGoal.Place> places,
			 LongPredicate favored, double favor, int maxDrop, boolean canBuild, double breath, double work) {
		long t0 = System.nanoTime();
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.beyond = beyond;
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.maxX = maxX;
		this.maxY = maxY;
		this.maxZ = maxZ;
		nx = maxX - minX + 1;
		ny = maxY - minY + 1;
		nz = maxZ - minZ + 1;
		long n = (long) nx * ny * nz;
		if (n > INDEX) {
			throw new IllegalArgumentException("window too big for the block map: " + n + " blocks");
		}
		dist = new double[(int) n];
		Arrays.fill(dist, INF);
		state = new byte[(int) n];
		kind = new int[(int) n];
		face = new boolean[(int) n];
		slot = new int[(int) n];
		nyz = ny * nz;
		cy = ny + 1;
		cell = new int[nx * cy * nz];
		this.favored = favored;
		this.favor = favor;
		int height = maxY - minY + 1;
		speeds = new Least.Speeds(1.0 / mode.speed(), sprintSwim, GameFacts.fallTicks(height) / height, maxDrop, canBuild, false);
		fromX = from.getX() + 0.5;
		fromZ = from.getZ() + 0.5;
		perBlock = leastAcross(speeds) * Math.min(1, favor) * (1 - 1e-6);
		steerByColumn = new double[nx * nz];
		for (int lx = 0; lx < nx; lx++) {
			for (int lz = 0; lz < nz; lz++) {
				double dx = minX + lx + 0.5 - fromX, dz = minZ + lz + 0.5 - fromZ;
				steerByColumn[lx * nz + lz] = perBlock * Math.sqrt(dx * dx + dz * dz);
			}
		}

		// Where the goal may hold: where the feet can be within its reach of where it's measured from (see
		// PathGoal#reach, #measuredFrom), round each place it holds (see PathGoal#places): the cell's middle
		// across, the floor anywhere in it, across only where the height doesn't count. Nothing's left from
		// there.
		it.unimi.dsi.fastutil.ints.IntArrayList seeds = new it.unimi.dsi.fastutil.ints.IntArrayList();
		java.util.BitSet seeded = new java.util.BitSet();
		int tx = target.getX(), ty = target.getY(), tz = target.getZ();
		boolean anyInside = false;
		java.util.List<double[]> others = new ArrayList<>();
		for (PathGoal.Place place : places) {
			double r = Math.max(0, place.reach());
			net.minecraft.world.phys.Vec3 measuredFrom = place.from();
			double px = measuredFrom == null ? tx + 0.5 : measuredFrom.x, py = measuredFrom == null ? ty : measuredFrom.y,
					pz = measuredFrom == null ? tz + 0.5 : measuredFrom.z;
			for (int x = Math.max(minX, (int) Math.floor(px - r)); x <= Math.min(maxX, (int) Math.floor(px + r)); x++) {
				for (int z = Math.max(minZ, (int) Math.floor(pz - r)); z <= Math.min(maxZ, (int) Math.floor(pz + r)); z++) {
					int y0 = horizontalOnly ? minY : Math.max(minY, (int) Math.floor(py - r) - 1), y1 = horizontalOnly ? maxY : Math.min(maxY, (int) Math.floor(py + r));
					for (int y = y0; y <= y1; y++) {
						// (The floor in the cell nearest that height: from its bottom to just under the next.)
						double dy = horizontalOnly ? 0 : Math.min(Math.max(py, y), y + 1 - 1e-6) - py;
						double d2 = sq(x + 0.5 - px) + sq(z + 0.5 - pz) + dy * dy;
						int i = index(x - minX, y - minY, z - minZ);
						if (d2 <= r * r + 1e-9 && !seeded.get(i)) {
							seeded.set(i);
							seeds.add(i);
						}
					}
				}
			}
			int bx = (int) Math.floor(px), by = (int) Math.floor(py), bz = (int) Math.floor(pz);
			boolean in = bx >= minX && bx <= maxX && bz >= minZ && bz <= maxZ && (horizontalOnly || (by >= minY && by <= maxY));
			anyInside |= in;
			if (!in && !(bx == tx && by == ty && bz == tz)) {
				others.add(new double[]{px, pz, r}); // beyond the window, and not the target the trip estimate is for
			}
		}
		beyondOthers = others.toArray(new double[0][]);
		boolean inside = tx >= minX && tx <= maxX && tz >= minZ && tz <= maxZ && (horizontalOnly || (ty >= minY && ty <= maxY));
		targetBeyond = !inside;
		// With the goal in the window and the breath limited: which water it can be swum to from (see #swimOk).
		this.breath = breath;
		this.work = work;
		// Or, on trial, the breath by label (see #labelled): the goal in the window, nothing beyond it.
		labelled = LABELS && anyInside && inside && others.isEmpty() && breath < INF;
		if (labelled) {
			startLabels(seeds);
			seeds = new it.unimi.dsi.fastutil.ints.IntArrayList(); // (the figures below are the labels')
		}
		swimOk = !labelled && anyInside && breath < INF ? swimFromGoal(seeds, breath) : null;
		if (swimOk != null) {
			distA = new double[(int) n];
			Arrays.fill(distA, INF);
			stateA = new byte[(int) n];
			slotA = new int[(int) n];
		}
		keyShift = swimOk != null ? 25 : 24;
		for (int k = 0; k < seeds.size(); k++) {
			int i = seeds.getInt(k);
			if (swimOk != null) {
				// A way of none: in the water on a breath, as far as it goes.
				distA[i] = 0;
				stateA[i] = OPEN;
				enqueue(i, 0, true);
			} else {
				dist[i] = 0;
				state[i] = OPEN;
				push(i);
			}
		}
		if (!inside || beyondOthers.length > 0) {
			// The target beyond the window: in from its faces, each at what's left from there. Asking the
			// trip estimate of every block of them is more than most searches need: each goes in at the least
			// it can say (see TravelEstimate#leastTicks), and is asked when it comes up. Other places it holds
			// beyond the window (see PathGoal#places) are only the way across to them (see #beyondOthers).
			for (int lx = 0; lx < nx; lx++) {
				for (int ly = 0; ly < ny; ly++) {
					for (int lz = 0; lz < nz; lz++) {
						if (lx == 0 || ly == 0 || lz == 0 || lx == nx - 1 || ly == ny - 1 || lz == nz - 1) {
							int i = index(lx, ly, lz);
							if (state[i] == NEW) {
								face[i] = true;
								at.set(minX + lx, minY + ly, minZ + lz);
								enqueue(i, Math.min(targetBeyond ? beyond.leastTicks(at) : INF, toOthers(at)));
							}
						}
					}
				}
			}
		}
		nanos += System.nanoTime() - t0;
	}

	/**
	 * Per block, with the goal in the window and the breath limited: whether from this block of water
	 * (see {@link #swims}) a way to where the goal may hold could be swum on a breath as the search has
	 * it; null when not asked. A way only in the water, but for single blocks out of it to breathe in
	 * (see {@link #expand}), holds only through these: the rest of the water it can't be swum through to
	 * the goal and back. Without it, water connected to the goal that no breath reaches through priced
	 * as a swim: a squid in a cave under the sea bed, the sea over it all a few hundred ticks off, and the
	 * search went through every block of the sea at every step of air before the way that digs down from
	 * the land, a million nodes and nothing found (soak, seed 18049787748125).
	 *
	 * <p>Worked out from the goal through the water, timed at the fastest anything goes under water (see
	 * {@link #UNDER_WATER_SPEED}), so no less than any way the search could take there: on the stretch to
	 * the goal from the last breath, there and back within a breath (back the nearer of the way it came
	 * and the goal's own nearest way up); on any stretch before it, between two breaths, within a breath
	 * (it must be able to turn back or go on at every step). A breath: a block of water with the head out,
	 * or a block out of the water it can be in. Only where it is now: a hole dug on the way is out of the
	 * water, and a way through it is not only in the water.
	 */
	private boolean[] swimOk;
	/**
	 * What the breath pass found (see {@link #swimFromGoal}), by block of water it can be swum through:
	 * the least ticks under water from there to the next breath on a way to the goal ("before"), and to
	 * where the goal may hold with no breath on the way ("last"); and the least back up from the goal.
	 * For {@link #withAir}: a block only tells what a full breath could do; what the search's node has is
	 * the node's.
	 */
	private it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap swimBefore, swimLast;
	private double swimBack, breath;
	/** What it will do at the goal, ticks under water (see Air.Profile#workTicks): left for it on arrival. */
	private double work;
	/** The second figure of each block (see {@link #expand}), with {@link #swimOk}: what a way only in the water says. */
	private double[] distA;
	private byte[] stateA;
	private int[] slotA;
	/** In a queue entry with {@link #swimOk}, the bit over the index: a way only in the water (see {@link #expand}); without it, a bit of the figure. */
	private static final long TYPE_A = 1L << 24;
	/** The low bits of a queue entry that aren't its figure: the index, and with {@link #swimOk} the type. */
	private final int keyShift;
	/** The fastest anything goes under water (see GameFacts#UNDER_WATER_TOP_SPEED). */
	private static final double UNDER_WATER_SPEED = GameFacts.UNDER_WATER_TOP_SPEED;

	/** Water as the rule of a breath (see {@link #swimOk}) has it, block {@code i}: see {@link #water}. */
	private boolean swims(int i) {
		return water(i);
	}

	/** Block {@code i}, water, with the head out of it: a breath, as the search has one (see Air#breathable). */
	private boolean headOut(int i) {
		return headOf(i).open && !coming(i);
	}

	/** Block {@code i}, out of the water, one it can be in: a breath, as the search has one (see Air#breathable). */
	private boolean standIn(int i) {
		return feetOf(i).open && headOf(i).open && !coming(i);
	}

	private Least.Cell feetOf(int i) {
		return cellKinds.get(cellKind((i / nyz * cy + (i / nz) % ny) * nz + i % nz));
	}

	private Least.Cell headOf(int i) {
		return cellKinds.get(cellKind((i / nyz * cy + (i / nz) % ny + 1) * nz + i % nz));
	}

	/** See {@link #swimOk}; null if no water touches where the goal may hold. */
	private boolean[] swimFromGoal(it.unimi.dsi.fastutil.ints.IntArrayList seeds, double breath) {
		boolean any = false;
		for (int k = 0; k < seeds.size() && !any; k++) {
			int i = seeds.getInt(k);
			any = swims(i) || touches(i);
		}
		if (!any) {
			return null;
		}
		// The goal's own nearest way up: from where it may hold in the water to a breath.
		double back = INF;
		it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap up = new it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap();
		up.defaultReturnValue(INF);
		LongHeapPriorityQueue q = new LongHeapPriorityQueue();
		for (int k = 0; k < seeds.size(); k++) {
			int i = seeds.getInt(k);
			if (swims(i)) {
				up.put(i, 0);
				q.enqueue(entry(0, i, false));
			}
		}
		while (!q.isEmpty()) {
			long top = q.dequeueLong();
			int c = (int) (top & INDEX);
			double d = up.get(c);
			if (d >= back || d > breath) {
				break;
			}
			if (headOut(c)) {
				back = d;
				break;
			}
			int x = c / nyz, y = (c / nz) % ny, z = c % nz;
			for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
				int bx = x + dx, by = y + dy, bz = z + dz;
				if ((dx | dy | dz) == 0 || bx < 0 || by < 0 || bz < 0 || bx >= nx || by >= ny || bz >= nz) continue;
				int b = (bx * ny + by) * nz + bz;
				double nd = d + Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED;
				if (swims(b)) {
					if (nd < up.get(b)) {
						up.put(b, nd);
						q.enqueue(entry(nd, b, false));
					}
				} else if (standIn(b)) {
					back = Math.min(back, nd);
				}
			}
		}
		// Out from the goal. A stretch to the goal ("last"): there and back. A stretch before a breath
		// ("before"): within a breath. A breath starts a stretch before, at 0. The way back from the goal on
		// a stretch to it: the nearer of the goal's own way up and the way it came, to the breath it set
		// off from (so a sealed pool, no way up of its own, still has its water near enough; see canSwim).
		// The way it came stands for the hole a route may have dug in: the hole is where that stretch set off.
		// Every hole a route might dig counted as a way out instead, the sea's bottom over a cave by the goal
		// was a way up for a route down from the sea's top, all of which then fitted a breath (HU5: no way
		// in a million nodes).
		it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap last = new it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap(), before = new it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap();
		last.defaultReturnValue(INF);
		before.defaultReturnValue(INF);
		q.clear();
		for (int k = 0; k < seeds.size(); k++) {
			int i = seeds.getInt(k);
			if (swims(i) && !headOut(i)) {
				last.put(i, 0);
				q.enqueue(entry(0, i, false));
			} else if (swims(i) || standIn(i)) {
				before.put(i, 0); // the head out, or out of the water where it can be: a breath
				q.enqueue(entry(0, i, true));
			} else {
				// A block to dig to be there: from the water only with the head out (see Guard#ofTheSea),
				// so from those next to it, each a breath; a block it can't be in now is no breath.
				int x = i / nyz, y = (i / nz) % ny, z = i % nz;
				for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
					int bx = x + dx, by = y + dy, bz = z + dz;
					if ((dx | dy | dz) == 0 || bx < 0 || by < 0 || bz < 0 || bx >= nx || by >= ny || bz >= nz) continue;
					int b = (bx * ny + by) * nz + bz;
					if (swims(b) && headOut(b) && before.get(b) > 0) {
						before.put(b, 0);
						q.enqueue(entry(0, b, true));
					}
				}
			}
		}
		boolean[] ok = new boolean[dist.length];
		swimBefore = before;
		swimLast = last;
		swimBack = back;
		while (!q.isEmpty()) {
			long top = q.dequeueLong();
			int c = (int) (top & INDEX);
			boolean isBefore = (top & TYPE_A) != 0;
			double d = isBefore ? before.get(c) : last.get(c);
			boolean water = swims(c);
			if (water) {
				ok[c] = true;
			}
			int x = c / nyz, y = (c / nz) % ny, z = c % nz;
			for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
				int bx = x + dx, by = y + dy, bz = z + dz;
				if ((dx | dy | dz) == 0 || bx < 0 || by < 0 || bz < 0 || bx >= nx || by >= ny || bz >= nz) continue;
				int b = (bx * ny + by) * nz + bz;
				boolean bWater = swims(b);
				if (!water && !bWater) {
					continue; // out of the water to out of it: not a way only in the water
				}
				double nd = d + Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED;
				if (isBefore ? !fitsBefore(nd) : !fitsLast(nd, breath, Math.min(back, nd))) {
					continue;
				}
				if (bWater ? headOut(b) : standIn(b)) {
					if (before.get(b) > 0) {
						before.put(b, 0);
						q.enqueue(entry(0, b, true));
					}
					if (bWater) {
						ok[b] = true;
					}
				} else if (bWater) {
					it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap m = isBefore ? before : last;
					if (nd < m.get(b)) {
						m.put(b, nd);
						q.enqueue(entry(nd, b, isBefore));
					}
				}
			}
		}
		return ok;
	}

	/** Block {@code i} has water next to it. */
	private boolean touches(int i) {
		int x = i / nyz, y = (i / nz) % ny, z = i % nz;
		for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
			int bx = x + dx, by = y + dy, bz = z + dz;
			if ((dx | dy | dz) == 0 || bx < 0 || by < 0 || bz < 0 || bx >= nx || by >= ny || bz >= nz) continue;
			if (swims((bx * ny + by) * nz + bz)) {
				return true;
			}
		}
		return false;
	}

	/** A queue entry for the breath's own searches (see {@link #swimFromGoal}): the figure, a flag, the index. */
	private static long entry(double d, int i, boolean flag) {
		return ((long) Float.floatToIntBits((float) d) << 25) | (flag ? TYPE_A : 0) | i;
	}

	/** The target is beyond the window: its faces start at what the trip estimate says (see {@link #beyond}). */
	private boolean targetBeyond;

	/**
	 * Places the goal holds round beyond the window other than the target (see PathGoal#places): where
	 * each is measured from (x, z) and its reach. The trip estimate is for the target alone; to these,
	 * the way across at the least a block across goes for (see {@link #perBlock}), short by the reach.
	 */
	private double[][] beyondOthers;

	/** What's left from {@code at} to the nearest of {@link #beyondOthers} at the least; infinite if none. */
	private double toOthers(BlockPos at) {
		double least = INF;
		for (double[] o : beyondOthers) {
			double across = Math.sqrt(sq(at.getX() + 0.5 - o[0]) + sq(at.getZ() + 0.5 - o[1]));
			least = Math.min(least, perBlock * Math.max(0, across - o[2]));
		}
		return least;
	}

	/** Per block across, the least any step goes for (see {@link #perBlock}): for what's priced by the block (see PathGoal#elsewhere). */
	double perBlock() {
		return perBlock;
	}

	/**
	 * Per block across at the least, open or water, for a mode (sprinting as it may): for an estimate of
	 * its own, so it says no more than the cost map would (see RouteSearch#startZoneSearch).
	 */
	static double leastAcross(Mode mode) {
		return leastAcross(new Least.Speeds(1.0 / mode.speed(), mode.sprint, GameFacts.fallTicks(1), mode.maxDrop, false, false));
	}

	/** Blocks whose figure it has settled so far (for the record, see Trace). */
	int settled;

	/** Time it took so far (for the TE scenes). */
	long nanos() {
		return nanos;
	}

	/** What's left from here at the least. */
	double ticks(BlockPos pos) {
		long t0 = System.nanoTime();
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		double d;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) {
			d = beyond.ticks(pos); // (outside the window: no step ends there, see LocalPathfinder#step)
		} else {
			int i = index(lx, ly, lz);
			if (labelled) {
				d = labelTicks(i, breath, Double.NaN);
			} else {
				settle(i);
				d = Math.min(state[i] == SETTLED ? dist[i] : INF, stateA != null && stateA[i] == SETTLED ? distA[i] : INF);
			}
		}
		nanos += System.nanoTime() - t0;
		return d == INF ? FAR + beyond.straight(pos) : d;
	}

	/**
	 * What's left from here at the least for a node that has {@code air} ticks of breath left, if that's
	 * more than {@link #ticks} says: where its least is a way only in the water (see {@link #expand}) that
	 * this much breath can't swim, the least of any other way; NaN where it's the same. A way only in the
	 * water from block c with air a holds only if a reaches the next breath on it, or the goal and back:
	 * back the nearer of the goal's own way up and the last breath, and the last breath is no further
	 * behind than the breath used since (at the fastest under water, see GameFacts#UNDER_WATER_TOP_SPEED),
	 * so back there is at least the way to the goal less that. At the goal itself that's 0, and a node too
	 * short of air to do the work and get back was told it had arrived (SWIM_LIMIT ③): there it's the
	 * search's own call, by its own way up ({@code wayUpHere}). The search would turn down every step of
	 * such a way; what a full breath could swim from a block (see {@link #swimOk}) a node that dived there
	 * from far may not (a sea over a shaft down to the goal: the sea's bottom by the shaft swum to the
	 * goal on a full breath, but not by one that swam down to it from the top).
	 */
	double withAir(BlockPos pos, int air, double wayUpHere) {
		if (swimOk == null && !labelled) {
			return Double.NaN;
		}
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) {
			return Double.NaN;
		}
		int i = index(lx, ly, lz);
		if (labelled) {
			long t0 = System.nanoTime();
			double d = labelTicks(i, air, wayUpHere);
			nanos += System.nanoTime() - t0;
			return d == INF ? FAR + beyond.straight(pos) : d;
		}
		if (work > 0 && swimLast.get(i) == 0 && (wet(i) || coming(i))) {
			// Where the goal holds with the head under water and there's work to do, the way there is none: done here only if the work leaves
			// enough to get back, the search's own call (see LocalPathfinder#airForWork), with its own way up for the
			// node ({@code wayUpHere}). If not, it gets a breath first, or goes another way.
			if (fitsLast(0, air, Double.isNaN(wayUpHere) ? swimBack : wayUpHere)) {
				return Double.NaN;
			}
			return Math.min(swimBefore.get(i), otherWay(i, pos));
		}
		if (stateA[i] != SETTLED || (state[i] == SETTLED && dist[i] <= distA[i]) || !water(i) || canSwim(i, air)) {
			return Double.NaN;
		}
		return otherWay(i, pos);
	}

	/** Block {@code pos} is where the goal holds with the head under water (see {@link #withAir}): the search's own way up is asked there. */
	boolean holdsUnderWater(BlockPos pos) {
		if (swimLast == null && !labelled) {
			return false;
		}
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) {
			return false;
		}
		int i = index(lx, ly, lz);
		if (labelled) {
			return goalHere.get(i) && !breathIn(i);
		}
		return swimLast.get(i) == 0 && (wet(i) || coming(i));
	}

	/** The least of the ways from block {@code i} other than one only in the water (see {@link #withAir}). */
	private double otherWay(int i, BlockPos pos) {
		long t0 = System.nanoTime();
		settle(i, true);
		nanos += System.nanoTime() - t0;
		return state[i] == SETTLED ? dist[i] : FAR + beyond.straight(pos);
	}

	/** See {@link #withAir}. */
	private boolean canSwim(int i, int air) {
		double before = swimBefore.get(i);
		if (before < INF && air - (before - LAST_STEP) - Conduct.Diving.PLAN_SLACK >= Air.reserve(0)) {
			return true;
		}
		double last = swimLast.get(i);
		if (last == INF) {
			return false;
		}
		return fitsLast(last, air, Math.min(swimBack, Math.max(0, last - (breath - air))));
	}

	/**
	 * The search's rule of enough (see Air#enough, LocalPathfinder#airAfter, #airForWork), on a stretch
	 * with no breath to the goal {@code last} ticks off at the least, with {@code air} on setting off
	 * and the way back up from the goal {@code back} at the least: there with no less than that gone,
	 * what's left less the work there and the slack must be more than the reserve for the way back.
	 * With the least, it says no where the search would, and maybe yes where it wouldn't.
	 */
	private boolean fitsLast(double last, double air, double back) {
		return air - last - work - Conduct.Diving.PLAN_SLACK >= Air.reserve(back);
	}

	/**
	 * The same on a stretch to a breath {@code before} ticks off, setting off with a full breath: all of
	 * it gone with no breath on the way, and every step but the last into the breath kept to the rule
	 * with the way up at least nothing (another breath may be nearer than either end).
	 */
	private boolean fitsBefore(double before) {
		return breath - (before - LAST_STEP) - Conduct.Diving.PLAN_SLACK >= Air.reserve(0);
	}

	/** The longest one step under water takes at the fastest (across and up and down at once). */
	private static final double LAST_STEP = Math.sqrt(3) / GameFacts.UNDER_WATER_TOP_SPEED;

	/** Goes on with the cheapest ways out from where the goal may hold till block {@code goal}'s is known. */
	private void settle(int goal) {
		settle(goal, false);
	}

	/**
	 * As {@link #settle(int)}; with {@code other}, till the figure of any other way than one only in the
	 * water is known (see {@link #withAir}).
	 */
	private void settle(int goal, boolean other) {
		while (state[goal] != SETTLED && (other || stateA == null || stateA[goal] != SETTLED) && heapSize > 0) {
			long top = pop();
			int n = (int) (top & INDEX);
			if (stateA != null && (top & TYPE_A) != 0) {
				stateA[n] = SETTLED;
				settled++;
				// (A way only in the water no dearer than another kind: the other goes wherever it goes.)
				if (!(state[n] == SETTLED && dist[n] <= distA[n])) {
					expand(n, true);
				}
				continue;
			}
			if (face[n]) {
				// A face of the window come up at the least it could be: now what the trip estimate says.
				face[n] = false;
				at.set(minX + n / nyz, minY + (n / nz) % ny, minZ + n % nz);
				double d = Math.min(targetBeyond ? beyond.ticks(at) : INF, toOthers(at));
				if (d < dist[n]) {
					dist[n] = d;
				}
				if (dist[n] < INF) {
					state[n] = OPEN;
					push(n);
				}
				continue;
			}
			state[n] = SETTLED;
			settled++;
			expand(n, false);
		}
	}

	/**
	 * Per step into a block, what it costs (see {@link #step}): by the layer it sets off in, how many
	 * ways across it goes (none, one, both) and up, level or down; worked out once a block expanded.
	 */
	private final double[] steps = new double[2 * 3 * 3];

	/**
	 * Every block a step goes into {@code n} from, at what the step costs (going into n). With
	 * {@link #swimOk}, each block has two figures: a way only in the water ({@code typeA}: none of its steps
	 * from out of the water to out of it), which holds only through the water it can be swum through to
	 * the goal (see {@link #swimOk}), and any other way. A step from out of the water to out of it makes
	 * a way only in the water another.
	 */
	private void expand(int n, boolean typeA) {
		double[] e = entries(n);
		double f = (kind[n] & 1) != 0 ? favor : 1;
		for (int layer = DRY; layer <= WET; layer++) {
			for (int h = 0; h <= 2; h++) {
				for (int v = 0; v <= 2; v++) {
					steps[(layer * 3 + h) * 3 + v] = step(e, f, layer, h, v - 1, 0);
				}
			}
		}
		int x = n / nyz, y = (n / nz) % ny, z = n % nz;
		double here = typeA ? distA[n] : dist[n];
		boolean nWater = swimOk != null && water(n);
		for (int dx = -1; dx <= 1; dx++) {
			int bx = x - dx;
			if (bx < 0 || bx >= nx) {
				continue;
			}
			for (int dy = -1; dy <= 1; dy++) {
				int by = y - dy;
				if (by < 0 || by >= ny) {
					continue;
				}
				for (int dz = -1; dz <= 1; dz++) {
					int bz = z - dz;
					if ((dx | dy | dz) == 0 || bz < 0 || bz >= nz) {
						continue;
					}
					int b = (bx * ny + by) * nz + bz;
					boolean toA = false;
					if (typeA) {
						boolean bWater = water(b);
						if (bWater && !swimOk[b]) {
							continue; // the goal can't be swum to and back from there on a breath
						}
						toA = bWater || nWater;
					}
					if (DEBUG_NO_B_DIVE && !toA && swimOk != null && water(b) && wet(b) && !swimOk[b]) {
						continue; // DEBUG (temporary, not to commit): the counter-test for kind 2
					}
					if (toA ? stateA[b] == SETTLED : state[b] == SETTLED) {
						continue;
					}
					int layer = wet(b) ? WET : DRY;
					int h = (dx & 1) + (dz & 1);
					// Straight down, the head goes into the block it sets off from: it's in it, so it's clear
					// (see #downInto).
					double c = dy < 0 && h == 0 ? step(downInto(n), f, layer, 0, dy, 0) : steps[(layer * 3 + h) * 3 + dy + 1];
					if (c == INF) {
						continue;
					}
					// On the diagonal, past the two corners it cuts, at the height it sets off from (b's): by a
					// move that goes into n so too (see Move#pastCorner).
					if (h == 2 && (into(e, layer, dy) & past((x * ny + by) * nz + bz) & past((bx * ny + by) * nz + z)) == 0) {
						continue;
					}
					double nd = here + c;
					if (toA) {
						if (nd < distA[b] && !(nd >= dist[b])) {
							distA[b] = nd;
							stateA[b] = OPEN;
							enqueue(b, nd, true);
						}
					} else if (nd < dist[b]) {
						dist[b] = nd;
						state[b] = OPEN;
						push(b);
					}
				}
			}
		}
	}

	private static final boolean DEBUG_NO_B_DIVE = System.getenv("HELPERBOT_KX") != null;

	// DEBUG (temporary, not to commit): the map's own way from pos, cell by cell.
	String debugWay(BlockPos pos) {
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) return "outside";
		int b = index(lx, ly, lz);
		settle(b);
		if (stateA != null) settle(b, true);
		double va = stateA != null && stateA[b] == SETTLED ? distA[b] : INF, vb = state[b] == SETTLED ? dist[b] : INF;
		StringBuilder sb = new StringBuilder("A=" + va + " B=" + vb + ": ");
		boolean a = va < vb;
		for (int k = 0; k < 80; k++) {
			double v = a ? distA[b] : dist[b];
			int bx = b / nyz, by = (b / nz) % ny, bz = b % nz;
			sb.append(minX + bx).append(',').append(minY + by).append(',').append(minZ + bz).append(a ? "a" : "").append('=')
					.append(cellStr(feetOf(b))).append('/').append(cellStr(headOf(b))).append('/').append(String.format(java.util.Locale.ROOT, "%.2f", v))
					.append(wet(b) ? "w" : "");
			if (swimLast != null) sb.append("[L").append(fmt(swimLast.get(b))).append(" P").append(fmt(swimBefore.get(b))).append(swimOk != null && swimOk[b] ? " ok" : "").append(']');
			sb.append(' ');
			if (v <= 0) { sb.append("|end"); break; }
			int found = -1; boolean fa = false;
			for (int dx = -1; dx <= 1 && found < 0; dx++) for (int dy = -1; dy <= 1 && found < 0; dy++) for (int dz = -1; dz <= 1 && found < 0; dz++) {
				int x = bx + dx, y = by + dy, z = bz + dz;
				if ((dx | dy | dz) == 0 || x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz) continue;
				int n = (x * ny + y) * nz + z;
				double[] e = entries(n);
				double f = (kind[n] & 1) != 0 ? favor : 1;
				int layer = wet(b) ? WET : DRY;
				int h = (dx & 1) + (dz & 1);
				double c = dy < 0 && h == 0 ? step(downInto(n), f, layer, 0, dy, 0) : step(e, f, layer, h, dy, 0);
				if (c == INF) continue;
				if (h == 2 && (into(e, layer, dy) & past((x * ny + by) * nz + bz) & past((bx * ny + by) * nz + z)) == 0) continue;
				boolean wb = swimOk != null && water(b), wn = swimOk != null && water(n);
				if (a) {
					if ((wb || wn) && stateA[n] == SETTLED && Math.abs(distA[n] + c - v) < 1e-6) { found = n; fa = true; }
				} else {
					if (state[n] == SETTLED && Math.abs(dist[n] + c - v) < 1e-6) { found = n; fa = false; }
					else if (stateA != null && !wb && !wn && stateA[n] == SETTLED && Math.abs(distA[n] + c - v) < 1e-6) { found = n; fa = true; }
				}
			}
			if (found < 0) { sb.append("|lost"); break; }
			b = found; a = fa;
		}
		return sb.toString();
	}

	private static String fmt(double d) { return d >= INF ? "-" : String.format(java.util.Locale.ROOT, "%.1f", d); }

	private static String cellStr(Least.Cell c) { return c.water ? "W" : c.open ? "O" : "S" + (c.dig >= INF ? "X" : String.format(java.util.Locale.ROOT, "%.0f", c.dig)); }

	/** Whether the head's under water in block {@code i}, or will be once it's dug (see {@link #entries(int)}): read on first ask. */
	private boolean wet(int i) {
		int k = kind[i];
		if (k == 0) {
			entries(i);
			k = kind[i];
		}
		return (k & 2) != 0;
	}

	/**
	 * Whether block {@code i} is water as the rule of a breath has it (see {@link #entries(int)}): water to
	 * swim, a block of the sea it digs with the head under (see Guard#ofTheSea), or a block that is water
	 * once dug (see Air#floodsWhenDug) with no breath for the head there either; read on first ask.
	 */
	private boolean water(int i) {
		int k = kind[i];
		if (k == 0) {
			entries(i);
			k = kind[i];
		}
		return (k & 4) != 0;
	}

	/** Whether the air at block {@code i}'s head is a pocket about to be filled (see Air#waterComing): no breath. */
	private boolean coming(int i) {
		int k = kind[i];
		if (k == 0) {
			entries(i);
			k = kind[i];
		}
		return (k & 8) != 0;
	}

	/**
	 * Going straight down into block {@code n}: what's said of going in (see {@link #entries(int)}) with
	 * the block over it, where the head goes, as it is once the feet have been in it, clear. Read as the
	 * world has it, a block of rock there (dug on the way, as the block the step sets off from) made the
	 * way down into the water under it no way at all (W52: down through the floor of a sealed cave into
	 * the water under it, 68 ticks, and the map went round by a way of 293). Dug, it's open, or water if
	 * the water comes in: the cheaper of the two each way.
	 */
	private double[] downInto(int n) {
		int lx = n / (ny * nz), ly = (n / nz) % ny, lz = n % nz;
		int feet = cellKind((lx * cy + ly) * nz + lz), head = cellKind((lx * cy + ly + 1) * nz + lz);
		double[] e = entries(n);
		if (!cellKinds.get(head).solid()) {
			return e;
		}
		double[] d = dug.get(feet);
		if (d == null) {
			if (openId < 0) {
				Least.Cell open = new Least.Cell(), water = new Least.Cell();
				open.open = true;
				open.dig = 0;
				water.water = true;
				water.dig = 0;
				openId = cellKinds.size();
				cellKinds.add(open);
				waterId = cellKinds.size();
				cellKinds.add(water);
			}
			double[] o = entries(feet, openId), w = entries(feet, waterId);
			d = e.clone();
			for (int k = 0; k < 2 * WAYS; k++) {
				d[k] = Math.min(o[k], w[k]);
			}
			dug.put(feet, d);
		}
		return d;
	}

	/** Per kind of block, what going straight down into it costs with the head's block dug (see {@link #downInto}). */
	private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<double[]> dug = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
	/** The kinds of a block dug out: open, or water come in (see {@link #downInto}); -1 till first needed. */
	private int openId = -1, waterId = -1;

	/**
	 * A step (dx, dy, dz) into a block of kind {@code e}, setting off wet or dry ({@code layer}), its costs
	 * times {@code f} (the previous route's share): see the class's doc.
	 */
	private static double step(double[] e, double f, int layer, int dx, int dy, int dz) {
		int h = Math.abs(dx) + Math.abs(dz);
		if (h == 2 && into(e, layer, dy) == 0) {
			return INF; // and where some move goes in, past the corners too: see #expand
		}
		if (dy == 0) {
			double a = e[layer * WAYS + ACROSS] * f;
			return h == 1 ? a : a * ROOT2;
		}
		return e[layer * WAYS + Least.Way.of(h, dy).ordinal()] * f;
	}

	/** The moves that go into a block of kind {@code e} on the diagonal, setting off wet or dry ({@code layer}), {@code dy} up: see Moves#diagonalInto. */
	private static int into(double[] e, int layer, int dy) {
		return (int) e[INTO + layer * 3 + dy + 1];
	}

	/** The moves that go past block {@code i} on the diagonal, as a corner (with the block over it): see Moves#pastCorner. */
	private int past(int i) {
		return (int) entries(i)[PAST];
	}

	/** What's said of going into block {@code i} (see {@link #entries(int, int)}): read on first ask. */
	private double[] entries(int i) {
		int k = kind[i];
		if (k == 0) {
			int lx = i / nyz, ly = (i / nz) % ny, lz = i % nz;
			Least.Cell feet = cellKinds.get(cellKind((lx * cy + ly) * nz + lz)), head = cellKinds.get(cellKind((lx * cy + ly + 1) * nz + lz));
			double[] e = entries(cellKind((lx * cy + ly) * nz + lz), cellKind((lx * cy + ly + 1) * nz + lz));
			// What the block is once a route has been in it, as the search has it (see LocalPathfinder#airAfter, Wet):
			// a block dug where water comes in is water. A tunnel along the water's edge was a dry one to the
			// map, a breath at every block and a way on to dig, and the search's water (SWIM_LIMIT 4.2).
			dugAt.set(minX + lx, minY + ly + 1, minZ + lz);
			boolean headFloods = head.solid() && head.dig < INF && Air.floodsWhenDug(level, dugAt);
			boolean coming = head.open && Air.waterComing(level, dugAt);
			boolean headWet = e[HEAD_WATER] != 0 || headFloods;
			dugAt.set(minX + lx, minY + ly, minZ + lz);
			boolean feetFloods = feet.solid() && feet.dig < INF && Air.floodsWhenDug(level, dugAt);
			boolean water = e[FEET_SWIMS] != 0 || (feetFloods && (headWet || coming));
			k = (((int) e[KIND] + 1) << 4) | (coming ? 8 : 0) | (water ? 4 : 0) | (headWet ? 2 : 0)
					| (favored.test(BlockPos.asLong(minX + lx, minY + ly, minZ + lz)) ? 1 : 0);
			kind[i] = k;
			return e;
		}
		return kinds.get((k >> 4) - 1);
	}

	/**
	 * What the moves said for each kind of feet and head, asked once a kind (a window has few: asking
	 * every move about every block was most of the time): going in each way, dry
	 * and wet; dry and wet, which moves go in on the diagonal, down, level and up (see {@link #into});
	 * which go past it on the diagonal, as a corner (see {@link #past}); the head in water (1 or 0); and
	 * the kind's place in {@link #kinds}.
	 */
	private final Long2ObjectOpenHashMap<double[]> asked = new Long2ObjectOpenHashMap<>();

	private double[] entries(int feetKind, int headKind) {
		long pair = (long) feetKind << 32 | headKind;
		double[] e = asked.get(pair);
		if (e == null) {
			Least.Cell feet = cellKinds.get(feetKind), head = cellKinds.get(headKind);
			e = new double[FEET_SWIMS + 1];
			for (int layer = DRY; layer <= WET; layer++) {
				for (Least.Way way : Least.Way.values()) {
					e[layer * WAYS + way.ordinal()] = Moves.least(way, feet, head, layer == WET, speeds);
				}
				for (int dy = -1; dy <= 1; dy++) {
					e[INTO + layer * 3 + dy + 1] = Moves.diagonalInto(Least.Way.of(2, dy), feet, head, layer == WET, speeds);
				}
			}
			e[PAST] = Moves.pastCorner(feet, head);
			e[HEAD_WATER] = head.water ? 1 : 0;
			e[FEET_SWIMS] = feet.water || (feet.sea && feet.dig < INF) ? 1 : 0;
			e[KIND] = kinds.size();
			kinds.add(e);
			asked.put(pair, e);
		}
		return e;
	}

	/**
	 * Block {@code i}'s kind as the moves see it (see {@link #kind(Least.Cell)}), a number for each kind
	 * there is, read once a block: as the feet of a step and the head of the one under (once each way,
	 * reading was most of the map's time in a big window, TE6). Index {@code i} may be in the layer over
	 * the window (see {@link #cell}).
	 */
	private int cellKind(int i) {
		int k = cell[i];
		if (k != 0) {
			return k - 1;
		}
		describe(minX + i / (cy * nz), minY + (i / nz) % cy, minZ + i % nz, feetCell);
		long key = kind(feetCell);
		int id = cellIds.getOrDefault(key, -1);
		if (id < 0) {
			Least.Cell copy = new Least.Cell();
			copy.open = feetCell.open;
			copy.water = feetCell.water;
			copy.dig = feetCell.dig;
			copy.sea = feetCell.sea;
			copy.drop = feetCell.drop;
			copy.landing = feetCell.landing;
			id = cellKinds.size();
			cellKinds.add(copy);
			cellIds.put(key, id);
		}
		cell[i] = id + 1;
		return id;
	}

	/**
	 * All a move is told of a block, in one number: what digging it costs (but for the last bits of it),
	 * whether it's open, water, of the sea, and the fall under it (deeper than any drop it may take is
	 * all the same).
	 */
	private long kind(Least.Cell c) {
		long drop = Math.min(c.drop, speeds.maxDrop() + 1);
		return (Double.doubleToLongBits(c.dig) & ~0xFFFL) | (c.open ? 1 : 0) | (c.water ? 2 : 0) | (c.sea ? 4 : 0)
				| (long) c.landing.ordinal() << 3 | drop << 5;
	}

	/**
	 * Per column (x, z) of the window, from its bottom up: for each height, how many open cells are under
	 * it (not counting itself), and what's under those (see Least.Cell#drop). Worked out once a column;
	 * under the window's bottom isn't known, and a fall into there may end anywhere.
	 */
	private int[][] falls;
	/** Per column, as {@link #falls}: each height's block state, read once for the fall and for what the block is (see {@link #describe}). */
	private BlockState[][] states;
	private static final Least.Landing[] LANDINGS = Least.Landing.values();
	/**
	 * In a column of {@link #falls}, after each height's fall: what the block is, as {@link #read} would
	 * find it: not there (not loaded, or the void), water (open or not), open, or a block.
	 */
	private static final int NOTHING = 0, WATER = 1, OPEN_WATER = 2, PASSABLE = 3, BLOCK = 4;
	private final BlockPos.MutableBlockPos below = new BlockPos.MutableBlockPos();

	private void fallUnder(int x, int y, int z, Least.Cell c) {
		int[] column = column(x, z);
		int i = (y - minY) * 3;
		if (i < 0 || i + 1 >= column.length) {
			c.drop = 0;
			c.landing = Least.Landing.UNKNOWN;
			return;
		}
		c.drop = column[i];
		c.landing = LANDINGS[column[i + 1]];
	}

	/**
	 * Column (x, z), x and z in the window or the layer round it, read once from the window's bottom to two
	 * over its top: each height's fall (see {@link #falls}) and what's there. Once, as what's under a block
	 * and what it is were each asked of the world two or three times (a sixth of the map's time).
	 */
	private int[] column(int x, int z) {
		if (falls == null) {
			falls = new int[(nx + 2) * (nz + 2)][];
			states = new BlockState[(nx + 2) * (nz + 2)][];
		}
		int lx = x - minX + 1, lz = z - minZ + 1;
		boolean inTable = lx >= 0 && lz >= 0 && lx < nx + 2 && lz < nz + 2;
		int[] column = inTable ? falls[lx * (nz + 2) + lz] : null;
		if (column != null) {
			return column;
		}
		int top = maxY + 2;
		column = new int[(top - minY + 1) * 3];
		BlockState[] seen = new BlockState[top - minY + 1];
		int depth = 0;
		Least.Landing under = Least.Landing.UNKNOWN;
		BlockState last = null;
		for (int yy = minY; yy <= top; yy++) {
			int i = (yy - minY) * 3;
			column[i] = depth;
			column[i + 1] = under.ordinal();
			at.set(x, yy, z);
			int what;
			BlockState s = null;
			if (!Worlds.loaded(level, at) || (s = level.getBlockState(at)).is(Blocks.VOID_AIR)) {
				what = NOTHING;
				depth = 0;
				under = Least.Landing.UNKNOWN;
			} else if (BlockTable.water(s)) {
				what = BlockTable.empty(s, level, at) && !BlockTable.dangerous(s) ? OPEN_WATER : WATER;
				depth = 0;
				under = Least.Landing.WATER;
			} else if (passable(s, last)) {
				what = PASSABLE;
				depth++;
			} else {
				what = BLOCK;
				depth = 0;
				under = Least.Landing.HARD;
			}
			column[i + 2] = what;
			seen[yy - minY] = s;
			last = what == NOTHING ? null : s;
		}
		if (inTable) {
			falls[lx * (nz + 2) + lz] = column;
			states[lx * (nz + 2) + lz] = seen;
		}
		return column;
	}

	/**
	 * LocalPathfinder#isPassable of the block {@link #at}, its state {@code s}, loaded, with the block
	 * under it {@code under} if that's known (loaded, read just before), else read.
	 */
	private boolean passable(BlockState s, BlockState under) {
		if (!BlockTable.empty(s, level, at) || !BlockTable.clean(s)) {
			return false;
		}
		// Fences and walls are 1.5 blocks tall: the one below sticks half a block up into this cell.
		below.set(at.getX(), at.getY() - 1, at.getZ());
		return BlockTable.top(under != null ? under : level.getBlockState(below), level, below) <= 1.0 + 1e-6;
	}

	/** The block there, as the moves see it (see Least.Cell): open, water to swim, or a block and what digging it costs. */
	private void describe(int x, int y, int z, Least.Cell c) {
		c.open = false;
		c.water = false;
		c.dig = INF;
		c.sea = false;
		fallUnder(x, y, z, c);
		int lx = x - minX + 1, lz = z - minZ + 1, h = y - minY;
		if (lx < 0 || lz < 0 || lx >= nx + 2 || lz >= nz + 2 || h < 0 || h > maxY + 2 - minY) {
			at.set(x, y, z);
			if (!Worlds.loaded(level, at)) {
				return;
			}
			BlockState state = level.getBlockState(at);
			if (state.is(Blocks.VOID_AIR)) {
				return;
			}
			read(level, at, state, inventory, mode, digs, c);
			return;
		}
		// What read says, from what the column found (see #column).
		int what = falls[lx * (nz + 2) + lz][h * 3 + 2];
		if (what == NOTHING) {
			return;
		}
		if (what == OPEN_WATER) {
			c.water = true;
			c.dig = 0;
			return;
		}
		if (what == PASSABLE) {
			c.open = true;
			c.dig = 0;
			return;
		}
		BlockState state = states[lx * (nz + 2) + lz][h];
		at.set(x, y, z);
		c.sea = com.vale.helperbot.guard.Guard.ofTheSea(state);
		c.dig = dig(level, at, state, inventory, mode, digs);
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
						: (ticks + Estimates.Moves.BREAK_OVERHEAD) * mode.digCostFactor + BreakTimes.wearCost(inventory, state);
			}
			digs.put(state, cost);
			known = cost;
		}
		return known;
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

	// ---- The breath by label (on trial, HELPERBOT_AIR_LABELS; see docs/data/air-labels-proto-2026-12-13.txt) ----

	/** On trial: the breath by label (see {@link #labelled}) instead of the two figures of {@link #swimOk}. */
	private static final boolean LABELS = System.getenv("HELPERBOT_AIR_LABELS") != null;

	/**
	 * With the breath limited and the goal in the window: what's left from a block for a node with so much
	 * breath, by the search's own rule of air on every step of the way, not only up to the first breath
	 * (see LocalPathfinder#airAfter, #airForWork). Worked back from where the goal holds as the rest of
	 * the map, the same steps, but a block where the head is under holds labels, not one figure: what's
	 * left from there (cost) and the breath the way on from there takes before its next breath (need).
	 * One way from a block may be cheaper and another need less: both are kept, as the search keeps a
	 * cheaper node and one with more air (see LocalPathfinder#dominated); a label goes on only if it
	 * needs less than every label of that block gone on before, which cost no more. Each label is the
	 * figure of a way, never two ways' put together: rounded or merged at each block, it added up to
	 * nothing over a way of a hundred blocks (the proto's two wrong tries). A block with a breath has one
	 * figure: the way on from there sets off with a full breath.
	 *
	 * <p>A label's need is the breath a node must have there for the way on, by the search's rule at each
	 * step (see LocalPathfinder#airAfter): into a breath none (it comes back there); into a block where
	 * the head's under, the step's time at the fastest anything goes under water ({@link #UNDER_WATER_SPEED},
	 * never more than it takes) and, on arriving, enough for the reserve for the way up from there (see
	 * Air#enough) and for the rest. The way up at its least (see {@link #leastWayUp}). At the goal: the work
	 * there too (see LocalPathfinder#airForWork); at the goal's own block, the search's own way up (see
	 * {@link #labelTicks}). So it says no only where the search would.
	 */
	private final boolean labelled;
	/** Per block with a breath: its figure, and whether it's known for good. */
	private float[] breathCost;
	private java.util.BitSet breathDone;
	/** Per block where the head's under: the least need of its labels gone on (see {@link #labelled}). */
	private float[] leastNeed;
	/** Per block where the head's under: its labels gone on, the cheapest first (index into the lists below, -1: none). */
	private int[] firstLabel;
	private it.unimi.dsi.fastutil.floats.FloatArrayList labelNeed, labelCost;
	private it.unimi.dsi.fastutil.ints.IntArrayList labelNext;
	/** Labels waiting in {@link #labelQueue}: block, cost, need; slots let go of are used again. */
	private it.unimi.dsi.fastutil.ints.IntArrayList waitBlock, freeWaits;
	private it.unimi.dsi.fastutil.floats.FloatArrayList waitCost, waitNeed;
	/** The order labels go on in: cost and the least left to the bot (see {@link #steer}); a breath's block or a waiting label. */
	private LongHeapPriorityQueue labelQueue;
	/** Where the goal holds (see the constructor's seeds). */
	private java.util.BitSet goalHere;

	/** A breath as the search has one (see Air#breathable), in block {@code i} as a route leaves it: the head out, or dry once dug. */
	private boolean breathIn(int i) {
		return !wet(i) && !coming(i);
	}

	/** A need a full breath has. */
	private boolean fits(double need) {
		return need <= breath;
	}

	/** What a node arriving at block {@code i} where the head's under must have left: the search's rule (see Air#enough), the way up at its least. */
	// DEBUG (temporary, not to commit): the way up by the search's Escape instead (HELPERBOT_AIR_ESCAPE).
	static java.util.function.ToDoubleFunction<BlockPos> debugEscape;

	private double onArriving(int i) {
		if (debugEscape != null) {
			at.set(minX + i / nyz, minY + (i / nz) % ny, minZ + i % nz);
			return Conduct.Diving.PLAN_SLACK + Air.reserve(debugEscape.applyAsDouble(at.immutable()));
		}
		// (Where the head's under but the feet aren't in water, the way up isn't swum from there: the least, 0.)
		return Conduct.Diving.PLAN_SLACK + Air.reserve(swims(i) ? leastWayUp[i] : 0);
	}

	/**
	 * Per block where the head's under, the least the way up from there takes, as the search has a way up
	 * (LocalPathfinder#wayUp): the way out as things stand, swum (see Escape), or up to the hole its route
	 * dug, a floor over the water dropped through (see LocalPathfinder#holeAfter). Swum through the water
	 * any of the 26 ways at the fastest under water, to a block where the head's out as things stand or
	 * to a block over the water that's dry once dug: no more than either. Not to one dug from the side
	 * (the head under, no digging) or that the water fills.
	 */
	private float[] leastWayUp;

	private void startWaysUp() {
		int n = dist.length;
		leastWayUp = new float[n];
		Arrays.fill(leastWayUp, Float.POSITIVE_INFINITY);
		LongHeapPriorityQueue q = new LongHeapPriorityQueue();
		for (int i = 0; i < n; i++) {
			if (!swims(i)) {
				continue;
			}
			int x = i / nyz, y = (i / nz) % ny, z = i % nz;
			for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
				int bx = x + dx, by = y + dy, bz = z + dz;
				if ((dx | dy | dz) == 0 || bx < 0 || by < 0 || bz < 0 || bx >= nx || by >= ny || bz >= nz) continue;
				int b = (bx * ny + by) * nz + bz;
				boolean out = swims(b) ? headOut(b) : standIn(b) || (dx == 0 && dz == 0 && dy == 1 && breathIn(b));
				if (out) {
					leastWayUp[i] = (float) Math.min(leastWayUp[i], Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED);
				}
			}
			if (headOut(i)) {
				leastWayUp[i] = 0;
			}
			if (leastWayUp[i] < Float.POSITIVE_INFINITY) {
				q.enqueue(entry(leastWayUp[i], i, false));
			}
		}
		while (!q.isEmpty()) {
			long top = q.dequeueLong();
			int c = (int) (top & INDEX);
			float d = Float.intBitsToFloat((int) (top >>> 25));
			if (d > leastWayUp[c]) {
				continue;
			}
			int x = c / nyz, y = (c / nz) % ny, z = c % nz;
			for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
				int bx = x + dx, by = y + dy, bz = z + dz;
				if ((dx | dy | dz) == 0 || bx < 0 || by < 0 || bz < 0 || bx >= nx || by >= ny || bz >= nz) continue;
				int b = (bx * ny + by) * nz + bz;
				float nd = (float) (d + Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED);
				if (swims(b) && nd < leastWayUp[b]) {
					leastWayUp[b] = nd;
					q.enqueue(entry(nd, b, false));
				}
			}
		}
	}

	private void startLabels(it.unimi.dsi.fastutil.ints.IntArrayList seeds) {
		int n = dist.length;
		breathCost = new float[n];
		Arrays.fill(breathCost, Float.POSITIVE_INFINITY);
		breathDone = new java.util.BitSet(n);
		leastNeed = new float[n];
		Arrays.fill(leastNeed, Float.POSITIVE_INFINITY);
		firstLabel = new int[n];
		Arrays.fill(firstLabel, -1);
		labelNeed = new it.unimi.dsi.fastutil.floats.FloatArrayList();
		labelCost = new it.unimi.dsi.fastutil.floats.FloatArrayList();
		labelNext = new it.unimi.dsi.fastutil.ints.IntArrayList();
		waitBlock = new it.unimi.dsi.fastutil.ints.IntArrayList();
		freeWaits = new it.unimi.dsi.fastutil.ints.IntArrayList();
		waitCost = new it.unimi.dsi.fastutil.floats.FloatArrayList();
		waitNeed = new it.unimi.dsi.fastutil.floats.FloatArrayList();
		labelQueue = new LongHeapPriorityQueue();
		goalHere = new java.util.BitSet(n);
		startWaysUp();
		for (int k = 0; k < seeds.size(); k++) {
			int i = seeds.getInt(k);
			goalHere.set(i);
			double need = work + onArriving(i); // the work there takes breath too (see LocalPathfinder#airForWork)
			if (breathIn(i)) {
				offerBreath(i, 0);
			} else if (fits(need)) {
				offerLabel(i, 0, (float) need);
			}
		}
	}

	private void offerBreath(int i, float cost) {
		if (!breathDone.get(i) && cost < breathCost[i]) {
			breathCost[i] = cost;
			labelQueue.enqueue(labelKey(i, cost, i << 1));
		}
	}

	private void offerLabel(int i, float cost, float need) {
		if (need >= leastNeed[i]) {
			return; // one gone on already needs no more and costs no more
		}
		int w;
		if (freeWaits.isEmpty()) {
			w = waitBlock.size();
			waitBlock.add(i);
			waitCost.add(cost);
			waitNeed.add(need);
		} else {
			w = freeWaits.popInt();
			waitBlock.set(w, i);
			waitCost.set(w, cost);
			waitNeed.set(w, need);
		}
		labelQueue.enqueue(labelKey(i, cost, (w << 1) | 1));
	}

	/** A queue entry: cost and the least left to the bot, then a breath's block (even) or a waiting label (odd). */
	private long labelKey(int i, float cost, int what) {
		return ((long) Float.floatToIntBits((float) (cost + steer(i))) << 32) | (what & 0xFFFFFFFFL);
	}

	/** One off the label queue, gone on with (see {@link #labelled}); the block it was of, -1 if it was out of date. */
	private int nextLabel() {
		int what = (int) labelQueue.dequeueLong();
		int i;
		float cost, need;
		boolean isBreath = (what & 1) == 0;
		if (isBreath) {
			i = what >>> 1;
			if (breathDone.get(i)) {
				return -1;
			}
			breathDone.set(i);
			cost = breathCost[i];
			need = 0;
		} else {
			int w = what >>> 1;
			i = waitBlock.getInt(w);
			cost = waitCost.getFloat(w);
			need = waitNeed.getFloat(w);
			freeWaits.add(w);
			if (need >= leastNeed[i]) {
				return -1;
			}
			leastNeed[i] = need;
			int l = labelNeed.size();
			labelNeed.add(need);
			labelCost.add(cost);
			labelNext.add(-1);
			// (Labels of a block go on cheapest first: this one goes last.)
			if (firstLabel[i] < 0) {
				firstLabel[i] = l;
			} else {
				int last = firstLabel[i];
				while (labelNext.getInt(last) >= 0) {
					last = labelNext.getInt(last);
				}
				labelNext.set(last, l);
			}
		}
		settled++;
		goOnFrom(i, cost, isBreath ? 0 : need);
		return i;
	}

	/** Every block a step goes into {@code n} from (as {@link #expand}), at what it costs and the breath it takes. */
	private void goOnFrom(int n, float cost, float need) {
		double[] e = entries(n);
		double f = (kind[n] & 1) != 0 ? favor : 1;
		for (int layer = DRY; layer <= WET; layer++) {
			for (int h = 0; h <= 2; h++) {
				for (int v = 0; v <= 2; v++) {
					steps[(layer * 3 + h) * 3 + v] = step(e, f, layer, h, v - 1, 0);
				}
			}
		}
		boolean intoBreath = breathIn(n);
		int x = n / nyz, y = (n / nz) % ny, z = n % nz;
		for (int dx = -1; dx <= 1; dx++) {
			int bx = x - dx;
			if (bx < 0 || bx >= nx) {
				continue;
			}
			for (int dy = -1; dy <= 1; dy++) {
				int by = y - dy;
				if (by < 0 || by >= ny) {
					continue;
				}
				for (int dz = -1; dz <= 1; dz++) {
					int bz = z - dz;
					if ((dx | dy | dz) == 0 || bz < 0 || bz >= nz) {
						continue;
					}
					int b = (bx * ny + by) * nz + bz;
					int layer = wet(b) ? WET : DRY;
					int h = (dx & 1) + (dz & 1);
					double c = dy < 0 && h == 0 ? step(downInto(n), f, layer, 0, dy, 0) : steps[(layer * 3 + h) * 3 + dy + 1];
					if (c == INF) {
						continue;
					}
					if (h == 2 && (into(e, layer, dy) & past((x * ny + by) * nz + bz) & past((bx * ny + by) * nz + z)) == 0) {
						continue;
					}
					// Into a breath, none; into the head under, the time at the fastest under water and, there, the
					// reserve for the way up or the rest, whichever's more.
					double needHere = intoBreath ? 0 : Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED + Math.max(onArriving(n), need);
					if (!fits(needHere)) {
						continue;
					}
					float nc = (float) (cost + c);
					if (breathIn(b)) {
						offerBreath(b, nc);
					} else {
						offerLabel(b, nc, (float) needHere);
					}
				}
			}
		}
	}

	/**
	 * What's left from block {@code i} for a node with {@code air} (see {@link #labelled}): the cheapest
	 * label there whose need this breath has; where the goal holds with the head under, its own label is
	 * the search's own call there, by its own way up ({@code wayUpHere}, NaN: the least, 0). Infinite if
	 * none.
	 */
	private double labelTicks(int i, double air, double wayUpHere) {
		double d = INF;
		if (breathIn(i)) {
			while (!breathDone.get(i) && !labelQueue.isEmpty()) {
				nextLabel();
			}
			d = breathDone.get(i) ? breathCost[i] : INF;
		} else {
			// The labels gone on, then more till one this breath has.
			int seen = -1;
			while (true) {
				int l = seen < 0 ? firstLabel[i] : labelNext.getInt(seen);
				for (; l >= 0; l = labelNext.getInt(l)) {
					seen = l;
					if (has(i, l, air, wayUpHere)) {
						d = labelCost.getFloat(l);
						break;
					}
				}
				if (d < INF || labelQueue.isEmpty()) {
					break;
				}
				while (!labelQueue.isEmpty() && nextLabel() != i) {
					// on till another label of this block goes on
				}
			}
		}
		return d;
	}

	String debugLeastWayUp(BlockPos pos) {
		int i = index(pos.getX() - minX, pos.getY() - minY, pos.getZ() - minZ);
		return String.format(java.util.Locale.ROOT, "%.1f%s%s", leastWayUp == null ? -1f : leastWayUp[i], swims(i) ? "" : " notwater", breathIn(i) ? " breath" : "");
	}

	// DEBUG (temporary, not to commit): the labels' way from pos with air, step by step.
	String debugLabelWay(BlockPos pos, double air) {
		int i = index(pos.getX() - minX, pos.getY() - minY, pos.getZ() - minZ);
		double d = labelTicks(i, air, Double.NaN);
		StringBuilder sb = new StringBuilder(String.format(java.util.Locale.ROOT, "%.1f: ", d));
		double need = 0;
		boolean isBreath = breathIn(i);
		if (!isBreath) {
			for (int l = firstLabel[i]; l >= 0; l = labelNext.getInt(l)) if (labelCost.getFloat(l) == (float) d) { need = labelNeed.getFloat(l); break; }
		}
		for (int k = 0; k < 400; k++) {
			int x = i / nyz, y = (i / nz) % ny, z = i % nz;
			sb.append(minX + x).append(',').append(minY + y).append(',').append(minZ + z).append(isBreath ? "B" : "w")
					.append('=').append(cellStr(feetOf(i))).append('/').append(cellStr(headOf(i)))
					.append(String.format(java.util.Locale.ROOT, "/%.1f/n%.0f/u%.0f ", d, need, leastWayUp[i]));
			if (d <= 0) { sb.append("|end"); break; }
			int layer = wet(i) ? WET : DRY;
			int found = -1; double fd = 0, fneed = 0; boolean fb = false;
			for (int dx = -1; dx <= 1 && found < 0; dx++) for (int dy = -1; dy <= 1 && found < 0; dy++) for (int dz = -1; dz <= 1 && found < 0; dz++) {
				int X = x + dx, Y = y + dy, Z = z + dz;
				if ((dx | dy | dz) == 0 || X < 0 || Y < 0 || Z < 0 || X >= nx || Y >= ny || Z >= nz) continue;
				int m = (X * ny + Y) * nz + Z;
				double[] e = entries(m);
				double f = (kind[m] & 1) != 0 ? favor : 1;
				int h = (dx & 1) + (dz & 1);
				double c = dy < 0 && h == 0 ? step(downInto(m), f, layer, 0, dy, 0) : step(e, f, layer, h, dy, 0);
				if (c == INF) continue;
				if (h == 2 && (into(e, layer, dy) & past((X * ny + y) * nz + z) & past((x * ny + y) * nz + Z)) == 0) continue;
				if (breathIn(m)) {
					if (breathDone.get(m) && Math.abs((float) (breathCost[m] + c) - (float) d) < 1e-2) { found = m; fd = breathCost[m]; fneed = 0; fb = true; }
				} else {
					double t = Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED;
					for (int l = firstLabel[m]; l >= 0 && found < 0; l = labelNext.getInt(l)) {
						double nh = t + Math.max(onArriving(m), labelNeed.getFloat(l));
						if (Math.abs((float) (labelCost.getFloat(l) + c) - (float) d) < 1e-2 && (isBreath || nh <= need + 1e-2)) { found = m; fd = labelCost.getFloat(l); fneed = labelNeed.getFloat(l); fb = false; }
					}
				}
			}
			if (found < 0) { sb.append("|lost"); break; }
			i = found; d = fd; need = fneed; isBreath = fb;
		}
		return sb.toString();
	}

	/** Whether a node with {@code air} at block {@code i} can go the way of its label {@code l}: the search's rule there. */
	private boolean has(int i, int l, double air, double wayUpHere) {
		if (labelCost.getFloat(l) == 0 && goalHere.get(i)) {
			// The goal's own label: done here (see LocalPathfinder#airForWork).
			return Air.enough(air, Double.isNaN(wayUpHere) ? 0 : wayUpHere, work + Conduct.Diving.PLAN_SLACK);
		}
		return air >= labelNeed.getFloat(l);
	}

	private void push(int i) {
		enqueue(i, dist[i]);
	}

	/**
	 * In the queue at {@code d} and the least left from the bot to there (see the class's doc); the index in
	 * the low bits. A block already in it moves up if this is less, and stays as it is if not: what it's in
	 * at then is a face's least (see {@link #settle}), which comes up first, and the way found is still there.
	 */
	private void enqueue(int i, double d) {
		enqueue(i, d, false);
	}

	/** As {@link #enqueue(int, double)}, the figure of a way only in the water if {@code typeA} (see {@link #expand}). */
	private void enqueue(int i, double d, boolean typeA) {
		long entry = (Double.doubleToLongBits(d + steer(i)) >>> keyShift << keyShift) | (typeA ? TYPE_A : 0) | i;
		int s = (typeA ? slotA : slot)[i] - 1;
		if (s < 0) {
			if (heapSize == heap.length) {
				heap = Arrays.copyOf(heap, heapSize * 2);
			}
			s = heapSize++;
		} else if (entry >= heap[s]) {
			return;
		}
		up(s, entry);
	}

	/** Takes the least entry off the queue. */
	private long pop() {
		long top = heap[0];
		place(top, 0);
		long last = heap[--heapSize];
		if (heapSize > 0) {
			down(0, last);
		}
		return top;
	}

	/** Puts {@code entry} at {@code s} or above it, what's above and more moving down. */
	private void up(int s, long entry) {
		while (s > 0) {
			int parent = (s - 1) >>> 1;
			long p = heap[parent];
			if (p <= entry) {
				break;
			}
			heap[s] = p;
			place(p, s + 1);
			s = parent;
		}
		heap[s] = entry;
		place(entry, s + 1);
	}

	/** Puts {@code entry} at {@code s} or under it, what's under and less moving up. */
	private void down(int s, long entry) {
		int half = heapSize >>> 1;
		while (s < half) {
			int child = 2 * s + 1;
			long c = heap[child];
			int right = child + 1;
			if (right < heapSize && heap[right] < c) {
				child = right;
				c = heap[right];
			}
			if (entry <= c) {
				break;
			}
			heap[s] = c;
			place(c, s + 1);
			s = child;
		}
		heap[s] = entry;
		place(entry, s + 1);
	}

	/** Records where {@code entry} is in the heap, plus one (0: out of it). */
	private void place(long entry, int s) {
		(slotA != null && (entry & TYPE_A) != 0 ? slotA : slot)[(int) (entry & INDEX)] = s;
	}

	/** The least from where the search sets off to block {@code i}: the straight line across at {@link #perBlock}. */
	private double steer(int i) {
		return steerByColumn[i / nyz * nz + i % nz];
	}

	private int index(int lx, int ly, int lz) {
		return (lx * ny + ly) * nz + lz;
	}

	private static double sq(double v) {
		return v * v;
	}
}
