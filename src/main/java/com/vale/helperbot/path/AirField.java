package com.vale.helperbot.path;

import com.vale.helperbot.path.moves.Stroke;
import com.vale.helperbot.rules.GameFacts;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Draft: ticks up to air, one field for all the water there is, worked out as far as it's asked about. */
final class AirField {
	static final byte OPEN = 1, WATER = 2, PASS = 4;
	static final byte OUT = -1;
	private static final double SPEED = GameFacts.UNDER_WATER_TOP_SPEED;
	private static final int STEP = 8;

	static final class Sec {
		final int id, x, y, z;
		/** Never changed once read: handed on to the next field while the blocks are the same. */
		byte[] kind;
		final long[] done = new long[64], wide = new long[64];
		float[] ticks;
		byte[] next;
		boolean seeded, open, there;
		/** Per row along z (y, x): where there's air, a bit each; null if nowhere. */
		short[] air;
		final Sec[] faces = new Sec[6];
		int joined, asked;
		int version;

		Sec(int id, int x, int y, int z) {
			this.id = id;
			this.x = x;
			this.y = y;
			this.z = z;
		}
	}

	BlockGetter level;
	final boolean sprints;
	final float limit;
	final java.util.function.ToDoubleFunction<BlockPos> lid;
	private final Long2ObjectOpenHashMap<Sec> secs = new Long2ObjectOpenHashMap<>();
	private final ArrayList<Sec> list = new ArrayList<>();
	private final LongHeapPriorityQueue queue = new LongHeapPriorityQueue();
	private Sec last;

	/** What each block is, by section, as long as none in it changes: whoever read it first, a search or the breathing layer. */
	static final class Read {
		private record Blocks(int version, byte[] kind, boolean open, short[] air) {
		}

		private final java.util.concurrent.ConcurrentHashMap<Long, Blocks> sections = new java.util.concurrent.ConcurrentHashMap<>();
	}

	private static final byte[] NOTHING = new byte[4096];
	Read shared = new Read();
	private int fresh, popped;
	private long freshNanos;

	AirField(BlockGetter level, boolean sprints, double limit, java.util.function.ToDoubleFunction<BlockPos> lid) {
		this.level = level;
		this.sprints = sprints;
		this.limit = (float) limit;
		this.lid = lid;
	}

	/** Every section it read is as it was. */
	boolean still(BlockGetter now) {
		for (Sec s : list) {
			if (s.there != Worlds.loaded(now, new BlockPos(s.x, s.y, s.z)) || version(now, s) != s.version) {
				return false;
			}
		}
		return true;
	}

	private static int version(BlockGetter level, Sec s) {
		return level instanceof Snapshot copy ? (int) copy.version(s.x, s.y, s.z, s.x, s.y, s.z)
				: level instanceof net.minecraft.world.level.Level live ? BlockChanges.count(live, SectionPos.asLong(s.x >> 4, s.y >> 4, s.z >> 4)) : -1;
	}

	Sec sec(int x, int y, int z) {
		Sec s = last;
		int sx = x & ~15, sy = y & ~15, sz = z & ~15;
		if (s != null && s.x == sx && s.y == sy && s.z == sz) {
			return s;
		}
		long key = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
		s = secs.get(key);
		if (s == null) {
			s = read(sx, sy, sz);
			secs.put(key, s);
		}
		last = s;
		return s;
	}

	private Sec read(int x, int y, int z) {
		Sec s = new Sec(list.size(), x, y, z);
		list.add(s);
		s.version = version(level, s);
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos(x, y, z), below = new BlockPos.MutableBlockPos();
		s.there = Worlds.loaded(level, at);
		if (!s.there) {
			s.kind = NOTHING;
			return s;
		}
		long key = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
		Read.Blocks o = shared.sections.get(key);
		if (o != null && o.version == s.version && s.version != -1) {
			s.kind = o.kind;
			s.open = o.open;
			s.air = o.air;
			return s;
		}
		long r0 = System.nanoTime();
		fresh++;
		s.kind = new byte[4096];
		for (int lx = 0; lx < 16; lx++) {
			for (int lz = 0; lz < 16; lz++) {
				BlockState under = level.getBlockState(below.set(x + lx, y - 1, z + lz));
				for (int ly = 0; ly < 16; ly++) {
					BlockState b = level.getBlockState(at.set(x + lx, y + ly, z + lz));
					byte k = 0;
					if (BlockTable.water(b)) {
						k = WATER;
						if (BlockTable.empty(b, level, at) && !BlockTable.dangerous(b)) {
							k |= OPEN;
						}
						if (BlockTable.empty(b, level, at) && BlockTable.clean(b) && BlockTable.top(under, level, below.set(x + lx, y + ly - 1, z + lz)) <= 1.0 + 1e-6) {
							k |= PASS;
						}
					} else if (BlockTable.empty(b, level, at) && BlockTable.clean(b) && BlockTable.top(under, level, below.set(x + lx, y + ly - 1, z + lz)) <= 1.0 + 1e-6) {
						k = OPEN | PASS;
					}
					s.open |= (k & OPEN) != 0;
					if ((k & (OPEN | WATER)) == OPEN) {
						if (s.air == null) {
							s.air = new short[256];
						}
						s.air[ly << 4 | lx] |= (short) (1 << lz);
					}
					s.kind[ly << 8 | lx << 4 | lz] = k;
					under = b;
				}
			}
		}
		freshNanos += System.nanoTime() - r0;
		if (s.version != -1) {
			if (shared.sections.size() > 2048) {
				shared.sections.clear();
			}
			shared.sections.put(key, new Read.Blocks(s.version, s.kind, s.open, s.air));
		}
		return s;
	}

	private static int in(int x, int y, int z) {
		return (y & 15) << 8 | (x & 15) << 4 | z & 15;
	}

	byte kind(int x, int y, int z) {
		return sec(x, y, z).kind[in(x, y, z)];
	}

	boolean fits(int x, int y, int z) {
		return (kind(x, y, z) & OPEN) != 0 && (kind(x, y + 1, z) & OPEN) != 0;
	}

	/** The head breathes in the cell over the feet's: no water, and none about to come down (see Air#waterComing). */
	boolean breathes(int x, int y, int z) {
		if ((kind(x, y + 1, z) & WATER) != 0) {
			return false;
		}
		for (int k = 1; k <= Air.POCKET_HEIGHT; k++) {
			byte b = kind(x, y + 1 + k, z);
			if ((b & WATER) != 0) {
				return false;
			}
			if ((b & PASS) == 0) {
				return true;
			}
		}
		return true;
	}

	boolean under(int x, int y, int z) {
		return (kind(x, y, z) & kind(x, y + 1, z) & WATER) != 0;
	}

	boolean known(int x, int y, int z) {
		Sec s = last;
		return s != null && s.x == (x & ~15) && s.y == (y & ~15) && s.z == (z & ~15) || secs.containsKey(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
	}

	private boolean corners(Stroke m, int x, int y, int z) {
		List<Vec3i> c = m.corners();
		for (int i = 0; i < c.size(); i++) {
			Vec3i v = c.get(i);
			if ((kind(x + v.getX(), y + v.getY(), z + v.getZ()) & OPEN) == 0) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Per row along z of the section (y, x): the cells from which some stroke may bring the head into air, a bit
	 * each; null if there are none. The head's a cell over the feet, so that's level with them, one over, or two.
	 */
	private short[] byAir(Sec s) {
		short[][] air = new short[27][];
		boolean any = false;
		for (int k = 0; k < 27; k++) {
			air[k] = sec(s.x + (k / 9 - 1) * 16, s.y + (k / 3 % 3 - 1) * 16, s.z + (k % 3 - 1) * 16).air;
			any |= air[k] != null;
		}
		if (!any) {
			return null;
		}
		short[] by = new short[256];
		any = false;
		for (int y = 0; y < 16; y++) {
			for (int x = 0; x < 16; x++) {
				int row = 0;
				for (int hy = y; hy <= y + 2; hy++) {
					for (int hx = x - 1; hx <= x + 1; hx++) {
						int k = (hx < 0 ? 0 : hx > 15 ? 2 : 1) * 9 + (hy > 15 ? 2 : 1) * 3, i = (hy & 15) << 4 | hx & 15;
						int m = (air[k + 1] == null ? 0 : (air[k + 1][i] & 0xFFFF) << 1) | (air[k] == null ? 0 : (air[k][i] & 0xFFFF) >>> 15) | (air[k + 2] == null ? 0 : (air[k + 2][i] & 1) << 17);
						row |= m | m << 1 | m >>> 1;
					}
				}
				by[y << 4 | x] = (short) (row >>> 1);
				any |= (row >>> 1 & 0xFFFF) != 0;
			}
		}
		return any ? by : null;
	}

	/** The water of a section that's a stroke from air, into the queue. */
	private void seed(Sec s) {
		s.seeded = true;
		if (!s.open) {
			return;
		}
		short[] by = byAir(s);
		if (by == null && lid == null) {
			return;
		}
		for (int i = 0; i < 4096; i++) {
			if ((s.kind[i] & OPEN) == 0) {
				continue;
			}
			int lx = i >> 4 & 15, ly = i >> 8, lz = i & 15;
			if (lid == null && (by[ly << 4 | lx] & 1 << lz) == 0) {
				continue;
			}
			int x = s.x + lx, y = s.y + ly, z = s.z + lz;
			if (!fits(x, y, z) || breathes(x, y, z)) {
				continue;
			}
			for (int k = 0; k < Stroke.ALL.size(); k++) {
				Stroke m = Stroke.ALL.get(k);
				int ux = x + m.dx(), uy = y + m.dy(), uz = z + m.dz();
				if ((kind(ux, uy + 1, uz) & (WATER | OPEN)) != OPEN || !fits(ux, uy, uz) || !breathes(ux, uy, uz) || !corners(m, x, y, z)) {
					continue;
				}
				put(s, i, (float) m.ticks(false), (byte) m.index());
			}
			if (lid != null && (kind(x, y + 2, z) & OPEN) == 0) {
				double t = lid.applyAsDouble(new BlockPos(x, y, z));
				if (t < Double.POSITIVE_INFINITY) {
					put(s, i, (float) t, OUT);
				}
			}
		}
	}

	private void put(Sec s, int i, float t, byte by) {
		if (s.ticks == null) {
			s.ticks = new float[4096];
			Arrays.fill(s.ticks, Float.POSITIVE_INFINITY);
			s.next = new byte[4096];
		}
		if (t < s.ticks[i]) {
			s.ticks[i] = t;
			s.next[i] = by;
			queue.enqueue((long) Float.floatToIntBits(t) << 32 | s.id << 12 | i);
		}
	}

	private void run(float upTo, Sec asked, int a) {
		while (!queue.isEmpty()) {
			long e = queue.firstLong();
			float t = Float.intBitsToFloat((int) (e >>> 32));
			if (t >= upTo || asked.ticks != null && t >= asked.ticks[a]) {
				return;
			}
			queue.dequeueLong();
			popped++;
			Sec s = list.get((int) e >>> 12);
			int i = (int) e & 4095;
			if (t > s.ticks[i]) {
				continue;
			}
			int x = s.x + (i >> 4 & 15), y = s.y + (i >> 8), z = s.z + (i & 15);
			boolean under = under(x, y, z);
			for (int k = 0; k < Stroke.ALL.size(); k++) {
				Stroke m = Stroke.ALL.get(k);
				int vx = x + m.dx(), vy = y + m.dy(), vz = z + m.dz();
				Sec to = sec(vx, vy, vz);
				int j = in(vx, vy, vz);
				if ((to.kind[j] & OPEN) == 0 || to.ticks != null && to.ticks[j] <= t || !fits(vx, vy, vz)) {
					continue;
				}
				float tv = (float) (t + m.ticks(sprints && under && under(vx, vy, vz)));
				if (to.ticks != null && to.ticks[j] <= tv || breathes(vx, vy, vz) || !corners(m, x, y, z)) {
					continue;
				}
				put(to, j, tv, (byte) m.back().index());
			}
		}
	}

	private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

	/** The section past that face, if there's a way through it; null if not. */
	private Sec through(Sec s, int f) {
		if ((s.asked & 1 << f) == 0) {
			s.asked |= 1 << f;
			int[] d = FACES[f];
			Sec o = sec(s.x + d[0] * 16, s.y + d[1] * 16, s.z + d[2] * 16);
			s.faces[f] = o;
			boolean joined = false;
			for (int a = 0; a < 16 && s.open && o.open && !joined; a++) {
				for (int b = 0; b < 16 && !joined; b++) {
					int x = d[0] == 0 ? a : d[0] > 0 ? 15 : 0, y = d[1] == 0 ? d[0] == 0 ? b : a : d[1] > 0 ? 15 : 0, z = d[2] == 0 ? b : d[2] > 0 ? 15 : 0;
					if (d[0] != 0) {
						y = a;
						z = b;
					} else if (d[1] != 0) {
						x = a;
						z = b;
					} else {
						x = a;
						y = b;
					}
					joined = (s.kind[y << 8 | x << 4 | z] & o.kind[(y + d[1] & 15) << 8 | (x + d[0] & 15) << 4 | z + d[2] & 15] & OPEN) != 0;
				}
			}
			if (joined) {
				s.joined |= 1 << f;
			}
		}
		return (s.joined & 1 << f) != 0 ? s.faces[f] : null;
	}

	private int mark;
	private int[] marks = new int[64];

	private boolean first(Sec s) {
		if (s.id >= marks.length) {
			marks = Arrays.copyOf(marks, Math.max(s.id + 1, marks.length * 2));
		}
		if (marks[s.id] == mark) {
			return false;
		}
		marks[s.id] = mark;
		return true;
	}

	private static double off(Sec s, int x, int y, int z) {
		int dx = Math.max(0, Math.max(s.x - x, x - s.x - 15)), dy = Math.max(0, Math.max(s.y - y, y - s.y - 15)), dz = Math.max(0, Math.max(s.z - z, z - s.z - 15));
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/** Seeds what's joined to the cell's section within {@code r} blocks of the cell; whether there's anything further. */
	private boolean seedWithin(Sec from, int x, int y, int z, double r) {
		mark++;
		ArrayList<Sec> todo = new ArrayList<>();
		todo.add(from);
		first(from);
		boolean more = false;
		for (int k = 0; k < todo.size(); k++) {
			Sec s = todo.get(k);
			if (!s.seeded) {
				seed(s);
			}
			for (int f = 0; f < 6; f++) {
				int[] d = FACES[f];
				int dx = Math.max(0, Math.max(s.x + d[0] * 16 - x, x - s.x - d[0] * 16 - 15)), dy = Math.max(0, Math.max(s.y + d[1] * 16 - y, y - s.y - d[1] * 16 - 15)), dz = Math.max(0, Math.max(s.z + d[2] * 16 - z, z - s.z - d[2] * 16 - 15));
				if (dx * dx + dy * dy + dz * dz > r * r) {
					more = true;
					continue;
				}
				Sec o = through(s, f);
				if (o != null && first(o)) {
					todo.add(o);
				}
			}
		}
		return more;
	}

	private static final int POOL = 4096;
	private final it.unimi.dsi.fastutil.ints.IntOpenHashSet seenNow = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
	private final it.unimi.dsi.fastutil.ints.IntArrayList pool = new it.unimi.dsi.fastutil.ints.IntArrayList();

	/**
	 * The water the cell is in ends all round with no air to it, a small pool: then none of it has a way out, and
	 * the sea near by needn't be gone through to say so. Gone through from the cell, {@link #POOL} cells at the most.
	 */
	private boolean shut(Sec from, int at) {
		if ((from.wide[at >> 6] & 1L << at) != 0) {
			return false;
		}
		pool.clear();
		seenNow.clear();
		seenNow.add(from.id << 12 | at);
		pool.add(from.id << 12 | at);
		from.wide[at >> 6] |= 1L << at;
		for (int k = 0; k < pool.size(); k++) {
			Sec s = list.get(pool.getInt(k) >>> 12);
			int i = pool.getInt(k) & 4095, x = s.x + (i >> 4 & 15), y = s.y + (i >> 8), z = s.z + (i & 15);
			if (lid != null && (kind(x, y + 2, z) & OPEN) == 0 && lid.applyAsDouble(new BlockPos(x, y, z)) < Double.POSITIVE_INFINITY) {
				return false;
			}
			for (int m = 0; m < Stroke.ALL.size(); m++) {
				Stroke st = Stroke.ALL.get(m);
				int vx = x + st.dx(), vy = y + st.dy(), vz = z + st.dz();
				Sec to = sec(vx, vy, vz);
				int j = in(vx, vy, vz);
				if ((to.kind[j] & OPEN) == 0 || seenNow.contains(to.id << 12 | j) || !fits(vx, vy, vz) || !corners(st, x, y, z)) {
					continue;
				}
				if (breathes(vx, vy, vz) || (to.wide[j >> 6] & 1L << j) != 0 || pool.size() >= POOL) {
					return false; // (out, or known to be no small pool)
				}
				to.wide[j >> 6] |= 1L << j;
				seenNow.add(to.id << 12 | j);
				pool.add(to.id << 12 | j);
			}
		}
		for (int k = 0; k < pool.size(); k++) {
			Sec s = list.get(pool.getInt(k) >>> 12);
			int i = pool.getInt(k) & 4095;
			s.done[i >> 6] |= 1L << i;
		}
		return true;
	}

	/** Ticks up to air from a cell the bot fits in; infinite past {@link #limit}. */
	float ticks(BlockPos c) {
		int x = c.getX(), y = c.getY(), z = c.getZ();
		Sec s = sec(x, y, z);
		int i = in(x, y, z);
		if ((s.done[i >> 6] & 1L << i) != 0) {
			return value(s, i);
		}
		if (!fits(x, y, z)) {
			return Float.POSITIVE_INFINITY;
		}
		if (breathes(x, y, z)) {
			return 0;
		}
		long t0 = System.nanoTime();
		for (int r = STEP; ; r += STEP) {
			float now = s.ticks == null ? Float.POSITIVE_INFINITY : s.ticks[i];
			double reach = Math.min(Math.min(now, limit) * SPEED, r);
			boolean more = seedWithin(s, x, y, z, reach);
			float to = (float) Math.min(limit, more ? reach / SPEED : Float.POSITIVE_INFINITY);
			run(to, s, i);
			now = s.ticks == null ? Float.POSITIVE_INFINITY : s.ticks[i];
			if (now <= to || to >= limit || r == STEP && now == Float.POSITIVE_INFINITY && shut(s, i)) {
				break;
			}
		}
		s.done[i >> 6] |= 1L << i;
		long took = System.nanoTime() - t0;
		Escape.took(took);
		if (took > 40_000_000 && Thread.currentThread().getName().equals("Server thread")) {
			StringBuilder who = new StringBuilder();
			for (StackTraceElement e : new Throwable().getStackTrace()) {
				if (e.getClassName().startsWith("com.vale") && !e.getClassName().contains("path.AirField")) {
					who.append(e.getFileName(), 0, e.getFileName().length() - 5).append(':').append(e.getLineNumber()).append(' ');
				}
			}
			com.vale.helperbot.HelperBot.LOGGER.info("SLOWASK {} ms at {} says {} lid {} sections {} read fresh {} ({} ms) seeded {} popped {} level {} by {}", took / 1_000_000, c.toShortString(), value(s, i), lid != null, list.size(), fresh, freshNanos / 1_000_000,
					list.stream().filter(q -> q.seeded).count(), popped, level.getClass().getSimpleName(), who);
		}
		return value(s, i);
	}

	private float value(Sec s, int i) {
		return s.ticks == null || s.ticks[i] > limit ? Float.POSITIVE_INFINITY : s.ticks[i];
	}

	/** The stroke on from a cell whose ticks were asked; {@link #OUT} where the head's out, or up through a lid from there. */
	byte next(BlockPos c) {
		if (breathes(c.getX(), c.getY(), c.getZ())) {
			return OUT;
		}
		return sec(c.getX(), c.getY(), c.getZ()).next[in(c.getX(), c.getY(), c.getZ())];
	}

	int size() {
		return list.size();
	}
}
