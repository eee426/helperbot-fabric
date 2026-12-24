package com.vale.helperbot.path;

import com.vale.helperbot.path.moves.Stroke;
import com.vale.helperbot.rules.Budgets;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToDoubleFunction;

/**
 * The time up to air from under water, for {@link Escape}: one field for all the water there is, spread out from
 * where it meets air by the swim's own moves (see {@link Stroke}), and only as far as it's been asked about. Each
 * cell keeps its time and the stroke it goes on by, so the way out is there to follow.
 * <p>
 * Asked about a cell, it takes in the sections of 16 cubed joined to the cell's own by open cells, those within
 * {@link #STEP} blocks first and as many further each time, till no way out can be sooner than the one it has:
 * one of so many ticks is so many blocks at the most. {@link #most} ends it: nobody goes where the way up is
 * longer than a full breath is good for.
 * <p>
 * It was a box for each section, 12 blocks past its edges and no further. An air hole 20 blocks along a
 * flooded cave was in the box or out of it by where the grid fell: of eight places for the same hole three said
 * there was no air (AF1-AF8). The boxes lay over each other too, and what one had worked out the next did again.
 * <p>
 * For one thread at a time.
 */
final class AirField {
	/** What a block is to a swimmer: it can be in it (see LocalPathfinder#canBeIn), it's water, it's open and dry (LocalPathfinder#isPassable). */
	static final byte OPEN = 1, WATER = 2, PASSABLE = 4;
	/** {@link #next} where the head's out, or it goes straight up through a lid from there. */
	static final byte OUT = -1;
	private static final int SIDE = 16, CELLS = SIDE * SIDE * SIDE;
	/** How much further it looks at a time, blocks. */
	private static final int STEP = 8;

	/** What's known of a section. */
	private static final class Section {
		final int id, x, y, z;
		/** Its count of changes when it was read (see BlockChanges); -1 if nobody counts them. */
		long version;
		boolean loaded;
		Blocks blocks;
		/** Ticks out and the stroke on, per cell; null till there's a way out of any. Not the last word but for {@link #settled} ones. */
		float[] ticks;
		byte[] next;
		/** Cells whose time is final; cells some {@link #shut} has gone through. */
		final long[] settled = new long[CELLS / 64], floodedThrough = new long[CELLS / 64];
		/** Its water next to air is in the queue. */
		boolean seeded;
		/** Per face (see {@link #FACES}): the section past it, whether it's been looked at, whether there's a way through. */
		final Section[] past = new Section[6];
		int looked, joined;
		/** The last {@link #takeIn} that came by. */
		int mark;

		Section(int id, int x, int y, int z) {
			this.id = id;
			this.x = x;
			this.y = y;
			this.z = z;
		}

		byte kind(int i) {
			return blocks.kind[i];
		}
	}

	/**
	 * What the blocks of a section are (see {@link #OPEN}).
	 *
	 * @param open some cell the bot can be in
	 * @param air  per row along z (y, x) the open cells without water, a bit each; null if there are none
	 */
	private record Blocks(long version, byte[] kind, boolean open, short[] air) {
		static final Blocks NOTHING = new Blocks(-1, new byte[CELLS], false, null);
	}

	/**
	 * The blocks as read, kept as long as none in their section changes: reading them is most of the work, and a
	 * search under way has often read what the breathing layer comes to ask about. For any thread.
	 */
	static final class Read {
		private record Key(ResourceKey<Level> dimension, long section) {
		}

		private final ConcurrentHashMap<Key, Blocks> sections = new ConcurrentHashMap<>();
	}

	private BlockGetter level;
	private final ResourceKey<Level> dimension;
	private final Read read;
	private final boolean sprints;
	private final double most;
	/** Straight up through a lid it would dig, from a cell under one (see Escape#fromAbove); null if it wouldn't. */
	private final ToDoubleFunction<BlockPos> lid;
	private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
	private final ArrayList<Section> byId = new ArrayList<>();
	/** Cells whose neighbours are still to be gone through: the time over the section and the cell (see {@link #put}). */
	private final LongHeapPriorityQueue queue = new LongHeapPriorityQueue();
	private Section last;
	private int marks;

	/**
	 * @param read what has been read before, to go by and add to
	 * @param most the longest way up that's of any use, ticks (see Air#mostUp)
	 */
	AirField(BlockGetter level, Read read, boolean sprints, double most, ToDoubleFunction<BlockPos> lid) {
		this.level = level;
		this.dimension = Worlds.dimension(level);
		this.read = read;
		this.sprints = sprints;
		this.most = most;
		this.lid = lid;
	}

	/**
	 * Goes on with {@code now}, the same world later or a copy of it, if it's for that and every section it read is as it
	 * was. (Nor for ever, where nothing changes: it grows with the way the bot goes.)
	 */
	boolean goesOnWith(BlockGetter now, boolean sprints, double most) {
		if (this.sprints != sprints || this.most != most || byId.size() > Budgets.Escape.SECTIONS || !dimension.equals(Worlds.dimension(now))) {
			return false;
		}
		for (Section s : byId) {
			if (s.loaded != Worlds.loaded(now, new BlockPos(s.x, s.y, s.z)) || s.version != version(now, s)) {
				return false;
			}
		}
		level = now;
		return true;
	}

	private static long version(BlockGetter level, Section s) {
		return level instanceof Snapshot copy ? copy.version(s.x, s.y, s.z, s.x, s.y, s.z)
				: level instanceof Level live ? BlockChanges.count(live, SectionPos.asLong(s.x >> 4, s.y >> 4, s.z >> 4)) : -1;
	}

	// ---- what's there ---------------------------------------------------------------------

	private Section section(int x, int y, int z) {
		Section s = last;
		if (s != null && s.x == (x & -SIDE) && s.y == (y & -SIDE) && s.z == (z & -SIDE)) {
			return s;
		}
		long key = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
		s = sections.get(key);
		if (s == null) {
			s = new Section(byId.size(), x & -SIDE, y & -SIDE, z & -SIDE);
			s.version = version(level, s);
			s.loaded = Worlds.loaded(level, new BlockPos(s.x, s.y, s.z));
			s.blocks = s.loaded ? blocks(s, new Read.Key(dimension, key)) : Blocks.NOTHING;
			byId.add(s);
			sections.put(key, s);
		}
		last = s;
		return s;
	}

	private Blocks blocks(Section s, Read.Key key) {
		Blocks b = s.version < 0 ? null : read.sections.get(key);
		if (b == null || b.version != s.version) {
			b = read(s);
			if (s.version >= 0) {
				if (read.sections.size() >= Budgets.Escape.SECTIONS) {
					read.sections.clear();
				}
				read.sections.put(key, b);
			}
		}
		return b;
	}

	private Blocks read(Section s) {
		byte[] kind = new byte[CELLS];
		short[] air = null;
		boolean open = false;
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos(), below = new BlockPos.MutableBlockPos();
		for (int x = 0; x < SIDE; x++) {
			for (int z = 0; z < SIDE; z++) {
				BlockState under = level.getBlockState(below.set(s.x + x, s.y - 1, s.z + z));
				for (int y = 0; y < SIDE; y++) {
					BlockState b = level.getBlockState(at.set(s.x + x, s.y + y, s.z + z));
					below.set(s.x + x, s.y + y - 1, s.z + z);
					boolean water = BlockTable.water(b), passable = LocalPathfinder.passable(b, level, at, under, below);
					under = b;
					if (passable || water && LocalPathfinder.openWater(b, level, at)) {
						open = true;
						if (!water) {
							if (air == null) {
								air = new short[SIDE * SIDE];
							}
							air[y << 4 | x] |= (short) (1 << z);
						}
						kind[y << 8 | x << 4 | z] = (byte) (OPEN | (water ? WATER : 0) | (passable ? PASSABLE : 0));
					} else if (water) {
						kind[y << 8 | x << 4 | z] = WATER;
					}
				}
			}
		}
		return new Blocks(s.version, kind, open, air);
	}

	private static int index(int x, int y, int z) {
		return (y & 15) << 8 | (x & 15) << 4 | z & 15;
	}

	private byte kind(int x, int y, int z) {
		return section(x, y, z).kind(index(x, y, z));
	}

	/** The bot fits in there, feet and head. */
	boolean fits(int x, int y, int z) {
		return (kind(x, y, z) & kind(x, y + 1, z) & OPEN) != 0;
	}

	boolean wetHead(int x, int y, int z) {
		return (kind(x, y + 1, z) & WATER) != 0;
	}

	/** Fully under water there (see Air#submerged). */
	boolean under(int x, int y, int z) {
		return (kind(x, y, z) & kind(x, y + 1, z) & WATER) != 0;
	}

	/** The head can breathe there, the bot fitting in: no water, and none about to come down on it (see Air#waterComing). */
	boolean breathes(int x, int y, int z) {
		if (wetHead(x, y, z)) {
			return false;
		}
		for (int up = 1; up <= Air.POCKET_HEIGHT; up++) {
			byte over = kind(x, y + 1 + up, z);
			if ((over & WATER) != 0) {
				return false;
			}
			if ((over & PASSABLE) == 0) {
				return true;
			}
		}
		return true;
	}

	/** It has read the blocks of that cell, feet and head: they needn't be asked of the world. */
	boolean has(int x, int y, int z) {
		return hasSection(x, y, z) && ((y & 15) != 15 || hasSection(x, y + 1, z));
	}

	private boolean hasSection(int x, int y, int z) {
		Section s = last;
		return s != null && s.x == (x & -SIDE) && s.y == (y & -SIDE) && s.z == (z & -SIDE)
				|| sections.containsKey(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
	}

	/** {@link Stroke#pastCorners} by what was read. */
	private boolean pastCorners(Stroke m, int x, int y, int z) {
		List<Vec3i> corners = m.corners();
		for (int i = 0; i < corners.size(); i++) {
			Vec3i c = corners.get(i);
			if ((kind(x + c.getX(), y + c.getY(), z + c.getZ()) & OPEN) == 0) {
				return false;
			}
		}
		return true;
	}

	// ---- the field ------------------------------------------------------------------------

	/** Ticks up to air from there, the food lasting; infinite if there's no way, or none in {@link #most}. */
	float ticks(BlockPos cell) {
		int x = cell.getX(), y = cell.getY(), z = cell.getZ(), i = index(x, y, z);
		Section s = section(x, y, z);
		if (!has(s.settled, i)) {
			if (!fits(x, y, z)) {
				return Float.POSITIVE_INFINITY;
			}
			if (breathes(x, y, z)) {
				return 0;
			}
			settle(s, i, x, y, z);
		}
		float t = soFar(s, i);
		return t > most ? Float.POSITIVE_INFINITY : t;
	}

	/** The stroke on from a cell there's a way out of (see {@link #ticks}), its place in {@link Stroke#ALL}, or {@link #OUT}. */
	byte next(BlockPos cell) {
		int x = cell.getX(), y = cell.getY(), z = cell.getZ();
		return breathes(x, y, z) ? OUT : section(x, y, z).next[index(x, y, z)];
	}

	private static float soFar(Section s, int i) {
		return s.ticks == null ? Float.POSITIVE_INFINITY : s.ticks[i];
	}

	private static boolean has(long[] cells, int i) {
		return (cells[i >> 6] & 1L << i) != 0;
	}

	private void settle(Section s, int i, int x, int y, int z) {
		for (int far = STEP; ; far += STEP) {
			// All there is that a way out sooner than the one it has could come from; else as far as this time.
			double reach = Math.min(soFar(s, i), most) * Escape.TOP_SPEED;
			boolean all = !takeIn(s, x, y, z, Math.min(reach, far)) || reach <= far;
			double upTo = all ? most : far / Escape.TOP_SPEED;
			spread(upTo, s, i);
			if (all || soFar(s, i) <= upTo || far == STEP && soFar(s, i) == Float.POSITIVE_INFINITY && shut(s, i)) {
				s.settled[i >> 6] |= 1L << i;
				return;
			}
		}
	}

	/** The faces of a section: along which axis (x, y, z), and which way. */
	private static final int[][] FACES = {{0, 1}, {0, -1}, {1, 1}, {1, -1}, {2, 1}, {2, -1}};

	/** The sections joined to that one, no more than {@code reach} blocks from the cell, have their water next to air in the queue. Whether there may be more further off. */
	private boolean takeIn(Section from, int x, int y, int z, double reach) {
		int mark = ++marks;
		from.mark = mark;
		ArrayList<Section> todo = new ArrayList<>();
		todo.add(from);
		boolean more = false;
		for (int k = 0; k < todo.size(); k++) {
			Section s = todo.get(k);
			seed(s);
			for (int f = 0; f < FACES.length; f++) {
				int by = FACES[f][1] * SIDE;
				int nx = s.x + (FACES[f][0] == 0 ? by : 0), ny = s.y + (FACES[f][0] == 1 ? by : 0), nz = s.z + (FACES[f][0] == 2 ? by : 0);
				if (sq(off(nx, x)) + sq(off(ny, y)) + sq(off(nz, z)) > reach * reach) {
					more = true;
					continue;
				}
				Section o = through(s, f, nx, ny, nz);
				if (o != null && o.mark != mark) {
					o.mark = mark;
					todo.add(o);
				}
			}
		}
		return more;
	}

	/** Blocks from {@code at} to the section starting at {@code low}, along one axis. */
	private static double off(int low, int at) {
		return Math.max(0, Math.max(low - at, at - low - SIDE + 1));
	}

	private static double sq(double v) {
		return v * v;
	}

	/** The section past that face, if there's a way through it; null if not. */
	private Section through(Section s, int f, int nx, int ny, int nz) {
		if ((s.looked & 1 << f) == 0) {
			s.looked |= 1 << f;
			Section o = s.past[f] = section(nx, ny, nz);
			if (s.blocks.open && o.blocks.open && facing(s, o, FACES[f][0], FACES[f][1] > 0)) {
				s.joined |= 1 << f;
			}
		}
		return (s.joined & 1 << f) != 0 ? s.past[f] : null;
	}

	/** Some cell on that face of {@code s} is open, and the one of {@code o} it's next to. */
	private static boolean facing(Section s, Section o, int axis, boolean up) {
		int here = up ? SIDE - 1 : 0, there = SIDE - 1 - here;
		for (int a = 0; a < SIDE; a++) {
			for (int b = 0; b < SIDE; b++) {
				int i = axis == 0 ? index(here, a, b) : axis == 1 ? index(a, here, b) : index(a, b, here);
				int j = axis == 0 ? index(there, a, b) : axis == 1 ? index(a, there, b) : index(a, b, there);
				if ((s.kind(i) & o.kind(j) & OPEN) != 0) {
					return true;
				}
			}
		}
		return false;
	}

	/** The cells of a section a stroke from air, and those under a lid it would dig, go into the queue. */
	private void seed(Section s) {
		if (s.seeded) {
			return;
		}
		s.seeded = true;
		short[] byAir = s.blocks.open ? byAir(s) : null;
		if (byAir == null && (lid == null || !s.blocks.open)) {
			return;
		}
		for (int i = 0; i < CELLS; i++) {
			int lx = i >> 4 & 15, ly = i >> 8, lz = i & 15;
			boolean near = byAir != null && (byAir[ly << 4 | lx] & 1 << lz) != 0;
			if ((s.kind(i) & OPEN) == 0 || !near && lid == null) {
				continue;
			}
			int x = s.x + lx, y = s.y + ly, z = s.z + lz;
			if (!fits(x, y, z) || breathes(x, y, z)) {
				continue;
			}
			for (int k = 0; near && k < Stroke.ALL.size(); k++) {
				Stroke m = Stroke.ALL.get(k);
				int ux = x + m.dx(), uy = y + m.dy(), uz = z + m.dz();
				if (fits(ux, uy, uz) && breathes(ux, uy, uz) && pastCorners(m, x, y, z)) {
					put(s, i, (float) m.ticks(false), (byte) m.index()); // (its head coming out: not sprinted, see Air#submerged)
				}
			}
			if (lid != null && (kind(x, y + 2, z) & OPEN) == 0) {
				double t = lid.applyAsDouble(new BlockPos(x, y, z));
				if (t < Double.POSITIVE_INFINITY) {
					put(s, i, (float) t, OUT);
				}
			}
		}
	}

	/**
	 * Per row along z of the section (y, x) the cells some stroke may bring the head into air from, a bit each; null
	 * if there are none. The air's level with the feet, a block over them or two, and a block to the side at the
	 * most. (Asked of every cell, stroke by stroke, this was most of what a field took.)
	 */
	private short[] byAir(Section s) {
		short[][] air = new short[27][];
		boolean any = false;
		for (int k = 0; k < 27; k++) {
			air[k] = section(s.x + (k / 9 - 1) * SIDE, s.y + (k / 3 % 3 - 1) * SIDE, s.z + (k % 3 - 1) * SIDE).blocks.air;
			any |= air[k] != null;
		}
		if (!any) {
			return null;
		}
		short[] by = new short[SIDE * SIDE];
		any = false;
		for (int y = 0; y < SIDE; y++) {
			for (int x = 0; x < SIDE; x++) {
				int row = 0; // (bit z + 1 is z: one more at either end, from the sections beside)
				for (int hy = y; hy <= y + 2; hy++) {
					for (int hx = x - 1; hx <= x + 1; hx++) {
						int k = (hx < 0 ? 0 : hx >= SIDE ? 2 : 1) * 9 + (hy >= SIDE ? 2 : 1) * 3, i = (hy & 15) << 4 | hx & 15;
						int here = (air[k + 1] == null ? 0 : (air[k + 1][i] & 0xFFFF) << 1)
								| (air[k] == null ? 0 : (air[k][i] & 0xFFFF) >>> 15) | (air[k + 2] == null ? 0 : (air[k + 2][i] & 1) << 17);
						row |= here | here << 1 | here >>> 1;
					}
				}
				by[y << 4 | x] = (short) (row >>> 1);
				any |= by[y << 4 | x] != 0;
			}
		}
		return any ? by : null;
	}

	private void put(Section s, int i, float t, byte by) {
		if (s.ticks == null) {
			s.ticks = new float[CELLS];
			Arrays.fill(s.ticks, Float.POSITIVE_INFINITY);
			s.next = new byte[CELLS];
		}
		if (t < s.ticks[i]) {
			s.ticks[i] = t;
			s.next[i] = by;
			// (The time isn't negative, so its bits sort as it does.)
			queue.enqueue((long) Float.floatToIntBits(t) << 32 | (long) s.id << 12 | i);
		}
	}

	/** Dijkstra, on from where it was left, till all that's sooner than {@code upTo} is gone through, or than the way out of the cell asked about. */
	private void spread(double upTo, Section asked, int cell) {
		while (!queue.isEmpty()) {
			long e = queue.firstLong();
			float t = Float.intBitsToFloat((int) (e >>> 32));
			if (t > upTo || t >= soFar(asked, cell)) {
				return;
			}
			queue.dequeueLong();
			Section s = byId.get((int) e >>> 12);
			int i = (int) e & CELLS - 1;
			if (t > s.ticks[i]) {
				continue; // since then it's got sooner
			}
			int x = s.x + (i >> 4 & 15), y = s.y + (i >> 8), z = s.z + (i & 15);
			boolean under = under(x, y, z);
			for (int k = 0; k < Stroke.ALL.size(); k++) {
				Stroke m = Stroke.ALL.get(k);
				int vx = x + m.dx(), vy = y + m.dy(), vz = z + m.dz(), j = index(vx, vy, vz);
				Section to = section(vx, vy, vz);
				if ((to.kind(j) & OPEN) == 0 || soFar(to, j) <= t || !fits(vx, vy, vz)) {
					continue;
				}
				// From there to here: the same stroke back.
				float then = (float) (t + m.ticks(sprints && under && under(vx, vy, vz)));
				if (then < soFar(to, j) && !breathes(vx, vy, vz) && pastCorners(m, x, y, z)) {
					put(to, j, then, (byte) m.back().index());
				}
			}
		}
	}

	/**
	 * The water that cell is in ends all round with no way out, a small pool: then there's none for any of it, and
	 * the sea beside it needn't be gone through to say so. Gone through from the cell, up to {@link Budgets.Escape#POOL} cells.
	 */
	private boolean shut(Section from, int at) {
		if (has(from.floodedThrough, at)) {
			return false; // (that one was no small pool)
		}
		IntArrayList pool = new IntArrayList();
		IntOpenHashSet in = new IntOpenHashSet();
		pool.add(from.id << 12 | at);
		in.add(from.id << 12 | at);
		from.floodedThrough[at >> 6] |= 1L << at;
		for (int k = 0; k < pool.size(); k++) {
			Section s = byId.get(pool.getInt(k) >>> 12);
			int i = pool.getInt(k) & CELLS - 1, x = s.x + (i >> 4 & 15), y = s.y + (i >> 8), z = s.z + (i & 15);
			if (lid != null && (kind(x, y + 2, z) & OPEN) == 0 && lid.applyAsDouble(new BlockPos(x, y, z)) < Double.POSITIVE_INFINITY) {
				return false;
			}
			for (int m = 0; m < Stroke.ALL.size(); m++) {
				Stroke stroke = Stroke.ALL.get(m);
				int vx = x + stroke.dx(), vy = y + stroke.dy(), vz = z + stroke.dz(), j = index(vx, vy, vz);
				Section to = section(vx, vy, vz);
				if ((to.kind(j) & OPEN) == 0 || in.contains(to.id << 12 | j) || !fits(vx, vy, vz) || !pastCorners(stroke, x, y, z)) {
					continue;
				}
				if (breathes(vx, vy, vz) || has(to.floodedThrough, j) || pool.size() >= Budgets.Escape.POOL) {
					return false;
				}
				to.floodedThrough[j >> 6] |= 1L << j;
				in.add(to.id << 12 | j);
				pool.add(to.id << 12 | j);
			}
		}
		for (int k = 0; k < pool.size(); k++) {
			Section s = byId.get(pool.getInt(k) >>> 12);
			int i = pool.getInt(k) & CELLS - 1;
			s.settled[i >> 6] |= 1L << i;
		}
		return true;
	}
}
