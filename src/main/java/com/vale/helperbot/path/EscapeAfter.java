package com.vale.helperbot.path;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectHeapPriorityQueue;
import com.vale.helperbot.path.moves.Stroke;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

/**
 * {@link Escape} in the world a route leaves ({@link AfterRoute}): the table of the world before, which
 * every route shares, with only what the route's changes make different worked out again. From each block
 * it changed, the cells that get out sooner by it are gone through outwards, till none does; no further
 * than it's asked about. What's dug is a block like any other: through the floor, a wall or the sea bed,
 * it's a way out if there's air there and a way to it.
 *
 * <p>A change can also take a way out away (a block laid in it, water let into a pocket of air). Where the
 * table's way goes through one, the way out is looked for from there, in the world as it is by then.
 *
 * <p>It used to be one hole the route had dropped in by, the last, kept with each node, and the way back
 * to it by the straight line, whatever was between: with rock between, a route went where the breath
 * wouldn't bring it back from (RG6), and an opening dug from the side wasn't one (RG7).
 */
final class EscapeAfter extends Escape {
	private record Entry(float ticks, long cell) implements Comparable<Entry> {
		@Override
		public int compareTo(Entry o) {
			return Float.compare(ticks, o.ticks);
		}
	}

	private final Escape before;
	private final AfterRoute world;
	/** Ticks out of the cells that are out sooner than before, and the stroke each goes on by. */
	private final Long2FloatOpenHashMap sooner = new Long2FloatOpenHashMap();
	private final Long2ByteOpenHashMap next = new Long2ByteOpenHashMap();
	/** Cells whose neighbours are still to be gone through, the soonest out first. */
	private final ObjectHeapPriorityQueue<Entry> open = new ObjectHeapPriorityQueue<>();
	/** The water it didn't touch that's a move from what the route opened: whatever way out it made is by one of these. */
	private final java.util.List<BlockPos> gates = new java.util.ArrayList<>();
	/** With the feet or the head in what the route opened: a way out that wasn't there before goes by one of these, or past it as a corner. */
	private final java.util.List<BlockPos> opened = new java.util.ArrayList<>();
	/** Some change may have taken a way out away. */
	private boolean closes;
	/** Cells gone through from already (see {@link #lookFrom}): what that found is in {@link #sooner}, and nothing is if it found nothing. */
	private final LongOpenHashSet looked = new LongOpenHashSet();
	/** What looking from other cells, and finding nothing, says of the cells gone through: no way out of them is sooner (see {@link #learn}). */
	private final Long2FloatOpenHashMap learnt = new Long2FloatOpenHashMap();

	EscapeAfter(Escape before, AfterRoute world) {
		super(world, before);
		this.before = before;
		this.world = world;
		sooner.defaultReturnValue(Float.POSITIVE_INFINITY);
		LongOpenHashSet cells = new LongOpenHashSet();
		for (Changes c = world.changes; c != null; c = c.next()) {
			// With the feet in it, or the head.
			cells.add(c.pos().asLong());
			cells.add(c.pos().below().asLong());
			if (open(c.pos())) {
				opened.add(c.pos());
				opened.add(c.pos().below());
			}
			closes |= !open(c.pos()) || LocalPathfinder.isWater(world, c.pos()) && fillsPocket(c.pos());
		}
		for (long k : cells) {
			BlockPos p = BlockPos.of(k);
			if (!fits(p)) {
				continue;
			}
			for (Stroke m : Stroke.ALL) {
				BlockPos v = m.from(p);
				if (!cells.contains(v.asLong()) && fits(v) && wetHead(v) && m.pastCorners(p, this::open) && !gates.contains(v)) {
					gates.add(v);
				}
			}
			if (breath(p)) {
				put(k, 0, OUT); // (air before too, maybe: it costs nothing)
				continue;
			}
			for (Stroke m : Stroke.ALL) {
				byBefore(p, m);
			}
		}
		// Between cells it left as they were, past a corner it cleared.
		for (Changes c = world.changes; c != null; c = c.next()) {
			if (open(c.pos())) {
				for (Stroke m : Stroke.ALL) {
					for (Vec3i corner : m.corners()) {
						byBefore(c.pos().subtract(corner), m);
					}
				}
			}
		}
	}

	/** On from {@code p} by {@code m}, and out from there as before. */
	private void byBefore(BlockPos p, Stroke m) {
		BlockPos v = m.from(p);
		if (fits(p) && fits(v) && m.pastCorners(p, this::open)) {
			float t = asBefore(v);
			if (t < Float.POSITIVE_INFINITY) {
				relax(p, p.asLong(), t + move(p, v, m), (byte) m.index());
			}
		}
	}

	/** Water at {@code pos} takes away air that was there before the route: in it, or under it, down through open cells. */
	private boolean fillsPocket(BlockPos pos) {
		for (int i = 0; i <= Air.POCKET_HEIGHT; i++, pos = pos.below()) {
			if (LocalPathfinder.isPassable(before.level, pos)) {
				return true;
			}
			if (i > 0 && !LocalPathfinder.isPassable(world, pos)) {
				return false;
			}
		}
		return false;
	}

	/**
	 * In open water the way out is straight, to the surface or to what the route opened: then that's all
	 * there is to it (a lid over a sea and a hole dug in it: all the water round each hole was gone through,
	 * as deep as each dive, for what the straight way says to the tick). Else by the field.
	 */
	@Override
	public double ticks(BlockPos feet) {
		double before = this.before.ticks(feet), least = before;
		BlockPos by = null;
		if (world.changedNear(feet, 1, 1)) {
			return super.ticks(feet);
		}
		for (BlockPos g : gates) {
			double t = straightTo(feet, g);
			if (t < least) {
				least = t;
				by = g;
			}
		}
		boolean known = by == null ? !closes : sprintBlocks >= least * TOP_SPEED || sprintBlocks <= 0;
		if (known && (by == null || this.before.straight(feet, by) + time(by) <= least + 0.001)) {
			return least;
		}
		return super.ticks(feet);
	}

	/** No way out of {@code cell} is sooner than this, what's in between left out: to hand, where {@link #ticks} may not be. */
	double atLeast(BlockPos cell) {
		if (world.changedNear(cell, 1, 1)) {
			return super.ticks(cell);
		}
		double t = before.ticks(cell);
		for (BlockPos g : gates) {
			t = Math.min(t, straightTo(cell, g));
		}
		return t;
	}

	/** Out of {@code cell} by the opening {@code gate}, with nothing in between. */
	private double straightTo(BlockPos cell, BlockPos gate) {
		return between(cell, gate) + time(gate);
	}

	@Override
	double along(BlockPos cell, double sprint) {
		double t = time(cell);
		if (Double.isInfinite(t) || sprintBlocks <= 0 || sprint >= t * TOP_SPEED) {
			return t;
		}
		double total = 0;
		while (time(cell) < asBefore(cell)) {
			byte by = next.get(cell.asLong());
			if (by == OUT) {
				return total;
			}
			Stroke m = Stroke.ALL.get(by);
			BlockPos to = m.from(cell);
			total += m.ticks(sprint >= m.blocks() && under(cell) && under(to));
			sprint -= m.blocks();
			cell = to;
		}
		return breath(cell) ? total : total + before.along(cell, Math.max(0, sprint)); // on by the table's way
	}

	/** Ticks out from a cell, the food lasting (see Escape#field). */
	private float time(BlockPos cell) {
		if (!fits(cell)) {
			return Float.POSITIVE_INFINITY; // (nor would going through all the rest ever come to it)
		}
		long k = cell.asLong();
		float same = asBefore(cell);
		while (!open.isEmpty() && open.first().ticks < Math.min(same, sooner.get(k))) {
			goOn(open.dequeue());
		}
		if (closes && same == Float.POSITIVE_INFINITY && before.field(cell) < Float.POSITIVE_INFINITY && learnt.get(k) < sooner.get(k) && looked.add(k)) {
			lookFrom(cell, sooner.get(k));
		}
		return Math.min(same, sooner.get(k));
	}

	/** The neighbours of a cell just settled: which of them get out sooner by it. */
	private void goOn(Entry e) {
		if (e.ticks > sooner.get(e.cell)) {
			return; // since then it's got sooner still
		}
		BlockPos u = BlockPos.of(e.cell);
		for (Stroke m : Stroke.ALL) {
			BlockPos v = m.from(u);
			long k = v.asLong();
			float t = e.ticks + move(v, u, m.back());
			if (t < sooner.get(k) && fits(v) && m.pastCorners(u, this::open) && !breath(v)) {
				relax(v, k, t, (byte) m.back().index());
			}
		}
	}

	private void relax(BlockPos cell, long k, float t, byte by) {
		if (t < sooner.get(k) && t < asBefore(cell)) {
			put(k, t, by);
		}
	}

	private void put(long k, float t, byte by) {
		sooner.put(k, t);
		next.put(k, by);
		open.enqueue(new Entry(t, k));
	}

	/** Out as before, by the table's own way, if that's still there in this world; else infinite. */
	private float asBefore(BlockPos cell) {
		if (!fits(cell)) {
			return Float.POSITIVE_INFINITY;
		}
		if (breath(cell)) {
			return 0;
		}
		float t = before.field(cell);
		return !closes || t == Float.POSITIVE_INFINITY || before.stillOut(cell, world) ? t : Float.POSITIVE_INFINITY;
	}

	/**
	 * The soonest way out from {@code from}, gone through from there, if it's sooner than {@code atMost}; the
	 * cells along it are known by it too. No further than the table itself looks to the side. An A*, by what's
	 * left at the least ({@link #leftAtLeast}).
	 */
	private void lookFrom(BlockPos from, float atMost) {
		Long2FloatOpenHashMap been = new Long2FloatOpenHashMap();
		been.defaultReturnValue(Float.POSITIVE_INFINITY);
		Long2ByteOpenHashMap by = new Long2ByteOpenHashMap();
		ObjectHeapPriorityQueue<Entry> todo = new ObjectHeapPriorityQueue<>();
		been.put(from.asLong(), 0);
		todo.enqueue(new Entry(0, from.asLong()));
		while (!todo.isEmpty()) {
			Entry e = todo.dequeue();
			if (e.ticks >= atMost) {
				break;
			}
			BlockPos u = BlockPos.of(e.cell);
			float so = been.get(e.cell);
			if (e.ticks > so + leftAtLeast(u)) {
				continue; // since then it's got there sooner
			}
			if (breath(u)) {
				float t = 0;
				byte on = OUT;
				while (true) {
					long k = u.asLong();
					if (t < sooner.get(k)) {
						put(k, t, on);
					}
					if (u.equals(from)) {
						return;
					}
					Stroke m = Stroke.ALL.get(by.get(k));
					BlockPos back = m.back().from(u);
					t += move(back, u, m);
					on = (byte) m.index();
					u = back;
				}
			}
			for (Stroke m : Stroke.ALL) {
				BlockPos v = m.from(u);
				long k = v.asLong();
				float t = so + move(u, v, m);
				if (t < been.get(k) && Math.abs(v.getX() - from.getX()) <= REACH_SIDEWAYS && Math.abs(v.getZ() - from.getZ()) <= REACH_SIDEWAYS && fits(v) && m.pastCorners(u, this::open)) {
					been.put(k, t);
					by.put(k, (byte) m.index());
					float least = t + leftAtLeast(v);
					if (least < atMost) {
						todo.enqueue(new Entry(least, k));
					}
				}
			}
		}
		learn(from, atMost, been);
	}

	/**
	 * No way out of {@code from} is sooner than {@code atMost}: so from a cell it got to on the way none is sooner
	 * than that less the way there, but for ways out further off than it looked.
	 */
	private void learn(BlockPos from, float atMost, Long2FloatOpenHashMap been) {
		for (var e : been.long2FloatEntrySet()) {
			long k = e.getLongKey();
			int off = Math.max(Math.abs(BlockPos.getX(k) - from.getX()), Math.abs(BlockPos.getZ(k) - from.getZ()));
			float least = (float) Math.min(atMost - e.getFloatValue(), (REACH_SIDEWAYS + 1 - off) / TOP_SPEED);
			if (least > learnt.get(k)) {
				learnt.put(k, least);
			}
		}
	}

	/**
	 * No way out of {@code cell} is sooner than this: one there was before, or to what the route opened with
	 * nothing in between, or what looking from elsewhere said. (Not by the table alone: what the route opened
	 * isn't in it, and a way by that would be missed.)
	 */
	private float leftAtLeast(BlockPos cell) {
		double t = before.fieldAtLeast(cell);
		for (int i = 0; i < opened.size() && t > 0; i++) {
			t = Math.min(t, between(cell, opened.get(i)));
		}
		return Math.max((float) t, learnt.get(cell.asLong()));
	}

	/** For the check (see LocalPathfinder#checkWayUp): the soonest way out, gone through from {@code from} with nothing known beforehand; infinite past {@code atMost}. */
	static double goneThrough(AfterRoute world, BlockPos from, boolean sprints, double atMost) {
		java.util.function.Predicate<BlockPos> open = p -> LocalPathfinder.isPassable(world, p) || LocalPathfinder.isOpenWater(world, p);
		Long2FloatOpenHashMap been = new Long2FloatOpenHashMap();
		been.defaultReturnValue(Float.POSITIVE_INFINITY);
		ObjectHeapPriorityQueue<Entry> todo = new ObjectHeapPriorityQueue<>();
		been.put(from.asLong(), 0);
		todo.enqueue(new Entry(0, from.asLong()));
		while (!todo.isEmpty() && todo.first().ticks <= atMost + 0.01) {
			Entry e = todo.dequeue();
			BlockPos u = BlockPos.of(e.cell);
			if (e.ticks > been.get(e.cell)) {
				continue;
			}
			if (Air.breathable(world, u)) {
				return e.ticks;
			}
			for (Stroke m : Stroke.ALL) {
				BlockPos v = m.from(u);
				if (!open.test(v) || !open.test(v.above()) || !m.pastCorners(u, open)) {
					continue;
				}
				float t = e.ticks + (float) m.ticks(sprints && Air.submerged(world, u) && Air.submerged(world, v));
				if (t < been.get(v.asLong())) {
					been.put(v.asLong(), t);
					todo.enqueue(new Entry(t, v.asLong()));
				}
			}
		}
		return Double.POSITIVE_INFINITY;
	}

	/** The bot fits in there, feet and head. */
	private boolean fits(BlockPos cell) {
		// (Where the route changed nothing, as the table before has it, if it's been made there.)
		int known = world.changedNear(cell, 1, 1) ? -1 : before.known(cell);
		return known >= 0 ? (known & FITS) != 0 : open(cell) && open(cell.above());
	}

	/** The head can breathe there, the bot fitting in (see Air#breathable). */
	private boolean breath(BlockPos cell) {
		return !wetHead(cell) && Air.breathable(world, cell);
	}

	/** Ticks of {@code m}, from {@code from} to {@code to}, sprinted where it may be, the food lasting. */
	private float move(BlockPos from, BlockPos to, Stroke m) {
		return (float) m.ticks(sprintBlocks > 0 && under(from) && under(to));
	}

	private boolean wetHead(BlockPos cell) {
		int known = world.changedNear(cell, -1, 1) ? -1 : before.known(cell);
		return known >= 0 ? (known & WET_HEAD) != 0 : Air.headUnder(world, cell);
	}

	/** Fully under water (see Air#submerged), as {@link #wetHead}. */
	private boolean under(BlockPos cell) {
		int known = world.changedNear(cell, 0, 1) ? -1 : before.known(cell);
		return known >= 0 ? (known & UNDER) != 0 : Air.submerged(world, cell);
	}
}
