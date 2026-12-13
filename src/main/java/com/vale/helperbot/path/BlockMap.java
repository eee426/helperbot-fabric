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
		debugSeeds = seeds; // DEBUG (temporary, not to commit)
		boolean inside = tx >= minX && tx <= maxX && tz >= minZ && tz <= maxZ && (horizontalOnly || (ty >= minY && ty <= maxY));
		targetBeyond = !inside;
		// With the goal in the window and the breath limited: which water it can be swum to from (see #swimOk).
		this.breath = breath;
		this.work = work;
		swimOk = anyInside && breath < INF ? swimFromGoal(seeds, breath) : null;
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
			settle(i);
			d = Math.min(state[i] == SETTLED ? dist[i] : INF, stateA != null && stateA[i] == SETTLED ? distA[i] : INF);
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
		if (swimOk == null) {
			return Double.NaN;
		}
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) {
			return Double.NaN;
		}
		int i = index(lx, ly, lz);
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
		if (swimLast == null) {
			return false;
		}
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) {
			return false;
		}
		int i = index(lx, ly, lz);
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

	// ---- DEBUG (temporary, not to commit): the air-bucketed map, prototype (option 3, step 1) ----
	private it.unimi.dsi.fastutil.ints.IntArrayList debugSeeds;
	private static final int Q = 30;

	/** A breath as the search has one, block i: the head out (or dry once dug), no water coming. */
	private boolean pBreath(int i) {
		return !wet(i) && !coming(i);
	}

	/**
	 * Backward Dijkstra over (block, air used since the last breath, in buckets of Q): a block with a
	 * breath one figure, one with the head under one per bucket. Steps as #expand prices them; a step into
	 * a block with the head under uses its cost in air, kept to breath - used - slack >= reserve(0); a
	 * step into a breath none. Loosest: nothing asked at the goal. Each state at its bucket's least air
	 * used. Reports the figures asked and the cost.
	 */
	String debugAirMap(BlockPos[] at, int[] airs) {
		// Exact labels (cost, r): r the ticks under water from here on to the last block before the next
		// breath, as #airAfter counts them (a step into a head-under block its cost, into a breath none).
		// Dijkstra by cost: a label of a head-under block goes on only if its r is less than every label of
		// that block gone on before (those cost no more): the labels no other is better than on both. A
		// breath block one label (r 0). Kept to r <= limit; asked with a node's air a: r <= a - slack - reserve(0).
		long t0 = System.nanoTime();
		int n = dist.length;
		double limit = breath - Conduct.Diving.PLAN_SLACK - Air.reserve(0);
		float[] cB = new float[n];
		Arrays.fill(cB, Float.POSITIVE_INFINITY);
		boolean[] doneB = new boolean[n];
		float[] minR = new float[n]; // per head-under block, the least r of the labels gone on
		Arrays.fill(minR, Float.POSITIVE_INFINITY);
		// per head-under block, the labels gone on: (r, cost) pairs, for asking
		it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<it.unimi.dsi.fastutil.floats.FloatArrayList> labels = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
		it.unimi.dsi.fastutil.floats.FloatArrayList arenaR = new it.unimi.dsi.fastutil.floats.FloatArrayList();
		it.unimi.dsi.fastutil.ints.IntArrayList arenaCell = new it.unimi.dsi.fastutil.ints.IntArrayList();
		LongHeapPriorityQueue q = new LongHeapPriorityQueue();
		long[] counts = new long[3]; // breath settled, head-under labels gone on, pushed
		for (int k = 0; k < debugSeeds.size(); k++) {
			int i = debugSeeds.getInt(k);
			if (pBreath(i)) {
				cB[i] = 0;
				q.enqueue(((long) Float.floatToIntBits(0f) << 32) | (long) i << 1);
			} else {
				arenaR.add(0f);
				arenaCell.add(i);
				q.enqueue(((long) Float.floatToIntBits(0f) << 32) | ((long) (arenaR.size() - 1) << 1) | 1);
			}
		}
		int[] askIdx = new int[at.length];
		long[] askedAt = new long[at.length];
		for (int a = 0; a < at.length; a++) askIdx[a] = index(at[a].getX() - minX, at[a].getY() - minY, at[a].getZ() - minZ);
		double[] stepCost = new double[2 * 3 * 3];
		while (!q.isEmpty()) {
			long top = q.dequeueLong();
			float C = Float.intBitsToFloat((int) (top >>> 32));
			long low = top & 0xFFFFFFFFL;
			boolean isB = (low & 1) == 0;
			int cell;
			float R;
			if (isB) {
				cell = (int) (low >>> 1);
				if (doneB[cell] || C > cB[cell]) continue;
				doneB[cell] = true;
				counts[0]++;
				R = 0;
			} else {
				int ai = (int) (low >>> 1);
				cell = arenaCell.getInt(ai);
				R = arenaR.getFloat(ai);
				if (R >= minR[cell]) continue;
				minR[cell] = R;
				labels.computeIfAbsent(cell, k -> new it.unimi.dsi.fastutil.floats.FloatArrayList()).add(R);
				labels.get(cell).add(C);
				counts[1]++;
			}
			for (int a = 0; a < at.length; a++) if (askedAt[a] == 0 && askIdx[a] == cell) askedAt[a] = System.nanoTime() - t0;
			int nn = cell;
			double[] e = entries(nn);
			double f = (kind[nn] & 1) != 0 ? favor : 1;
			for (int layer = DRY; layer <= WET; layer++) for (int h = 0; h <= 2; h++) for (int vv = 0; vv <= 2; vv++) stepCost[(layer * 3 + h) * 3 + vv] = step(e, f, layer, h, vv - 1, 0);
			int x = nn / nyz, y = (nn / nz) % ny, z = nn % nz;
			for (int dx = -1; dx <= 1; dx++) {
				int bx = x - dx;
				if (bx < 0 || bx >= nx) continue;
				for (int dy = -1; dy <= 1; dy++) {
					int by = y - dy;
					if (by < 0 || by >= ny) continue;
					for (int dz = -1; dz <= 1; dz++) {
						int bz = z - dz;
						if ((dx | dy | dz) == 0 || bz < 0 || bz >= nz) continue;
						int b = (bx * ny + by) * nz + bz;
						int layer = wet(b) ? WET : DRY;
						int h = (dx & 1) + (dz & 1);
						double c = dy < 0 && h == 0 ? step(downInto(nn), f, layer, 0, dy, 0) : stepCost[(layer * 3 + h) * 3 + dy + 1];
						if (c == INF) continue;
						if (h == 2 && (into(e, layer, dy) & past((x * ny + by) * nz + bz) & past((bx * ny + by) * nz + z)) == 0) continue;
						float nc = (float) (C + c);
						// air: at the fastest anything goes under water (as #swimFromGoal), never more than the step takes
						float nr = isB ? 0f : (float) (R + Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED);
						if (nr > limit) continue;
						if (pBreath(b)) {
							if (!doneB[b] && nc < cB[b]) {
								cB[b] = nc;
								counts[2]++;
								q.enqueue(((long) Float.floatToIntBits(nc) << 32) | (long) b << 1);
							}
						} else if (nr < minR[b]) {
							arenaR.add(nr);
							arenaCell.add(b);
							counts[2]++;
							q.enqueue(((long) Float.floatToIntBits(nc) << 32) | ((long) (arenaR.size() - 1) << 1) | 1);
						}
					}
				}
			}
		}
		long total = System.nanoTime() - t0;
		int maxLabels = 0;
		long sumLabels = 0;
		for (var l : labels.values()) { maxLabels = Math.max(maxLabels, l.size() / 2); sumLabels += l.size() / 2; }
		StringBuilder sb = new StringBuilder(String.format(java.util.Locale.ROOT,
				"exact labels, breath %.0f, limit %.0f; breath blocks %d; head-under blocks %d, labels %d (most at one block %d); pushed %d; all %.0f ms",
				breath, limit, counts[0], labels.size(), sumLabels, maxLabels, counts[2], total / 1e6));
		for (int a = 0; a < at.length; a++) {
			int i = askIdx[a];
			double val = INF;
			if (pBreath(i)) val = cB[i];
			else if (labels.containsKey(i)) {
				double rMax = airs[a] - Conduct.Diving.PLAN_SLACK - Air.reserve(0);
				var l = labels.get(i);
				for (int k = 0; k < l.size(); k += 2) if (l.getFloat(k) <= rMax) val = Math.min(val, l.getFloat(k + 1));
			}
			sb.append(String.format(java.util.Locale.ROOT, " | %d,%d,%d air %d (%s): %.1f, first reached after %.0f ms",
					at[a].getX(), at[a].getY(), at[a].getZ(), airs[a], pBreath(i) ? "breath" : "head under", val, askedAt[a] / 1e6));
		}
		return sb.toString();
	}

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
