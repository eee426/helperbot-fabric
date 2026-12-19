package com.vale.helperbot.path;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.world.level.BlockGetter;
import com.vale.helperbot.guard.Guard;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;

/**
 * How long from a spot under water until the head is out, swimming. With nothing but a ceiling there
 * is no way up, and that's what the planner goes by: it doesn't go where only digging would get it
 * out. (That's the breathing layer's last resort, for what plans can't foresee.)
 *
 * <p>One answer for every shape of way: a shortest-time field over a box of cells (a tile of 16 by 16
 * columns and 16 layers, and 12 more each way, so ways out just past its edges count too), spread out
 * from every place the head is out at once, through every cell the bot fits in: across, up and down,
 * and across with a block up or down (a stairway dug at a slant). Above the box only the column
 * straight up is looked at. Each cell keeps its time and which way it goes on: the way out from
 * anywhere in the box is known once the box is, and asking about any number of cells is cheap (the
 * planner does).
 *
 * <p>It used to be two: a field for each layer (across, then straight up), and when that found no way,
 * a search out from the cell, a block at a time, stopped at 512 cells. Searched out to its end and
 * finding nothing, it marked the nearer half "no way" for the cells after it (under wide ice each cell
 * went through 512, ten times the time); from one layer down in a flooded cave it stopped short of a
 * way out six blocks off, and marked the bot's own cell, 34 ticks from air by its own layer, no way:
 * not one step was let through, and it sat there (WB7, WB8).
 *
 * <p>Sprinting is as far as the food goes, from where it starts: the field's way out is followed
 * block by block from the cell asked about, sprinted while the food lasts and plain after (see
 * {@link #along}). The way itself is chosen by the speeds it starts with: a way that would be quicker
 * once the food runs out half way isn't looked for (it never gets a way shorter than it is).
 */
public sealed class Escape permits EscapeAfter {
	/** Columns per tile side and layers per section, and how far past their edges a box looks. */
	private static final int TILE = 16, MARGIN = 12;
	private static final int SIZE = TILE + 2 * MARGIN;
	private static final int LAYER = SIZE * SIZE;
	/** Give up looking straight up above a box after this many blocks (deeper than any ocean). */
	private static final int MAX_UP = 64;
	/** How far from a cell an estimate may look: sideways, up (the box, then straight up) and down. */
	public static final int REACH_SIDEWAYS = TILE + MARGIN, REACH_UP = TILE + MARGIN + MAX_UP + 2, REACH_DOWN = TILE + MARGIN;
	/** The fastest it swims any way, blocks a tick: a time is at least so many blocks of way (see {@link #along}). */
	static final double TOP_SPEED = GameFacts.UNDER_WATER_TOP_SPEED;

	/**
	 * The moves through the field, each next to its opposite (m ^ 1): across, up, down, and across
	 * with a block up or down: those past the two corners they cut, as the swim itself (see SwimMove).
	 * Without that it went through the edge of a rock: a way back from round one was said 3 ticks short.
	 */
	static final int[] DX = {1, -1, 0, 0, 1, -1, 1, -1, 0, 0, 0, 0, 0, 0};
	static final int[] DY = {0, 0, 0, 0, 1, -1, -1, 1, 1, -1, -1, 1, 1, -1};
	static final int[] DZ = {0, 0, 1, -1, 0, 0, 0, 0, 1, -1, 1, -1, 0, 0};
	/** The moves across with a block up or down, from here on. */
	static final int SLANTED = 4;
	/** {@link Box#next} of a cell the head is out of, or that goes straight up out of the box. */
	static final byte OUT = -1;

	final BlockGetter level;
	private final Inventory inventory;
	/** How far it can sprint-swim on its food (see Air#sprintBlocks). */
	final double sprintBlocks;
	private final Long2DoubleOpenHashMap memo = new Long2DoubleOpenHashMap();
	/** Per tile and section: the field (see {@link #box}). */
	private final Long2ObjectOpenHashMap<Box> boxes = new Long2ObjectOpenHashMap<>();
	/** Boxes kept from earlier asks on the live world, or null (see {@link Kept}). */
	private final Kept kept;

	/** See {@link #fromAbove}. */
	private boolean fromAbove;

	/** One box's field: per cell the ticks to air and the move it goes on by ({@link #OUT} at the end); whether the bot fits in, and its head's in water. */
	private record Box(int x0, int y0, int z0, float[] ticks, byte[] next, boolean[] fits, boolean[] wetHead) {
		int index(int x, int y, int z) {
			return ((y - y0) * SIZE + (x - x0)) * SIZE + (z - z0);
		}
	}

	public Escape(BlockGetter level, Inventory inventory, Air.Profile air) {
		this(level, inventory, air, null);
	}

	/** Using and adding to the boxes {@code kept} from before (on the live world: see {@link Kept}). */
	public Escape(BlockGetter level, Inventory inventory, Air.Profile air, Kept kept) {
		this.level = level;
		this.inventory = inventory;
		this.sprintBlocks = air.sprintBlocks();
		this.kept = kept;
		memo.defaultReturnValue(Double.NaN);
	}

	/** For the same bot as {@code before}, in another world (see {@link EscapeAfter}). */
	Escape(BlockGetter level, Escape before) {
		this.level = level;
		this.inventory = before.inventory;
		this.sprintBlocks = before.sprintBlocks;
		this.kept = null;
		memo.defaultReturnValue(Double.NaN);
	}

	/**
	 * Boxes kept from one ask to the next, for one asker on the live world, each with the count of
	 * block changes it was made at (see BlockChanges): one changed since, and it's made again. The
	 * breathing layer asks every tick under water, and it used to make the box it's in every time,
	 * some 27 ms a tick; across a box takes it seconds. Only the last few are kept.
	 */
	public static final class Kept {
		/** A box made at this count of changes (see BlockChanges), sprinting or not (the way out is chosen by the speeds it starts with). */
		private record Made(Box box, long version) {
		}
		private record Key(long tile, boolean sprinting) {
		}
		private final java.util.LinkedHashMap<Key, Made> boxes = new java.util.LinkedHashMap<>(32, 0.75f, true);

		private synchronized Box get(Key key, long version) {
			Made m = boxes.get(key);
			return m != null && m.version == version ? m.box : null;
		}

		private synchronized void put(Key key, long version, Box box) {
			boxes.put(key, new Made(box, version));
			if (boxes.size() > Budgets.Escape.MOST) {
				boxes.remove(boxes.keySet().iterator().next());
			}
		}
	}

	/**
	 * For judging a job from outside the water: a one-block ceiling (ice on a pond) it would dig on
	 * the way in, standing on top, at the plain speed, and then it's open on the way out.
	 */
	public Escape fromAbove() {
		fromAbove = true;
		return this;
	}

	/** Ticks to get the head into air with feet starting in {@code feet}; 0 if it already is, infinity if stuck. */
	public double ticks(BlockPos feet) {
		long key = feet.asLong();
		double cached = memo.get(key);
		if (!Double.isNaN(cached)) {
			return cached;
		}
		double best = 0;
		if (!air(feet.above())) {
			// From here, or a block across first (here may be too tight to swim in).
			best = along(feet, sprintBlocks);
			for (Direction dir : Direction.Plane.HORIZONTAL) {
				BlockPos n = feet.relative(dir);
				boolean sprint = sprintBlocks >= 1 && LocalPathfinder.isWater(level, feet.above()) && LocalPathfinder.isWater(level, n.above());
				best = Math.min(best, Air.swimTicks(1, 0, 0, sprint) + along(n, sprintBlocks - 1));
			}
		}
		memo.put(key, best);
		return best;
	}

	/**
	 * Ticks out from {@code cell} by its field's way, sprinting the first {@code sprint} blocks of it
	 * (where it may: see {@link #sprints}) and plain after. With the food for the whole way, as most
	 * often, that's the field's own time (a way is no more blocks than its time at the top speed);
	 * else the way is gone along, block by block.
	 */
	double along(BlockPos cell, double sprint) {
		Box b = box(cell);
		int i = b.index(cell.getX(), cell.getY(), cell.getZ());
		double t = b.ticks[i];
		if (Double.isInfinite(t) || sprintBlocks <= 0 || sprint >= t * TOP_SPEED) {
			return t;
		}
		int x = cell.getX(), y = cell.getY(), z = cell.getZ();
		double total = 0;
		while (b.next[i] != OUT) {
			int m = b.next[i];
			int nx = x + DX[m], ny = y + DY[m], nz = z + DZ[m];
			int j = b.index(nx, ny, nz);
			double blocks = Math.sqrt(DX[m] * DX[m] + DY[m] * DY[m] + DZ[m] * DZ[m]);
			total += Air.swimTicks(Math.abs(DX[m]) + Math.abs(DZ[m]), Math.abs(DY[m]), 0, sprint >= blocks && b.wetHead[i] && b.wetHead[j]);
			sprint -= blocks;
			x = nx;
			y = ny;
			z = nz;
			i = j;
		}
		return b.ticks[i] == 0 ? total : total + up(new BlockPos(x, y, z), Math.max(0, sprint));
	}

	/** Ticks out from {@code cell} by its field, the food lasting. */
	final float field(BlockPos cell) {
		Box b = box(cell);
		return b.ticks[b.index(cell.getX(), cell.getY(), cell.getZ())];
	}

	/** Is the way its field has out from {@code cell} still one in {@code world}, with what a route has changed? */
	final boolean stillOut(BlockPos cell, AfterRoute world) {
		Box b = box(cell);
		int x = cell.getX(), y = cell.getY(), z = cell.getZ();
		while (true) {
			BlockPos p = new BlockPos(x, y, z);
			if (world.changedNear(p, 0, 1) && !(LocalPathfinder.isOpenWater(world, p) || LocalPathfinder.isPassable(world, p))
					|| world.changedNear(p.above(), 1, 0) && !(LocalPathfinder.isOpenWater(world, p.above()) || LocalPathfinder.isPassable(world, p.above()))) {
				return false;
			}
			int i = b.index(x, y, z), m = b.next[i];
			if (m == OUT) {
				// Out there, or straight up from there (see #up).
				return b.ticks[i] == 0 ? Air.breathable(world, p) : !world.changedNear(p, 0, MAX_UP + 2);
			}
			x += DX[m];
			y += DY[m];
			z += DZ[m];
		}
	}

	/** May the move between these two cells be sprinted: the head under water at both ends, and food. */
	private boolean sprints(Box b, int from, int to) {
		return sprintBlocks > 0 && b.wetHead[from] && b.wetHead[to];
	}

	/** The field of the box {@code cell} is in (see the class comment), made the first time it's asked for. */
	private Box box(BlockPos cell) {
		int tx = Math.floorDiv(cell.getX(), TILE), sy = Math.floorDiv(cell.getY(), TILE), tz = Math.floorDiv(cell.getZ(), TILE);
		long key = BlockPos.asLong(tx, sy, tz);
		if (last != null && key == lastKey) {
			return last;
		}
		Box b = boxes.get(key);
		if (b == null) {
			int x0 = tx * TILE - MARGIN, y0 = sy * TILE - MARGIN, z0 = tz * TILE - MARGIN;
			b = kept != null && !fromAbove ? keptBox(key, x0, y0, z0) : build(x0, y0, z0);
			boxes.put(key, b);
		}
		lastKey = key;
		last = b;
		return b;
	}

	/** The box asked of last: most often the next one's too. */
	private long lastKey;
	private Box last;

	/** Does the bot fit in {@code cell}, feet and head, as this table's world has it? */
	final boolean fitsThere(BlockPos cell) {
		Box b = box(cell);
		return b.fits[b.index(cell.getX(), cell.getY(), cell.getZ())];
	}

	/**
	 * Ticks between two cells under water by the straightest of the table's moves, the food lasting: across and
	 * up or down at once, and what's left of either after that or before it. Infinite with something in the
	 * way of both (another as short may be free: it's not looked for).
	 */
	final double straight(BlockPos from, BlockPos to) {
		return Math.min(straight(from, to, true), straight(from, to, false));
	}

	private double straight(BlockPos from, BlockPos to, boolean slantFirst) {
		int x = from.getX(), y = from.getY(), z = from.getZ();
		BlockPos was = from;
		double t = 0;
		while (true) {
			int across = Math.abs(to.getX() - x) + Math.abs(to.getZ() - z), up = Math.abs(to.getY() - y);
			if (across + up == 0) {
				return t;
			}
			boolean goAcross = across > 0 && (slantFirst || across >= up), goUp = up > 0 && (slantFirst || up >= across);
			if (goAcross) {
				int dx = Integer.signum(to.getX() - x);
				x += dx;
				z += dx != 0 ? 0 : Integer.signum(to.getZ() - z);
			}
			if (goUp) {
				y += Integer.signum(to.getY() - y);
			}
			BlockPos now = new BlockPos(x, y, z);
			if (!fitsThere(now) || goAcross && goUp && !(fitsThere(new BlockPos(x, was.getY(), z)) && fitsThere(new BlockPos(was.getX(), y, was.getZ())))) {
				return Double.POSITIVE_INFINITY;
			}
			was = now;
			t += Air.swimTicks(goAcross ? 1 : 0, goUp ? 1 : 0, 0, sprintBlocks > 0);
		}
	}

	/** {@link #known}: the bot fits in there; its head's in water there. */
	static final int FITS = 1, WET_HEAD = 2;

	/** What this table has of {@code cell} without making a box for it: {@link #FITS}, {@link #WET_HEAD}, or -1 if it has none there. */
	final int known(BlockPos cell) {
		long key = BlockPos.asLong(Math.floorDiv(cell.getX(), TILE), Math.floorDiv(cell.getY(), TILE), Math.floorDiv(cell.getZ(), TILE));
		Box b = last != null && key == lastKey ? last : boxes.get(key);
		if (b == null) {
			return -1;
		}
		lastKey = key;
		last = b;
		int i = b.index(cell.getX(), cell.getY(), cell.getZ());
		return (b.fits[i] ? FITS : 0) | (b.wetHead[i] ? WET_HEAD : 0);
	}

	/**
	 * The box from {@link #kept} if it was made from the same blocks (the same count of changes, see
	 * BlockChanges), on the live world or a copy of it alike, else made and kept. Not judged
	 * {@link #fromAbove}: what it would dig depends on the tools in hand.
	 */
	private Box keptBox(long tile, int x0, int y0, int z0) {
		// Every cell building it reads: the box, the pocket height over it, and the columns straight up.
		int x1 = x0 + SIZE - 1, y1 = y0 + SIZE + 2 + Air.POCKET_HEIGHT + MAX_UP, z1 = z0 + SIZE - 1;
		long version = level instanceof Snapshot copy ? copy.version(x0, y0, z0, x1, y1, z1)
				: level instanceof net.minecraft.world.level.Level live ? BlockChanges.version(live, x0, y0, z0, x1, y1, z1) : -1;
		if (version < 0) {
			return build(x0, y0, z0);
		}
		Kept.Key key = new Kept.Key(tile, sprintBlocks > 0);
		Box b = kept.get(key, version);
		if (b == null) {
			b = build(x0, y0, z0);
			kept.put(key, version, b);
		}
		return b;
	}

	/**
	 * Dijkstra over the cells the bot fits in, out from where the head is out, and from the top
	 * layer's columns straight up (and, judged {@link #fromAbove}, from under a lid it would dig).
	 */
	private Box build(int x0, int y0, int z0) {
		int height = SIZE;
		// What each cell is, read once: up to two layers over the top (fitting in the top layer, a lid
		// over the one below it) and the pocket height above that (see #airAt).
		int layers = height + 2 + Air.POCKET_HEIGHT;
		boolean[] open = new boolean[layers * LAYER], water = new boolean[layers * LAYER], passable = new boolean[layers * LAYER];
		BlockPos.MutableBlockPos c = new BlockPos.MutableBlockPos();
		for (int y = 0; y < layers; y++) {
			for (int x = 0; x < SIZE; x++) {
				for (int z = 0; z < SIZE; z++) {
					int i = (y * SIZE + x) * SIZE + z;
					c.set(x0 + x, y0 + y, z0 + z);
					water[i] = LocalPathfinder.isWater(level, c);
					passable[i] = LocalPathfinder.isPassable(level, c);
					open[i] = passable[i] || water[i] && LocalPathfinder.isOpenWater(level, c);
				}
			}
		}
		int n = height * LAYER;
		float[] ticks = new float[n];
		Arrays.fill(ticks, Float.POSITIVE_INFINITY);
		byte[] next = new byte[n];
		boolean[] fits = new boolean[n];
		boolean[] wetHead = new boolean[n];
		Box b = new Box(x0, y0, z0, ticks, next, fits, wetHead);
		LongHeapPriorityQueue queue = new LongHeapPriorityQueue();
		for (int i = 0; i < n; i++) {
			wetHead[i] = water[i + LAYER]; // (whether it fits or not: a route may dig the cell out)
			if (!open[i] || !open[i + LAYER]) {
				continue;
			}
			fits[i] = true;
			int y = i / LAYER;
			double t;
			if (airAt(i + LAYER, water, passable)) {
				t = 0;
			} else if (y == height - 1 || (fromAbove && !open[i + 2 * LAYER])) {
				int x = i / SIZE % SIZE, z = i % SIZE;
				t = up(new BlockPos(x0 + x, y0 + y, z0 + z), sprintBlocks);
			} else {
				continue;
			}
			if (t < Double.POSITIVE_INFINITY) {
				ticks[i] = (float) t;
				next[i] = OUT;
				queue.enqueue(entry(ticks[i], i));
			}
		}
		while (!queue.isEmpty()) {
			long e = queue.dequeueLong();
			int u = (int) e;
			float tu = Float.intBitsToFloat((int) (e >>> 32));
			if (tu > ticks[u]) {
				continue;
			}
			int uy = u / LAYER, ux = u / SIZE % SIZE, uz = u % SIZE;
			for (int m = 0; m < DX.length; m++) {
				int vx = ux + DX[m], vy = uy + DY[m], vz = uz + DZ[m];
				if (vx < 0 || vx >= SIZE || vy < 0 || vy >= height || vz < 0 || vz >= SIZE) {
					continue;
				}
				int v = (vy * SIZE + vx) * SIZE + vz;
				if (!fits[v] || DY[m] != 0 && m >= SLANTED && !(open[(uy * SIZE + vx) * SIZE + vz] && open[(vy * SIZE + ux) * SIZE + uz])) {
					continue;
				}
				// From v back to u: the opposite move, as long either way.
				float tv = (float) (tu + Air.swimTicks(Math.abs(DX[m]) + Math.abs(DZ[m]), Math.abs(DY[m]), 0, sprints(b, v, u)));
				if (tv < ticks[v]) {
					ticks[v] = tv;
					next[v] = (byte) (m ^ 1);
					queue.enqueue(entry(tv, v));
				}
			}
		}
		return b;
	}

	/**
	 * {@link #air} of an open cell from what {@link #build} read: not water, and no water coming down
	 * on it through open cells (Air#waterComing).
	 */
	private static boolean airAt(int i, boolean[] water, boolean[] passable) {
		if (water[i]) {
			return false;
		}
		for (int k = 1, p = i + LAYER; k <= Air.POCKET_HEIGHT; k++, p += LAYER) {
			if (water[p]) {
				return false;
			}
			if (!passable[p]) {
				return true;
			}
		}
		return true;
	}

	/** A queue entry: the time (non-negative, so its bits sort as it does) over the cell. */
	private static long entry(float t, int i) {
		return ((long) Float.floatToIntBits(t) << 32) | i;
	}

	/**
	 * Straight up from {@code feet}, sprinting the first {@code sprint} blocks where it may: all open
	 * water, but for a lid judged {@link #fromAbove}.
	 */
	private double up(BlockPos feet, double sprint) {
		double t = 0;
		BlockPos head = feet.above();
		double result = Double.POSITIVE_INFINITY;
		for (int i = 0; i < MAX_UP; i++) {
			if (air(head)) {
				result = t;
				break;
			}
			BlockPos next = head.above();
			boolean sprinting = i + 1 <= sprint && LocalPathfinder.isWater(level, head) && LocalPathfinder.isWater(level, next);
			if (!open(next)) {
				int dig = fromAbove && LocalPathfinder.isPassable(level, next.above()) ? digTicks(next) : -1;
				if (dig < 0) {
					break;
				}
				t += dig;
				sprinting = false;
			}
			// Like the swim itself (see Air#submerged): the last block, head coming out, isn't sprinted.
			t += Air.swimTicks(0, 1, 0, sprinting);
			head = next;
		}
		return result;
	}

	/**
	 * The head can breathe here: what counts as air for the way up to it is what counts as air at the
	 * end of it (see Air#breathable). Not a pocket with water over it, about to be filled: this once
	 * took such a pocket for air where the search for air didn't, and said "up in a few seconds" of a
	 * way that wasn't there.
	 */
	private boolean air(BlockPos pos) {
		return !wet(pos) && !Air.waterComing(level, pos);
	}

	/** Under water now, or would be once dug out (water next to it pours in). */
	private boolean wet(BlockPos pos) {
		if (LocalPathfinder.isWater(level, pos)) {
			return true;
		}
		return !LocalPathfinder.isPassable(level, pos) && Air.floodsWhenDug(level, pos);
	}

	final boolean open(BlockPos pos) {
		return LocalPathfinder.isOpenWater(level, pos) || LocalPathfinder.isPassable(level, pos);
	}

	/** Ticks to dig this cell with the best tool (no penalties), or -1 if it can't or mustn't. */
	private int digTicks(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (!Worlds.loaded(level, pos) || !Guard.canBreak(level, pos, state) || Guard.isDangerous(state)) {
			return -1;
		}
		int ticks = BreakTimes.estimateTicks(inventory, level, pos, state);
		return ticks == Integer.MAX_VALUE ? -1 : ticks;
	}
}
