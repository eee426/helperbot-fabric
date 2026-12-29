package com.vale.helperbot.bot;

import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The ground round the bot, a column at a time, as far as it could get on foot in the moments a fight looks ahead (see Footwork): how
 * high it stands there, going no more than a step up and a block down at a time, so it can always go back the way it came. Taken once
 * a tick and asked many times over. What may be stood on, and how high, is {@link Foothold}'s to say, as for any way: once a column where the ground is
 * as high all over it, and of the rest (stairs, beside a fence, a chest) at the very point the body would be.
 */
public final class Ground {
	/** Columns each way. */
	static final int AROUND = 8;
	/** Goes down no further than this at a time: it can jump back up. */
	private static final double DOWN = 1;
	private static final int SIZE = 2 * AROUND + 1;

	private final Level level;
	private final int x0, z0;
	/** Over that column the body's feet are no lower than {@link #low}, or it's in something or touches what hurts, and its head no higher than {@link #high}; infinite, not at all. */
	private final double[] low = new double[SIZE * SIZE], high = new double[SIZE * SIZE];
	/** What's at {@link #low} there may be stood on, in the middle of it at least. */
	private final boolean[] holds = new boolean[SIZE * SIZE];
	/** How high it is there goes by where over it the body is: to be asked at that point (see {@link Foothold#feetAt}). */
	private final boolean[] uneven = new boolean[SIZE * SIZE];

	public Ground(Level level, Foothold.Spot from) {
		this.level = level;
		BlockPos cell = from.cell();
		x0 = cell.getX() - AROUND;
		z0 = cell.getZ() - AROUND;
		java.util.Arrays.fill(low, Double.POSITIVE_INFINITY);
		boolean[] seen = new boolean[SIZE * SIZE];
		int[] queue = new int[SIZE * SIZE];
		int head = 0, tail = 0, start = AROUND * SIZE + AROUND;
		look(start, from.feet());
		holds[start] = true; // (it stands there now, whatever on: a magma block, say, to be got off)
		seen[start] = true;
		queue[tail++] = start;
		while (head < tail) {
			int i = queue[head++], cx = i / SIZE, cz = i % SIZE;
			if (!holds[i]) {
				continue;
			}
			for (int side = 0; side < 4; side++) {
				int nx = cx + (side == 0 ? 1 : side == 1 ? -1 : 0), nz = cz + (side == 2 ? 1 : side == 3 ? -1 : 0), n = nx * SIZE + nz;
				if (nx >= 0 && nz >= 0 && nx < SIZE && nz < SIZE && !seen[n]) {
					seen[n] = true;
					look(n, low[i]);
					queue[tail++] = n;
				}
			}
		}
	}

	/** That column, come to from ground as high as {@code y}. */
	private void look(int i, double y) {
		int x = x0 + i / SIZE, z = z0 + i % SIZE, cy = (int) Math.floor(y + 1e-4);
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		high[i] = Double.POSITIVE_INFINITY;
		for (int by = cy + 3; by >= cy - 2; by--) {
			BlockState state = level.getBlockState(at.set(x, by, z));
			boolean empty = BlockTable.empty(state, level, at), wet = BlockTable.water(state), water = empty && wet, bad = BlockTable.dangerous(state) || Guard.isNoStep(state);
			if (empty && !wet && !bad) {
				continue;
			}
			// (Over its head too: there may be room beside it. With water in it, stairs say, it's dry on top and wet lower down.)
			uneven[i] |= !empty && !bad && (wet || !BlockTable.level(level, at));
			double top = by + (water ? 1 : Math.max(bad ? 1 : 0, BlockTable.top(state, level, at))); // (in water it goes by other rules: it keeps out)
			if (by >= cy + 1 && top > y + GameFacts.STEP_HEIGHT) {
				high[i] = by;
				continue;
			}
			low[i] = top;
			BlockPos feet = BlockPos.containing(x, top + 1e-4, z);
			holds[i] = !bad && !water && Math.abs(Foothold.floorHeight(level, feet) - top) < 1e-3;
			return;
		}
		low[i] = cy - 2; // (a long way down: nothing in the way as far as it goes)
	}

	private int column(int x, int z) {
		int cx = x - x0, cz = z - z0;
		return cx < 0 || cz < 0 || cx >= SIZE || cz >= SIZE ? -1 : cx * SIZE + cz;
	}

	/**
	 * How high the feet are with the middle of the body there, come from a height of {@code y}; NaN: it can't be there. The middle over
	 * ground it can stand on, no part of it where something is in the way or hurts; the rest may hang over the edge.
	 */
	public double at(double x, double z, double y) {
		int middle = column((int) Math.floor(x), (int) Math.floor(z));
		if (middle < 0 || !holds[middle] || !uneven[middle] && (low[middle] - y > GameFacts.STEP_HEIGHT || y - low[middle] > DOWN)) {
			return Double.NaN;
		}
		double feet = low[middle], head = Double.POSITIVE_INFINITY, touches = feet, half = GameFacts.PLAYER_WIDTH / 2;
		int bx = (int) Math.floor(x + half), bz = (int) Math.floor(z + half);
		for (int cx = (int) Math.floor(x - half); cx <= bx; cx++) {
			for (int cz = (int) Math.floor(z - half); cz <= bz; cz++) {
				int c = column(cx, cz);
				if (c < 0) {
					return Double.NaN;
				}
				if (uneven[c]) {
					return Foothold.feetAt(level, x, z, y, DOWN);
				}
				touches = Math.max(touches, low[c]);
				head = Math.min(head, high[c]);
				if (holds[c]) {
					feet = Math.max(feet, low[c]);
				}
			}
		}
		// (Up on the highest it's over; what's higher than that is in the way, or hurts.)
		return touches > feet || feet - y > GameFacts.STEP_HEIGHT || feet + GameFacts.PLAYER_HEIGHT > head ? Double.NaN : feet;
	}

	/** A mob could come at it over that column on foot, as far as is known: beyond the edge of this nothing is. */
	boolean open(double x, double z) {
		int c = column((int) Math.floor(x), (int) Math.floor(z));
		return c < 0 || holds[c];
	}
}
