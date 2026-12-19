package com.vale.helperbot.path;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectHeapPriorityQueue;
import net.minecraft.core.BlockPos;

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
	/** Ticks out of the cells that are out sooner than before, and the move each goes on by. */
	private final Long2FloatOpenHashMap sooner = new Long2FloatOpenHashMap();
	private final Long2ByteOpenHashMap next = new Long2ByteOpenHashMap();
	/** Cells whose neighbours are still to be gone through, the soonest out first. */
	private final ObjectHeapPriorityQueue<Entry> open = new ObjectHeapPriorityQueue<>();
	/** Some change may have taken a way out away. */
	private boolean closes;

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
			closes |= !open(c.pos()) || LocalPathfinder.isWater(world, c.pos()) && fillsPocket(c.pos());
		}
		for (long k : cells) {
			BlockPos p = BlockPos.of(k);
			if (!fits(p)) {
				continue;
			}
			if (Air.breathable(world, p)) {
				put(k, 0, OUT); // (air before too, maybe: it costs nothing)
				continue;
			}
			for (int m = 0; m < DX.length; m++) {
				BlockPos v = p.offset(DX[m], DY[m], DZ[m]);
				if (fits(v)) {
					float t = asBefore(v);
					if (t < Float.POSITIVE_INFINITY) {
						relax(p, k, t + move(p, v, m), (byte) m);
					}
				}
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

	@Override
	double along(BlockPos cell, double sprint) {
		double t = time(cell);
		if (Double.isInfinite(t) || sprintBlocks <= 0 || sprint >= t * TOP_SPEED) {
			return t;
		}
		double total = 0;
		while (time(cell) < asBefore(cell)) {
			int m = next.get(cell.asLong());
			if (m == OUT) {
				return total;
			}
			BlockPos to = cell.offset(DX[m], DY[m], DZ[m]);
			double blocks = Math.sqrt(DX[m] * DX[m] + DY[m] * DY[m] + DZ[m] * DZ[m]);
			total += swim(m, sprint >= blocks && wetHead(cell) && wetHead(to));
			sprint -= blocks;
			cell = to;
		}
		return Air.breathable(world, cell) ? total : total + before.along(cell, Math.max(0, sprint)); // on by the table's way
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
		if (closes && same == Float.POSITIVE_INFINITY && before.field(cell) < Float.POSITIVE_INFINITY) {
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
		for (int m = 0; m < DX.length; m++) {
			BlockPos v = u.offset(DX[m], DY[m], DZ[m]);
			long k = v.asLong();
			float t = e.ticks + move(v, u, m ^ 1);
			if (t < sooner.get(k) && fits(v) && !Air.breathable(world, v)) {
				relax(v, k, t, (byte) (m ^ 1));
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
		if (Air.breathable(world, cell)) {
			return 0;
		}
		float t = before.field(cell);
		return !closes || t == Float.POSITIVE_INFINITY || before.stillOut(cell, world) ? t : Float.POSITIVE_INFINITY;
	}

	/**
	 * The soonest way out from {@code from}, gone through from there, if it's sooner than {@code atMost}; the
	 * cells along it are known by it too. No further than the table itself looks to the side.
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
				return;
			}
			if (e.ticks > been.get(e.cell)) {
				continue;
			}
			BlockPos u = BlockPos.of(e.cell);
			if (Air.breathable(world, u)) {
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
					byte m = by.get(k);
					BlockPos back = u.offset(-DX[m], -DY[m], -DZ[m]);
					t += move(back, u, m);
					on = m;
					u = back;
				}
			}
			for (int m = 0; m < DX.length; m++) {
				BlockPos v = u.offset(DX[m], DY[m], DZ[m]);
				long k = v.asLong();
				float t = e.ticks + move(u, v, m);
				if (t < been.get(k) && Math.abs(v.getX() - from.getX()) <= REACH_SIDEWAYS && Math.abs(v.getZ() - from.getZ()) <= REACH_SIDEWAYS && fits(v)) {
					been.put(k, t);
					by.put(k, (byte) m);
					todo.enqueue(new Entry(t, k));
				}
			}
		}
	}

	/** The bot fits in there, feet and head. */
	private boolean fits(BlockPos cell) {
		return open(cell) && open(cell.above());
	}

	/** Ticks of move {@code m}, from {@code from} to {@code to}, sprinted where it may be, the food lasting. */
	private float move(BlockPos from, BlockPos to, int m) {
		return (float) swim(m, sprintBlocks > 0 && wetHead(from) && wetHead(to));
	}

	private static double swim(int m, boolean sprint) {
		return Air.swimTicks(Math.abs(DX[m]) + Math.abs(DZ[m]), Math.abs(DY[m]), 0, sprint);
	}

	private boolean wetHead(BlockPos cell) {
		return LocalPathfinder.isWater(world, cell.above());
	}
}
