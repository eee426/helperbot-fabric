package com.vale.helperbot.path;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.world.level.BlockGetter;
import com.vale.helperbot.guard.Guard;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import com.vale.helperbot.path.moves.Stroke;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.List;

/**
 * How long from a spot under water until the head is out, swimming. With nothing but a ceiling there
 * is no way up, and that's what the planner goes by: it doesn't go where only digging would get it
 * out. (That's the breathing layer's last resort, for what plans can't foresee.)
 *
 * <p>One answer for every shape of way: a shortest-time field over a box of cells (a tile of 16 by 16
 * columns and 16 layers, and 12 more each way, so ways out just past its edges count too), spread out
 * from every place the head is out at once, through every cell the bot fits in, by the swim's own moves
 * (see {@link Stroke}). Above the box only the column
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
	private static final int TILE = 16, MARGIN = Integer.parseInt(System.getenv().getOrDefault("HELPERBOT_MARGIN", "12"));
	public static int BUILT;
	public static long BUILD_NANOS;
	private static final int SIZE = TILE + 2 * MARGIN;
	private static final int LAYER = SIZE * SIZE;
	/** Give up looking straight up above a box after this many blocks (deeper than any ocean). */
	private static final int MAX_UP = 64;
	/** How far from a cell an estimate may look: sideways, up (the box, then straight up) and down. */
	public static final int REACH_SIDEWAYS = TILE + MARGIN, REACH_UP = TILE + MARGIN + MAX_UP + 2, REACH_DOWN = TILE + MARGIN;
	/** The fastest it swims any way, blocks a tick: a time is at least so many blocks of way (see {@link #along}). */
	static final double TOP_SPEED = GameFacts.UNDER_WATER_TOP_SPEED;

	static final java.util.concurrent.atomic.LongAdder MAIN_NANOS = new java.util.concurrent.atomic.LongAdder(), BACK_NANOS = new java.util.concurrent.atomic.LongAdder(), MAIN_N = new java.util.concurrent.atomic.LongAdder(), BACK_N = new java.util.concurrent.atomic.LongAdder();
	static final java.util.concurrent.atomic.LongAccumulator MAIN_WORST = new java.util.concurrent.atomic.LongAccumulator(Math::max, 0);
	static final java.util.concurrent.atomic.LongAdder[] MAIN_OVER = {new java.util.concurrent.atomic.LongAdder(), new java.util.concurrent.atomic.LongAdder(), new java.util.concurrent.atomic.LongAdder()};

	static {
		Runtime.getRuntime().addShutdownHook(new Thread(() -> System.err.printf("TABLES main %d asks %.0f ms worst %.1f ms over 5/20/50 ms %d/%d/%d | background %d asks %.0f ms%n", MAIN_N.sum(), MAIN_NANOS.sum() / 1e6,
				MAIN_WORST.get() / 1e6, MAIN_OVER[0].sum(), MAIN_OVER[1].sum(), MAIN_OVER[2].sum(), BACK_N.sum(), BACK_NANOS.sum() / 1e6)));
	}

	static void took(long nanos) {
		BUILT++;
		BUILD_NANOS += nanos;
		if (Thread.currentThread().getName().equals("Server thread")) {
			MAIN_N.increment();
			MAIN_NANOS.add(nanos);
			MAIN_WORST.accumulate(nanos);
			for (int i = 0; i < 3; i++) {
				if (nanos > new long[]{5_000_000, 20_000_000, 50_000_000}[i]) MAIN_OVER[i].increment();
			}
		} else {
			BACK_N.increment();
			BACK_NANOS.add(nanos);
		}
	}

	/** {@link Box#next} of a cell the head is out of, or that goes straight up out of the box. */
	static final byte OUT = -1;

	final BlockGetter level;
	private final Inventory inventory;
	/** How far it can sprint-swim on its food (see Air#sprintBlocks). */
	final double sprintBlocks;
	private final Long2DoubleOpenHashMap memo = new Long2DoubleOpenHashMap();
	private final Kept kept;
	private final double limit;
	private AirField field;

	private AirField field() {
		if (field == null) {
			if (kept != null && !fromAbove) {
				field = kept.take(level, sprintBlocks > 0, limit);
			}
			if (field == null) {
				field = new AirField(level, sprintBlocks > 0, limit, fromAbove ? p -> up(p, sprintBlocks) : null);
				if (kept != null && !fromAbove) {
					field.shared = kept.read;
					kept.live(level, field);
				}
			}
		}
		return field;
	}

	/** A search done with it: for the next. */
	void giveBack() {
		if (kept != null && field != null && !fromAbove && level instanceof Snapshot) {
			kept.give(field);
		}
	}

	/** See {@link #fromAbove}. */
	private boolean fromAbove;

	public Escape(BlockGetter level, Inventory inventory, Air.Profile air) {
		this(level, inventory, air, null);
	}

	/** Using and adding to the boxes {@code kept} from before (on the live world: see {@link Kept}). */
	public Escape(BlockGetter level, Inventory inventory, Air.Profile air, Kept kept) {
		this.level = level;
		this.inventory = inventory;
		this.sprintBlocks = air.sprintBlocks();
		this.kept = kept;
		this.limit = air.full() >= Air.UNLIMITED ? 600 : Math.min(2000, (air.full() - Air.reserve(0)) / (Air.reserve(1) - Air.reserve(0)));
		memo.defaultReturnValue(Double.NaN);
	}

	/** For the same bot as {@code before}, in another world (see {@link EscapeAfter}). */
	Escape(BlockGetter level, Escape before) {
		this.level = level;
		this.inventory = before.inventory;
		this.sprintBlocks = before.sprintBlocks;
		this.kept = null;
		this.limit = before.limit;
		memo.defaultReturnValue(Double.NaN);
	}

	/** Draft: one field for the live world, asked on the server's thread, one handed from search to search. */
	public static final class Kept {
		private AirField live, spare;

		private synchronized AirField take(BlockGetter level, boolean sprints, double limit) {
			boolean copy = level instanceof Snapshot;
			AirField f = copy ? spare : live;
			if (copy) {
				spare = null;
			}
			if (f == null || f.sprints != sprints || f.limit != (float) limit || !f.still(level)) {
				return null;
			}
			f.level = level;
			return f;
		}

		private final AirField.Read read = new AirField.Read();

		private synchronized void live(BlockGetter level, AirField f) {
			if (!(level instanceof Snapshot)) {
				live = f;
			}
		}

		private synchronized void give(AirField f) {
			spare = f;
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
				boolean sprint = sprintBlocks >= 1 && Air.submerged(level, feet) && Air.submerged(level, n);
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
		AirField f = field();
		double t = f.ticks(cell);
		if (Double.isInfinite(t) || sprintBlocks <= 0 || sprint >= t * TOP_SPEED) {
			return t;
		}
		double total = 0;
		byte by;
		while ((by = f.next(cell)) != OUT) {
			Stroke m = Stroke.ALL.get(by);
			BlockPos to = m.from(cell);
			total += m.ticks(sprint >= m.blocks() && f.under(cell.getX(), cell.getY(), cell.getZ()) && f.under(to.getX(), to.getY(), to.getZ()));
			sprint -= m.blocks();
			cell = to;
		}
		return f.breathes(cell.getX(), cell.getY(), cell.getZ()) ? total : total + up(cell, Math.max(0, sprint));
	}

	/** Ticks out from {@code cell} by its field, the food lasting. */
	final float field(BlockPos cell) {
		return field().ticks(cell);
	}

	final double fieldAtLeast(BlockPos cell) {
		return Math.min(limit, field().ticks(cell));
	}

	final boolean stillOut(BlockPos cell, AfterRoute world) {
		AirField f = field();
		BlockPos p = cell;
		while (true) {
			if (shut(world, p) || shut(world, p.above())) {
				return false;
			}
			byte by = f.next(p);
			if (by == OUT) {
				return f.breathes(p.getX(), p.getY(), p.getZ()) ? Air.breathable(world, p) : !world.changedNear(p, 0, MAX_UP + 2);
			}
			Stroke m = Stroke.ALL.get(by);
			if (!m.pastCorners(p, q -> !shut(world, q))) {
				return false;
			}
			p = m.from(p);
		}
	}

	/** Changed by the route, and not open now. */
	private static boolean shut(AfterRoute world, BlockPos pos) {
		return world.changedNear(pos, 0, 0) && !LocalPathfinder.canBeIn(world, pos);
	}

	/** Does the bot fit in {@code cell}, feet and head, as this table's world has it? */
	final boolean fitsThere(BlockPos cell) {
		return field().fits(cell.getX(), cell.getY(), cell.getZ());
	}

	/** Is {@code cell} open, as this table's world has it: to hand where the bot fits in it, feet or head. */
	private boolean openThere(BlockPos cell) {
		return fitsThere(cell) || open(cell);
	}

	/**
	 * Ticks between two cells under water by the straightest way there is ({@link Stroke#between}), the food
	 * lasting. Infinite with something in the way both going two ways at once first and last (another as short
	 * may be free: it's not looked for).
	 */
	final double straight(BlockPos from, BlockPos to) {
		return free(from, to, true) || free(from, to, false) ? between(from, to) : Double.POSITIVE_INFINITY;
	}

	/** Ticks by the swim's moves from one cell to the other, the food lasting, with nothing between. */
	final double between(BlockPos from, BlockPos to) {
		return Stroke.between(to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ(), sprintBlocks > 0);
	}

	/** Gone stroke by stroke, each the longest (or the shortest) that's on a straightest way and has room. */
	private boolean free(BlockPos from, BlockPos to, boolean longest) {
		BlockPos at = from;
		double left = between(at, to);
		while (!at.equals(to)) {
			Stroke on = null;
			double after = 0;
			for (Stroke s : Stroke.ALL) {
				if (s.dx() * (to.getX() - at.getX()) < Math.abs(s.dx()) || s.dy() * (to.getY() - at.getY()) < Math.abs(s.dy())
						|| s.dz() * (to.getZ() - at.getZ()) < Math.abs(s.dz()) || on != null && longest == s.blocks() <= on.blocks()) {
					continue; // (not towards it, or no better than the one found)
				}
				double then = Stroke.between(to.getX() - at.getX() - s.dx(), to.getY() - at.getY() - s.dy(), to.getZ() - at.getZ() - s.dz(), sprintBlocks > 0);
				if (s.ticks(sprintBlocks > 0) + then <= left + 1e-6 && fitsThere(s.from(at)) && s.pastCorners(at, this::openThere)) {
					on = s;
					after = then;
				}
			}
			if (on == null) {
				return false;
			}
			at = on.from(at);
			left = after;
		}
		return true;
	}

	/** {@link #known}: the bot fits in there; its head's in water there. */
	static final int FITS = 1, WET_HEAD = 2, UNDER = 4;

	/** What this table has of {@code cell} without making a box for it: {@link #FITS}, {@link #WET_HEAD}, or -1 if it has none there. */
	final int known(BlockPos cell) {
		AirField f = field();
		int x = cell.getX(), y = cell.getY(), z = cell.getZ();
		if (!f.known(x, y, z) || (y & 15) == 15 && !f.known(x, y + 1, z)) {
			return -1;
		}
		return (f.fits(x, y, z) ? FITS : 0) | ((f.kind(x, y + 1, z) & AirField.WATER) != 0 ? WET_HEAD : 0) | (f.under(x, y, z) ? UNDER : 0);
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
		return LocalPathfinder.canBeIn(level, pos);
	}

	/** Ticks to dig this cell with the best tool (no penalties), or -1 if it can't or mustn't. */
	private int digTicks(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (!Worlds.loaded(level, pos) || !Guard.canBreak(level, pos, state) || Guard.isDangerous(state)) {
			return -1;
		}
		int ticks = BreakTimes.ticks(inventory, level, pos, state);
		return ticks == Integer.MAX_VALUE ? -1 : ticks;
	}
}
