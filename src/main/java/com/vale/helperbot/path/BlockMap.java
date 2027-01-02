package com.vale.helperbot.path;

import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.moves.Least;
import com.vale.helperbot.path.moves.Moves;
import com.vale.helperbot.path.moves.Stroke;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
 * the window, each step at the least the moves' steps cost going into the block it goes into (see
 * Moves#least). No coarse cells, only the blocks and the steps between them, so it can only ever say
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
 * Moves#diagonalInto, Moves#pastCorner: it went past corners of rock no move gets by); up or down, what
 * going into it up or down costs; up or down and across at once (a stair, a jump onto a ledge, off one),
 * what the step of a move that goes so costs (see Least.Way), by the third block it goes by too (see {@link #slope}): no rule of the map's own, so it
 * can't say less than the moves do by more than what it can't see. A fall goes through the blocks under it one at
 * a time, each at the least a block of a long fall costs. Wet or dry, setting off: the head under water
 * in the block it sets off from or not (see Guard#ofTheSea: wet, only what's of the sea is dug), which
 * the block says itself, so out of a dry mine up through its roof into the sea is a step like any other.
 * And its feet at the bottom of that block or not known where in it: with the floor where it goes known too, how
 * far it rises or drops is, else it may be a stair or a half step (see Least.Stance, Least.Cell#floor).
 *
 * <p>From where the goal may hold out (or, with the target beyond the window, in from the window's faces,
 * each at what's left from there by {@link TravelEstimate}), an A* towards the bot, resumed for each
 * block asked about that isn't settled yet: steered by the straight line across to the bot at the least
 * a block across costs, which no step goes under (across a block at least that, on the diagonal the root
 * of 2 of it, up and down only add), so a block settled has the figure plain Dijkstra would give it.
 *
 * <p>Where the head's under water a block has more than one figure, by how long the bot has been under when
 * it gets there (see {@link #offer}). It doesn't know the blocks laid or dug on the way, or the water let
 * in: the search checks those step by step, the map only says where to look first.
 */
final class BlockMap {
	private static final double INF = Double.POSITIVE_INFINITY;
	/** Steered by when nothing better is known (a block the map can't get to the target from). */
	private static final double FAR = 1e7;
	/** How many blocks it settles between two looks at whether a bot can't wait, or this is no longer wanted (see PathJob#yieldToUrgent, #calledOff): some milliseconds' worth. */
	private static final int YIELD = 1024;
	/** On top of what's left from an edge of the window that's been seen past, or is in mid-air (see {@link #inMidAir}): more than any trip estimate, less than {@link #FAR}. */
	private static final double SEEN_PAST = 1e6;
	private static final double ROOT2 = Math.sqrt(2);
	/** How it stands where a step sets off (see Least.Stance): its head under water, its feet at the bottom of their cell, a bit each. */
	private static final int WET = 1, BOTTOM = 2, STANCES = 4;
	/** Where a block is in the map's A*: not reached, reached, its figure known for good. */
	private static final byte NEW = 0, OPEN = 1, SETTLED = 2;
	/** The low bits of a queue entry: the block's index. */
	private static final long INDEX = (1L << 24) - 1;
	/** Most blocks a window may have for a map of it: as many as have an index (see {@link #INDEX}). */
	static final long MOST = INDEX;
	/** In a block's kind: what's said of going into it (see {@link #entries}), where; first what each step costs (see {@link #step}). */
	private static final int INTO = STANCES * 3 * 3, PAST = INTO + STANCES * 3, HEAD_WATER = PAST + 1, KIND = HEAD_WATER + 1, FEET_SWIMS = KIND + 1,
			THIRD = FEET_SWIMS + 1, ENTRIES = THIRD + STANCES * 2 * 2;
	/** A block that takes nothing to dig, and one that can't be: for what a step costs whatever the third block is (see {@link #slope}). */
	private static final Least.Cell FREE = new Least.Cell(), SHUT = new Least.Cell();

	static {
		SHUT.dig = INF;
	}

	/**
	 * What a block is, a bit each, in the low bits of {@link #kind} (see {@link #entries(int)}): of the previous
	 * route; the head's under water there, or will be once it's dug; water as the rule of a breath has it (to
	 * swim, of the sea and dug with the head under, see Guard#ofTheSea, or water once dug, see Air#floodsWhenDug,
	 * with no breath for the head there either); the air at the head a pocket about to be filled (see
	 * Air#waterComing), no breath; the feet at the bottom of it for sure, not on a low block or afloat.
	 */
	private static final int FAVORED = 1, HEAD_WET = 2, IN_WATER = 4, FILLING = 8, AT_BOTTOM = 16, MARKS = 5;
	/** In {@link #cell}, under a block's kind: whether water gets into it was asked, and does (see {@link #fills}). */
	private static final int FILLS_ASKED = 1, FILLS = 2, FILLS_BITS = 2;

	private final BlockGetter level;
	private final Inventory inventory;
	private final Mode mode;
	private final TravelEstimate beyond;
	private final Seen seen;
	private final int minX, minY, minZ, maxX, maxY, maxZ;
	private final int nx, ny, nz;
	/** Per block with the head out (see {@link #headOut}): the cheapest way to where the goal may hold from it, as far as known. */
	private final double[] dist;
	private final byte[] state;
	/**
	 * Per block: 0 till it's read, then its kind's place in {@link #kinds} plus one, above what it is, a bit
	 * each (see {@link #FAVORED}, {@link #marks}).
	 */
	private final int[] kind;
	/** Per block: a face of the window, in the queue at the least the trip estimate can say, not yet asked. */
	private final boolean[] face;
	private final ArrayList<double[]> kinds = new ArrayList<>();
	/**
	 * Per block of the window and the layer over it ((x * cy + y) * nz + z, see {@link #cellKind}): 0 till
	 * it's read, then its kind's number plus one, above two bits (see {@link #fills}).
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
	 * @param sprintSwim it may sprint-swim on the food it has (see Air#sprintBlocks)
	 * @param places where the goal holds round (see PathGoal#places): within each one's reach of where it's
	 *               measured from, the target's cell where that's null
	 * @param favored blocks of the previous route, charged {@code favor} of the cost (see {@link #favored})
	 * @param maxDrop the highest drop onto something hard it may take now (see Least.Speeds)
	 * @param canBuild it may lay blocks (see Least.Speeds)
	 * @param breath the most ticks it may be under water on a breath as the search has it (Air.Profile#full),
	 *               infinite if its breath isn't limited
	 * @param work   what it will do at the goal, ticks under water (see Air.Profile#workTicks)
	 * @param seen   what the trip's searches have got to so far, or null (see {@link #leftFrom})
	 * @param air    the search's way up to air (see {@link #near})
	 */
	BlockMap(BlockGetter level, Inventory inventory, Mode mode, BlockPos target, boolean horizontalOnly, TravelEstimate beyond, BlockPos from,
			 int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean sprintSwim, java.util.List<PathGoal.Place> places,
			 LongPredicate favored, double favor, int maxDrop, boolean canBuild, double breath, double work, Seen seen, Escape air) {
		long t0 = System.nanoTime();
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.beyond = beyond;
		this.seen = seen;
		this.air = air;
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
		if (n > MOST) {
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
		speeds = new Least.Speeds(1.0 / mode.speed(), sprintSwim, GameFacts.fallTicks(height) / height, maxDrop, canBuild);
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
		// across, the floor anywhere in it, across only where the height doesn't count; of those, where what has to be
		// in reach could be (see InReach#couldFrom), and a route may end. From there what's left is
		// what it takes there at the least (see PathGoal.Place#left): of several places, the least of them.
		it.unimi.dsi.fastutil.ints.Int2DoubleLinkedOpenHashMap seeds = new it.unimi.dsi.fastutil.ints.Int2DoubleLinkedOpenHashMap();
		seeds.defaultReturnValue(INF);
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
						if (d2 <= r * r + 1e-9 && place.left() < seeds.get(i) && (place.in() == null || horizontalOnly || mayEndIn(i)
								&& place.in().couldFrom(x, y, z, (marks(i) & AT_BOTTOM) != 0))) {
							seeds.put(i, place.left());
						}
					}
				}
			}
			int bx = (int) Math.floor(px), by = (int) Math.floor(py), bz = (int) Math.floor(pz);
			boolean in = bx >= minX && bx <= maxX && bz >= minZ && bz <= maxZ && (horizontalOnly || (by >= minY && by <= maxY));
			anyInside |= in;
			if (!in && !(bx == tx && by == ty && bz == tz)) {
				others.add(new double[]{px, pz, r, place.left()}); // beyond the window, and not the target the trip estimate is for
			}
		}
		beyondOthers = others.toArray(new double[0][]);
		boolean inside = tx >= minX && tx <= maxX && tz >= minZ && tz <= maxZ && (horizontalOnly || (ty >= minY && ty <= maxY));
		targetBeyond = !inside;
		this.breath = breath;
		this.work = work;
		for (var seed : seeds.int2DoubleEntrySet()) {
			int i = seed.getIntKey();
			if (headOut(i)) {
				dist[i] = seed.getDoubleValue();
				state[i] = OPEN;
				enqueue(i, dist[i]);
			} else {
				offer(i, seed.getDoubleValue(), mostUnder(i, work));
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
							if (!seeds.containsKey(i)) {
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

	/** Not in mid-air, with no blocks to lay under it: no route ends there, it's only passed falling (see Least.Cell#overNothing). */
	private boolean mayEndIn(int i) {
		return speeds.canBuild() || !cellKinds.get(cellKind(i / nyz * cy * nz + i % nyz)).overNothing();
	}

	/** The most it may be under water on a breath, and what it will do at the goal, ticks under water (see the constructor). */
	private final double breath, work;
	/** The fastest anything goes under water (see GameFacts#UNDER_WATER_TOP_SPEED). */
	private static final double UNDER_WATER_SPEED = GameFacts.UNDER_WATER_TOP_SPEED;

	/**
	 * In block {@code i}, as a route leaves it, the head's in air that lasts (see Air#breathable): the way on
	 * from there is on a full breath, so it has one figure. (Everywhere, if the breath isn't limited.)
	 */
	private boolean headOut(int i) {
		return breath == INF || breathes(marks(i));
	}

	/** The same of a block's marks, the breath limited. */
	private static boolean breathes(int marks) {
		return (marks & (HEAD_WET | FILLING)) == 0;
	}

	/**
	 * The ways on from the blocks where the head's under (see {@link #offer}), one a slot: what it costs, the
	 * most ticks it may have been under on getting there, and the next of its block's, a slot plus one (0:
	 * none). Slots let go of are used again, from {@link #freeWays}.
	 */
	private double[] wayCost;
	private float[] wayUnder;
	private int[] wayNext;
	private int ways, freeWays;
	/** Per block: its first way, and the last of those gone on from; a slot plus one, 0 for none. Made when the first is. */
	private int[] first, gone;

	/**
	 * A way on from block {@code i}, where the head's under, at {@code cost}, for a bot that has been under no
	 * more than {@code under} ticks when it gets there. The search holds every step of a dive to what's left of
	 * the breath (see LocalPathfinder#airAfter), so a way that swims on to the goal, or to the next air, is one
	 * only for who gets there early enough: each step of it is at the most as long after going under as
	 * {@link #mostUnder} says of the block it goes into. A cheaper way may hold for less long: both are kept,
	 * the cheapest first, each dearer and holding for longer than the one before it: of two at the same cost
	 * ({@link #SAME_COST}) only the one that holds for longer is any use. (Two figures a block used to do: a way
	 * only in the water, checked for one breath, and any other, not checked at all, as it had been out for air
	 * some time. So a pocket of air by the goal made the whole sea over it a way there, a dive of two breaths,
	 * and a million nodes went on it: SWIM_LIMIT 11.12.)
	 */
	private void offer(int i, double cost, double under) {
		if (under < 0) {
			return;
		}
		if (first == null) {
			first = new int[dist.length];
			gone = new int[dist.length];
			wayCost = new double[1024];
			wayUnder = new float[1024];
			wayNext = new int[1024];
		}
		int last = gone[i], before = last;
		if (last != 0 && wayUnder[last - 1] >= under - SAME) {
			return;
		}
		int w = last == 0 ? first[i] : wayNext[last - 1];
		while (w != 0 && wayCost[w - 1] <= cost + SAME_COST) {
			if (wayUnder[w - 1] >= under - SAME) {
				return;
			}
			if (wayCost[w - 1] >= cost - SAME_COST) {
				break; // as dear, for less long: it goes
			}
			before = w;
			w = wayNext[w - 1];
		}
		while (w != 0 && wayUnder[w - 1] <= under) { // dearer, and for no longer
			int next = wayNext[w - 1];
			wayNext[w - 1] = freeWays;
			freeWays = w;
			w = next;
		}
		int slot = freeWays;
		if (slot != 0) {
			freeWays = wayNext[slot - 1];
		} else {
			if (ways == wayCost.length) {
				wayCost = Arrays.copyOf(wayCost, ways * 2);
				wayUnder = Arrays.copyOf(wayUnder, ways * 2);
				wayNext = Arrays.copyOf(wayNext, ways * 2);
			}
			slot = ++ways;
		}
		wayCost[slot - 1] = cost;
		wayUnder[slot - 1] = (float) under;
		wayNext[slot - 1] = w;
		if (before == 0) {
			first[i] = slot;
		} else {
			wayNext[before - 1] = slot;
		}
		if (before == last) {
			enqueue(i, cost); // the cheapest not gone on from
		}
	}

	/** The cheapest way of block {@code i} not gone on from yet, a slot plus one; 0 for none. */
	private int waiting(int i) {
		return first == null ? 0 : gone[i] == 0 ? first[i] : wayNext[gone[i] - 1];
	}

	/**
	 * The most ticks it may have been under on arriving in block {@code i}, with {@code toDo} ticks of work there:
	 * the search's rule (see Air#enough), what's left of a full breath against the way up from there. That's
	 * the nearer of the air there is now ({@link #near}) and where it went under, no further back than it's been
	 * under. It isn't another hole the route dug before, so the map needn't know of those: the route was at that
	 * hole with its head out, and straight from there it's here sooner, on more air, than round by where it went
	 * under (in full: SWIM_LIMIT 11.12).
	 */
	private double mostUnder(int i, double toDo) {
		double left = breath - toDo - Conduct.Diving.PLAN_SLACK;
		return Math.max(left - Air.reserve(near(i)), thereAndBack(left));
	}

	/** The most ticks out that leave enough of {@code left} to go back the same way. */
	private static double thereAndBack(double left) {
		return (left - Air.reserve(0)) / (1 + Air.reserve(1) - Air.reserve(0));
	}

	/** The search's own way up to air (see Escape): the world as it is, what's past the window too. Put in with each search (see KeptMaps). */
	private Escape air;
	private final BlockPos.MutableBlockPos nearAt = new BlockPos.MutableBlockPos();

	/** For the search it's kept for now: the same blocks, a table of its own. */
	BlockMap by(Escape air) {
		this.air = air;
		return this;
	}

	/**
	 * Ticks up to air from block {@code i}, the head under there, as it is now, before any route: the search's own word (see
	 * Escape#field), so it's never more than that. 0 where the bot doesn't fit as it is, something to dig first: the least.
	 * (The map worked it out for itself, and took what's past the window's edge for air: all of a flooded tunnel that went on
	 * past it was a way there, AF10.)
	 */
	private double near(int i) {
		nearAt.set(minX + i / nyz, minY + (i / nz) % ny, minZ + i % nz);
		return air.fitsThere(nearAt) ? air.field(nearAt) : 0;
	}

	/** Some move goes from block {@code from} into {@code into} next to it: the moves' own word, past the corners too, as {@link #expand} has it. */
	private boolean goesInto(int from, int into, int dx, int dy, int dz) {
		int off = stance(marks(from)), h = (dx & 1) + (dz & 1);
		double[] e = entries(into);
		if (e[step(off, h, dy)] == INF) {
			return false;
		}
		return h < 2 || (into(e, off, dy) & past(from + dx * nyz) & past(from + dz)) != 0;
	}

	/**
	 * No move takes less time than this between two blocks next to each other, one or both water: in water the
	 * swim's own (see Stroke), as slow as it is with no food to sprint on; into it or out of it the fastest
	 * anything goes there (it may fall in).
	 */
	private double leastUnderWater(boolean aWater, boolean bWater, int dx, int dy, int dz) {
		return aWater && bWater ? Stroke.between(dx, dy, dz, speeds.mayRun()) : Math.sqrt(dx * dx + dy * dy + dz * dz) / UNDER_WATER_SPEED;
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
			least = Math.min(least, perBlock * Math.max(0, across - o[2]) + o[3]);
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
		return leastAcross(new Least.Speeds(1.0 / mode.speed(), mode.sprint, GameFacts.fallTicks(1), mode.maxDrop, false));
	}

	/** Blocks whose figure it has settled so far (for the record, see Trace). */
	int settled;

	/** Ways it kept at once at the most, where the head's under (for the RG scenes, see {@link #offer}). */
	int ways() {
		return ways;
	}

	/** Time it took so far (for the TE scenes). */
	long nanos() {
		return nanos;
	}

	/** The last {@link #ticks} was only a least: more is left than was asked about (see there). */
	boolean atLeast;

	/**
	 * What's left from here at the least, for a bot that (with its head under here) has been under {@code under}
	 * ticks. Over {@code enough}, only that it's no less than what's said: the map is worked out no further
	 * ({@link #atLeast}). (A block where it has been under too long for any way on had the whole window gone
	 * through for one: that was half of the map's time in a sea.)
	 */
	double ticks(BlockPos pos, double under, double enough) {
		atLeast = false;
		int lx = pos.getX() - minX, ly = pos.getY() - minY, lz = pos.getZ() - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= nx || ly >= ny || lz >= nz) {
			return beyond.ticks(pos); // (outside the window: no step ends there, see LocalPathfinder#step)
		}
		long t0 = System.nanoTime();
		int i = index(lx, ly, lz);
		double d;
		while (Double.isNaN(d = known(i, under))) {
			if (heapSize == 0) {
				d = FAR + beyond.straight(pos);
				break;
			}
			double least = Double.longBitsToDouble(heap[0] & ~INDEX) - steer(i);
			if (least > enough) {
				atLeast = true;
				d = least;
				break;
			}
			settleNext();
			if ((settled & YIELD - 1) == 0) {
				t0 += PathJob.yieldToUrgent(); // (one ask may go through the whole window: ten seconds of it, WB4)
				if (PathJob.calledOff()) {
					d = FAR; // (nobody waits for it)
					break;
				}
			}
		}
		nanos += System.nanoTime() - t0;
		return d;
	}

	/** What's left from block {@code i} (see {@link #ticks}), if that's known for good; else NaN. */
	private double known(int i, double under) {
		if (headOut(i)) {
			return state[i] == SETTLED ? dist[i] : Double.NaN;
		}
		if (first == null || gone[i] == 0 || wayUnder[gone[i] - 1] < under - ROUNDING) {
			return Double.NaN;
		}
		int w = first[i];
		while (wayUnder[w - 1] < under - ROUNDING) {
			w = wayNext[w - 1];
		}
		return wayCost[w - 1];
	}

	/**
	 * Times under water come to the same by different sums: as long within {@link #SAME} of each other (the same
	 * way over and over was a new one each time, a hair longer), and over a dive within {@link #ROUNDING}. The
	 * search's own ticks are whole ones, rounded up a step.
	 */
	private static final double SAME = 1e-3, ROUNDING = 0.1;
	/** Costs that came to the same by adding the same steps up in another order. */
	private static final double SAME_COST = 1e-6;

	/**
	 * What's left from a block of the window's faces: the trip estimate, unless an earlier search saw past it. Then it's no
	 * way out, and comes after every one that is; with none of those here, by what that search had as left from it,
	 * which leads back to where there's one (see {@link Seen}).
	 */
	private double leftFrom(BlockPos pos) {
		double left = beyond.ticks(pos), had = seen == null ? Double.NaN : seen.leftFrom(pos.asLong());
		return Double.isNaN(had) ? left : had >= SEEN_PAST ? had : SEEN_PAST + Math.max(left, had);
	}

	/**
	 * An edge of the window with nothing to stand on or swim in there, nor to drop to: only a bridge goes out by it, and out there it's
	 * the trip estimate's level run. Such an edge comes after those it can stand at, as one seen past does. (A block or two laid from
	 * the shore, at the end of what it saw, was the best way out there was, at every stretch, and never one it could try and cross
	 * off with no blocks: it went up and down the edge of a ravine it could walk round, PP3.)
	 */
	private boolean inMidAir(int n) {
		int lx = n / nyz, ly = (n / nz) % ny, lz = n % nz;
		Least.Cell feet = cellKinds.get(cellKind((lx * cy + ly) * nz + lz));
		return feet.overNothing() && feet.landing != Least.Landing.WATER && (ly > 0 || feet.drop + 1 > speeds.maxDrop());
	}

	/** Goes on from the block in the queue with the cheapest way out from where the goal may hold. */
	private void settleNext() {
		int n = (int) (pop() & INDEX);
		if (face[n]) {
			// A face of the window come up at the least it could be: now what the trip estimate says.
			face[n] = false;
			at.set(minX + n / nyz, minY + (n / nz) % ny, minZ + n % nz);
			double d = Math.min(targetBeyond ? leftFrom(at) : INF, toOthers(at));
			if (inMidAir(n)) {
				d += SEEN_PAST;
			}
			if (!headOut(n)) {
				if (d < INF) {
					offer(n, d, mostUnder(n, 0));
				}
				if (waiting(n) != 0) {
					enqueue(n, wayCost[waiting(n) - 1]);
				}
				return;
			}
			if (d < dist[n]) {
				dist[n] = d;
			}
			if (dist[n] < INF) {
				state[n] = OPEN;
				enqueue(n, dist[n]);
			}
			return;
		}
		settled++;
		if (headOut(n)) {
			state[n] = SETTLED;
			expand(n, dist[n], INF);
			return;
		}
		int w = waiting(n);
		gone[n] = w;
		if (wayNext[w - 1] != 0) {
			enqueue(n, wayCost[wayNext[w - 1] - 1]);
		}
		expand(n, wayCost[w - 1], Math.min(wayUnder[w - 1], mostUnder(n, 0)));
	}

	/**
	 * Every block a step goes into {@code n} from, at what the step costs (going into n), with {@code here}
	 * left from n for a bot that has been under no more than {@code under} ticks there (any, with the head out).
	 */
	private void expand(int n, double here, double under) {
		double[] e = entries(n);
		double f = (kind[n] & FAVORED) != 0 ? favor : 1;
		boolean inWater = (kind[n] & IN_WATER) != 0;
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
					int marks = marks(b);
					boolean bOut = breath == INF || breathes(marks);
					if (bOut && state[b] == SETTLED) {
						continue;
					}
					double then = INF;
					if (under < INF) {
						then = under - leastUnderWater((marks & IN_WATER) != 0, inWater, dx, dy, dz);
						if (then < 0) {
							continue;
						}
					}
					int off = stance(marks);
					int h = (dx & 1) + (dz & 1);
					double c = (h == 1 && dy != 0 ? slope(e, off, dy, dy > 0 ? (bx * cy + by) * nz + bz : (x * cy + y) * nz + z) : e[step(off, h, dy)]) * f;
					if (c == INF) {
						continue;
					}
					// On the diagonal, past the two corners it cuts, at the height it sets off from (b's): by a
					// step that goes into n so too (see Moves#pastCorner).
					if (h == 2 && (into(e, off, dy) & past((x * ny + by) * nz + bz) & past((bx * ny + by) * nz + z)) == 0) {
						continue;
					}
					double nd = here + c;
					if (!bOut) {
						offer(b, nd, then);
					} else if (nd < dist[b]) {
						dist[b] = nd;
						state[b] = OPEN;
						enqueue(b, nd);
					}
				}
			}
		}
	}

	/**
	 * What it says a step from {@code a} into {@code b} next to it costs, as {@link #expand} has it (the previous
	 * route's share left out); NaN if either is out of the window. For the check of each step against it.
	 */
	double step(BlockPos a, BlockPos b) {
		int ax = a.getX() - minX, ay = a.getY() - minY, az = a.getZ() - minZ, bx = b.getX() - minX, by = b.getY() - minY, bz = b.getZ() - minZ;
		if (Math.min(Math.min(ax, ay), Math.min(az, Math.min(bx, Math.min(by, bz)))) < 0
				|| Math.max(ax, bx) >= nx || Math.max(ay, by) >= ny || Math.max(az, bz) >= nz) {
			return Double.NaN;
		}
		int from = index(ax, ay, az), into = index(bx, by, bz), dx = bx - ax, dy = by - ay, dz = bz - az;
		if (!goesInto(from, into, dx, dy, dz)) {
			return INF;
		}
		int off = stance(marks(from)), h = Math.abs(dx) + Math.abs(dz);
		return h == 1 && dy != 0 ? slope(entries(into), off, dy, dy > 0 ? (ax * cy + ay) * nz + az : (bx * cy + by) * nz + bz) : entries(into)[step(off, h, dy)];
	}

	/**
	 * What a step straight across and up or down one costs into a block of kind {@code e}: by the third block it goes by too, the one over
	 * the head in the lower of the two ({@code low}, by {@link #cell}; see Least.Way). The least of the moves that dig it and those
	 * that go without.
	 *
	 * <p>It's the world as it was, and a route may have dug that one before. Going up, on the way down into where it sets off:
	 * so it's only charged where that's a block it dug its way into. (Down one and up again through rock is never less than level on through
	 * it.) Not on the last step up, back and forth between two columns: the floor it'd come back to is where its head was.
	 */
	private double slope(double[] e, int off, int dy, int low) {
		Least.Cell third = cellKinds.get(cellKind(low + 2 * nz));
		if (!third.solid() || dy > 0 && !dugInto(cellKinds.get(cellKind(low)))) {
			return e[step(off, 1, dy)];
		}
		int at = third(off, dy);
		return Math.min(e[at] + Least.dig(third, (off & WET) != 0), e[at + 1]);
	}

	/** There's no being in it but by digging it out. */
	private static boolean dugInto(Least.Cell feet) {
		return feet.solid() && !feet.low;
	}

	/** Where a block's kind has what {@link #slope} goes by: with the third block dug for nothing, and after it, with that left where it is. */
	private static int third(int off, int dy) {
		return THIRD + (off * 2 + (dy > 0 ? 1 : 0)) * 2;
	}

	/** What block {@code i} is (see {@link #FAVORED} and on), read on first ask. */
	private int marks(int i) {
		if (kind[i] == 0) {
			entries(i);
		}
		return kind[i];
	}

	/** How it stands in a block of these marks, setting off from there (see Least.Stance). */
	private static int stance(int marks) {
		return ((marks & HEAD_WET) != 0 ? WET : 0) | ((marks & AT_BOTTOM) != 0 ? BOTTOM : 0);
	}

	/**
	 * Where a block's kind has what a step into it costs, standing so ({@code off}, see {@link #stance}) where it
	 * sets off, going {@code h} ways across (none, one, both) and {@code dy} up: see the class's doc.
	 */
	private static int step(int off, int h, int dy) {
		return (off * 3 + h) * 3 + dy + 1;
	}

	/** The moves that go into a block of kind {@code e} on the diagonal, standing so where it sets off, {@code dy} up: see Moves#diagonalInto. */
	private static int into(double[] e, int off, int dy) {
		return (int) e[INTO + off * 3 + dy + 1];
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
			int feetAt = (lx * cy + ly) * nz + lz, headAt = feetAt + nz;
			Least.Cell feet = cellKinds.get(cellKind(feetAt)), head = cellKinds.get(cellKind(headAt));
			double[] e = entries(cellKind(feetAt), cellKind(headAt));
			// What the block is once a route has been in it, as the search has it (see LocalPathfinder#airAfter, AfterRoute#dug):
			// a block dug where water comes in is water. A tunnel along the water's edge was a dry one to the
			// map, a breath at every block and a way on to dig, and the search's water (SWIM_LIMIT 4.2).
			boolean headFills = fills(headAt, head), feetFlood = feet.solid() && fills(feetAt, feet);
			boolean filling = head.open && headFills, headWet = e[HEAD_WATER] != 0 || head.solid() && headFills;
			boolean water = e[FEET_SWIMS] != 0 || feetFlood && (headWet || filling);
			k = ((int) e[KIND] + 1) << MARKS | (feet.low || feet.water || feetFlood ? 0 : AT_BOTTOM) | (filling ? FILLING : 0)
					| (water ? IN_WATER : 0) | (headWet ? HEAD_WET : 0)
					| (favored.test(BlockPos.asLong(minX + lx, minY + ly, minZ + lz)) ? FAVORED : 0);
			kind[i] = k;
			return e;
		}
		return kinds.get((k >> MARKS) - 1);
	}

	/**
	 * Water gets into the block at {@code i} of {@link #cell}, of kind {@code c}, by itself: open, into the
	 * pocket it is (see Air#waterComing), or once it's dug (see Air#floodsWhenDug). Asked of the world once a
	 * block, which is the feet's for a bot in it and the head's for one under it: twice, that was a quarter
	 * of the map's time.
	 */
	private boolean fills(int i, Least.Cell c) {
		if (c.water || c.solid() && c.dig == INF) {
			return false;
		}
		if ((cell[i] & FILLS_ASKED) == 0) {
			dugAt.set(minX + i / (cy * nz), minY + (i / nz) % cy, minZ + i % nz);
			boolean dry = dry(dugAt.getX(), dugAt.getY(), dugAt.getZ());
			boolean fills = (!dry || LocalPathfinder.CHECK_ESTIMATE)
					&& (c.open ? Air.waterComing(level, dugAt) : Air.floodsWhenDug(level, dugAt));
			if (dry && fills) {
				com.vale.helperbot.HelperBot.LOGGER.warn("HCHECK not dry: water gets into {}, and none was seen near", dugAt.toShortString());
			}
			cell[i] |= FILLS_ASKED | (fills ? FILLS : 0);
		}
		return (cell[i] & FILLS) != 0;
	}

	/**
	 * No water anywhere it could get into the block there from (see Air#floodsWhenDug): most of a window is so,
	 * and asking the world block by block was the most of what reading one took. False where that isn't all read.
	 */
	private boolean dry(int x, int y, int z) {
		return y + Air.FLOODS_FROM <= maxY + 2
				&& Math.max(floodTop(x, z), Math.max(Math.max(floodTop(x - 1, z), floodTop(x + 1, z)), Math.max(floodTop(x, z - 1), floodTop(x, z + 1)))) < y;
	}

	/** The highest in column (x, z) that may flood a block (see {@link #floodTops}); as high as can be if that isn't read. */
	private int floodTop(int x, int z) {
		int lx = x - minX + 1, lz = z - minZ + 1;
		if (lx < 0 || lz < 0 || lx >= nx + 2 || lz >= nz + 2) {
			return Integer.MAX_VALUE;
		}
		column(x, z);
		return floodTops[lx * (nz + 2) + lz];
	}

	/**
	 * What the moves said for each kind of feet and head, asked once a kind (a window has few: asking
	 * every move about every block was most of the time): what each step into it costs, by how it stands where
	 * it sets off (see {@link #step}), with nothing in the way in the third block some go by, and with something (see
	 * {@link #slope}); for each of those stances, which moves go in on the
	 * diagonal, down, level and up (see {@link #into});
	 * which go past it on the diagonal, as a corner (see {@link #past}); the head in water (1 or 0); and
	 * the kind's place in {@link #kinds}.
	 */
	private final Long2ObjectOpenHashMap<double[]> asked = new Long2ObjectOpenHashMap<>();

	private double[] entries(int feetKind, int headKind) {
		long pair = (long) feetKind << 32 | headKind;
		double[] e = asked.get(pair);
		if (e == null) {
			Least.Cell feet = cellKinds.get(feetKind), head = cellKinds.get(headKind);
			e = new double[ENTRIES];
			for (int k = 0; k < STANCES; k++) {
				Least.Stance off = new Least.Stance((k & WET) != 0, (k & BOTTOM) != 0);
				for (int dy = -1; dy <= 1; dy++) {
					e[INTO + k * 3 + dy + 1] = Moves.diagonalInto(Least.Way.of(2, dy), feet, head, off, speeds);
					for (int h = 0; h <= 2; h++) {
						double c = Moves.least(Least.Way.of(h, dy), feet, head, off, speeds);
						// On the diagonal only where some move goes in so (and past the corners too: see #expand).
						e[step(k, h, dy)] = h == 2 && into(e, k, dy) == 0 ? INF : h == 2 && dy == 0 ? c * ROOT2 : c;
					}
					if (dy != 0) {
						e[third(k, dy)] = Moves.least(Least.Way.of(1, dy), feet, head, FREE, off, speeds);
						e[third(k, dy) + 1] = Moves.least(Least.Way.of(1, dy), feet, head, SHUT, off, speeds);
					}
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
			return (k >> FILLS_BITS) - 1;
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
			copy.underWater = feetCell.underWater;
			copy.low = feetCell.low;
			copy.floor = feetCell.floor;
			id = cellKinds.size();
			cellKinds.add(copy);
			cellIds.put(key, id);
		}
		cell[i] = id + 1 << FILLS_BITS;
		return id;
	}

	/**
	 * All a move is told of a block, in one number: what digging it costs (but for the last bits of it),
	 * whether it's open, water, of the sea, under water, stood in and how high (by a sixteenth of a block, as the game's
	 * blocks are), and the fall under it (deeper than any drop it may take is all the same).
	 */
	private long kind(Least.Cell c) {
		long drop = Math.min(c.drop, speeds.maxDrop() + 1);
		return (Double.doubleToLongBits(c.dig) & ~0xFFFFL) | (c.open ? 1 : 0) | (c.water ? 2 : 0) | (c.sea ? 4 : 0)
				| (long) c.landing.ordinal() << 3 | (c.underWater ? 32 : 0) | (c.low ? 64 : 0) | (Double.isNaN(c.floor) ? 16L : (long) (c.floor * 16)) << 7 | drop << 12;
	}

	/**
	 * Per column (x, z) of the window, from its bottom up: for each height, how many open cells are under
	 * it (not counting itself), and what's under those (see Least.Cell#drop). Worked out once a column,
	 * the open cells under the window's bottom with it (see {@link #bottom}).
	 */
	private int[][] falls;
	/** Per column, as {@link #falls}: each height's block state, read once for the fall and for what the block is (see {@link #describe}). */
	private BlockState[][] states;
	/** Per column, as {@link #falls}: the highest block that may flood one beside or under it (see Air#mayFlood), or isn't known. */
	private int[] floodTops;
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
	 * The lowest block to read in a column: the first under the window that's not open, or where what's known of the world ends.
	 * (Read from the window's bottom up, what's under its lowest row wasn't known, and so may have been a floor: a cave the bottom
	 * cut had a level way across through the air, at a walk, the cheapest there is, and a hungry dive went through a million cells
	 * for it, RG12.)
	 */
	private int bottom(int x, int z) {
		int y = minY - 1;
		while (y >= level.getMinY() && Worlds.loaded(level, at.set(x, y, z)) && passable(level.getBlockState(at), null)) {
			y--;
		}
		return y;
	}

	/** As good as no floor: further down than it may drop (see Least.Cell#drop). */
	private int noFloor() {
		return speeds.maxDrop() + 1;
	}

	/**
	 * Column (x, z), x and z in the window or the layer round it, read once from its {@link #bottom} to two
	 * over the window's top: each height's fall (see {@link #falls}) and what's there. Once, as what's under a block
	 * and what it is were each asked of the world two or three times (a sixth of the map's time).
	 */
	private int[] column(int x, int z) {
		if (falls == null) {
			falls = new int[(nx + 2) * (nz + 2)][];
			states = new BlockState[(nx + 2) * (nz + 2)][];
			floodTops = new int[(nx + 2) * (nz + 2)];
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
		int depth = 0, floodTop = Integer.MIN_VALUE;
		Least.Landing under = Least.Landing.UNKNOWN;
		BlockState last = null;
		int from = bottom(x, z);
		if (from < minY - 1 && (from < level.getMinY() || !Worlds.loaded(level, at.set(x, from, z)))) {
			// Open as far down as is known, or as there is a world: nothing to land on that a search in this window gets to. (Taken for
			// water, may be, it stood on the edge of the void for a jump, with a way round next to it, PP7.)
			depth = noFloor();
			under = Least.Landing.HARD;
			from = minY;
		}
		for (int yy = from; yy <= top; yy++) {
			int i = (yy - minY) * 3;
			if (i >= 0) {
				column[i] = depth;
				column[i + 1] = under.ordinal();
			}
			at.set(x, yy, z);
			int what;
			BlockState s = null;
			if (!Worlds.loaded(level, at) || (s = level.getBlockState(at)).is(Blocks.VOID_AIR)) {
				what = NOTHING;
				depth = 0;
				under = Least.Landing.UNKNOWN;
			} else if (BlockTable.water(s)) {
				boolean empty = BlockTable.empty(s, level, at);
				what = empty && !BlockTable.dangerous(s) ? OPEN_WATER : WATER;
				depth = 0;
				// (A slab or stairs in the water is stood on, and a fall onto it is into water.)
				under = empty ? Least.Landing.WATER : Least.Landing.UNKNOWN;
			} else if (passable(s, last)) {
				what = PASSABLE;
				depth++;
			} else {
				what = BLOCK;
				// (What the search won't stand on is no floor here either. Lava was: a lake of it, a plain to walk across, TE26, TE27.)
				depth = Foothold.ground(s) ? 0 : noFloor();
				under = Least.Landing.HARD;
			}
			if (i >= 0) {
				column[i + 2] = what;
				seen[yy - minY] = s;
			}
			if (s == null || Air.mayFlood(s)) {
				floodTop = yy;
			}
			last = what == NOTHING ? null : s;
		}
		if (inTable) {
			falls[lx * (nz + 2) + lz] = column;
			states[lx * (nz + 2) + lz] = seen;
			floodTops[lx * (nz + 2) + lz] = floodTop;
		}
		return column;
	}

	/**
	 * Foothold#isPassable of the block {@link #at}, its state {@code s}, loaded, with the block
	 * under it {@code under} if that's known (loaded, read just before), else read.
	 */
	private boolean passable(BlockState s, BlockState under) {
		if (!BlockTable.empty(s, level, at)) {
			return false;
		}
		below.set(at.getX(), at.getY() - 1, at.getZ());
		return Foothold.passable(s, level, at, under != null ? under : level.getBlockState(below), below);
	}

	/** The block there, as the moves see it (see Least.Cell): open, water to swim, or a block and what digging it costs. */
	private void describe(int x, int y, int z, Least.Cell c) {
		c.open = false;
		c.water = false;
		c.dig = INF;
		c.sea = false;
		c.underWater = false;
		c.low = false;
		c.floor = Double.NaN;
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
			if (h > 0 && falls[lx * (nz + 2) + lz][(h - 1) * 3 + 2] == BLOCK) {
				BlockState under = states[lx * (nz + 2) + lz][h - 1];
				below.set(x, y - 1, z);
				if (BlockTable.top(under, level, below) == 1 && !(under.getBlock() instanceof net.minecraft.world.level.block.StairBlock)) {
					c.floor = 0;
				}
			}
			return;
		}
		BlockState state = states[lx * (nz + 2) + lz][h];
		at.set(x, y, z);
		c.sea = com.vale.helperbot.guard.Guard.ofTheSea(state);
		c.dig = dig(level, at, state, inventory, mode, digs);
		double floor = floorIn(state);
		c.low = !Double.isNaN(floor);
		c.floor = floor * 16 == Math.rint(floor * 16) ? floor : Double.NaN;
		int over = y <= maxY + 1 ? falls[lx * (nz + 2) + lz][(h + 1) * 3 + 2] : NOTHING;
		c.underWater = over == WATER || over == OPEN_WATER;
	}

	/** How high the feet stand in the cell {@link #at}, its state {@code s} not open to walk: on a low block in it, or on a fence under it (as Foothold#floorHeight has it); NaN: they can't. */
	private double floorIn(BlockState s) {
		if (!BlockTable.empty(s, level, at)) {
			return Foothold.low(s, level, at) ? BlockTable.top(s, level, at) : Double.NaN;
		}
		below.set(at.getX(), at.getY() - 1, at.getZ());
		double under = BlockTable.top(level.getBlockState(below), level, below);
		return BlockTable.clean(s) && under > 1 + 1e-6 ? under - 1 : Double.NaN;
	}

	/**
	 * A block as the moves see it (see Least.Cell): open, water to swim, or a block and what digging it
	 * costs as the search prices it (its time with the best tool, the mode's reluctance, the tool's wear).
	 * For the cost map and the trip estimate alike. The fall under it, and water over it, are the caller's.
	 */
	static void read(BlockGetter level, BlockPos at, BlockState state, Inventory inventory, Mode mode,
					 IdentityHashMap<BlockState, Double> digs, Least.Cell c) {
		c.open = false;
		c.water = false;
		c.dig = INF;
		c.sea = false;
		if (BlockTable.water(level, at)) {
			if (Foothold.isOpenWater(level, at)) {
				c.water = true;
				c.dig = 0;
				return;
			}
		} else if (Foothold.isPassable(level, at)) {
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
				int ticks = BreakTimes.ticks(inventory, level, at, state);
				// The wear as the search charges it for every block it digs (see Doings):
				// with it left out, a block of rock was 12% under in the cost map (iron pickaxe, TE2).
				cost = ticks == Integer.MAX_VALUE ? INF
						: ticks * mode.digCostFactor + BreakTimes.wearCost(inventory, state);
			}
			digs.put(state, cost);
			known = cost;
		}
		return known;
	}

	/**
	 * Per block across, the least any move says, over every kind of block there is to go into: open or
	 * water, under open or water, the head under or not. A block to dig only adds to what going into it
	 * costs, so those can only be dearer.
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
			least = Math.min(least, com.vale.helperbot.path.moves.Moves.least(Least.Way.ACROSS, feet, head, Least.Stance.of((kind & 4) != 0), v));
		}
		return least == INF ? 0 : least;
	}

	/**
	 * In the queue at {@code d} and the least left from the bot to there (see the class's doc); the index in
	 * the low bits. A block already in it moves up if this is less, and stays as it is if not: what it's in
	 * at then is a face's least (see {@link #settleNext}), which comes up first, and the way found is still there.
	 */
	private void enqueue(int i, double d) {
		long entry = Double.doubleToLongBits(d + steer(i)) & ~INDEX | i;
		int s = slot[i] - 1;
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
		slot[(int) (entry & INDEX)] = s;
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
