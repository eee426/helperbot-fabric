package com.vale.helperbot.bot;

import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.BodyBox;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.moves.OnFoot;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Getting about on foot tick by tick, wherever over a column the body is, for the moments a fight looks ahead (see Footwork): where a tick
 * that way takes it, on the ground, up a jump or down off an edge (see {@link #go}). For that it keeps the ground round the bot, a column
 * at a time, looked at once a tick and asked many times over.
 *
 * <p>Which column can be got into from which, by a step, a jump or a drop, is {@link OnFoot}'s to say, as for any way, and what may be
 * stood on, and how high, {@link Foothold}'s: once a column where the ground is as high all over it, and of the rest
 * (stairs, beside a fence, a chest) at the very point the body would be.
 */
public final class Ground {
	/** Columns each way. */
	static final int AROUND = 8;
	/** Goes down no further than this at a time: it can jump back up. */
	private static final double DOWN = 1;
	private static final int SIZE = 2 * AROUND + 1;
	/** This near a height it's at it. */
	private static final double AT = 1e-4;

	private final Level level;
	private final int x0, z0;
	/** Over that column the body's feet are no lower than {@link #low}, or it's in something or touches what hurts, and its head no higher than {@link #high}; infinite, not at all. */
	private final double[] low = new double[SIZE * SIZE], high = new double[SIZE * SIZE];
	/** It can get there and stand there, in the middle of it at least: in that cell. */
	private final BlockPos[] holds = new BlockPos[SIZE * SIZE];
	/** How high it is there goes by where over it the body is: to be asked at that point (see {@link Foothold#feetAt}). */
	private final boolean[] uneven = new boolean[SIZE * SIZE];
	/** The column it's looked round from. */
	private static final int START = AROUND * SIZE + AROUND;
	/** Something holds it up now. */
	private final boolean stands;

	/** Round a body whose feet are at that point, on the ground or in the air no higher over it than a jump. */
	public Ground(Level level, double x, double y, double z) {
		this.level = level;
		Foothold.Spot from = Foothold.spot(level, x, y, z);
		BlockPos cell = from.cell();
		double feet = from.feet();
		OnFoot.Around cells = cells(level, cell.getY() - 2 * AROUND);
		stands = BodyBox.stands(level, x, y, z);
		if (!stands) {
			while (cell != null && !((feet = cells.floor(cell)) <= y)) {
				cell = y - cell.getY() < GameFacts.JUMP_HEIGHT + DOWN ? cell.below() : null;
			}
		}
		x0 = from.cell().getX() - AROUND;
		z0 = from.cell().getZ() - AROUND;
		java.util.Arrays.fill(low, Double.POSITIVE_INFINITY);
		if (cell == null) {
			return; // (nothing under it: there's no telling where it will come down)
		}
		OnFoot beside = new OnFoot();
		int[] queue = new int[SIZE * SIZE];
		int head = 0, tail = 0;
		look(START, feet);
		low[START] = feet;
		holds[START] = cell; // (it stands there now, whatever on: a magma block, say, to be got off)
		queue[tail++] = START;
		while (head < tail) {
			int i = queue[head++], cx = i / SIZE, cz = i % SIZE;
			for (int way = 0; way < 9; way++) {
				int dx = way / 3 - 1, dz = way % 3 - 1, nx = cx + dx, nz = cz + dz, n = nx * SIZE + nz;
				if (nx < 0 || nz < 0 || nx >= SIZE || nz >= SIZE || holds[n] != null) {
					continue;
				}
				boolean gets = beside.into(cells, holds[i], low[i], dx, dz);
				if (gets || Double.isInfinite(low[n])) {
					look(n, low[i]);
				}
				if (gets) {
					low[n] = beside.feet;
					holds[n] = beside.to;
					queue[tail++] = n;
				}
			}
		}
	}

	/** The world as it is, for one that goes down no further than {@link #DOWN} at a time. */
	private static OnFoot.Around cells(Level level, int lowest) {
		return new OnFoot.Around() {
			@Override
			public BlockGetter level() {
				return level;
			}

			@Override
			public double floor(BlockPos c) {
				double floor = Foothold.floorHeight(level, c);
				return Double.isNaN(floor) || BlockTable.water(level, c) ? Double.NaN : floor; // (in water it goes by other rules: it keeps out)
			}

			@Override
			public boolean passable(BlockPos c) {
				return Foothold.isPassable(level, c);
			}

			@Override
			public boolean mayDrop(double blocks, BlockPos to) {
				return blocks <= DOWN + AT;
			}

			@Override
			public int lowest() {
				return lowest;
			}
		};
	}

	/** What's in that column, for a body come to its edge with its feet at {@code y}. */
	private void look(int i, double y) {
		int x = x0 + i / SIZE, z = z0 + i % SIZE, cy = (int) Math.floor(y + AT);
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		high[i] = Double.POSITIVE_INFINITY;
		uneven[i] = false;
		for (int by = cy + 4; by >= cy - 2; by--) {
			BlockState state = level.getBlockState(at.set(x, by, z));
			boolean empty = BlockTable.empty(state, level, at), wet = BlockTable.water(state), water = empty && wet, bad = BlockTable.dangerous(state) || Guard.isNoStep(state);
			if (empty && !wet && !bad) {
				continue;
			}
			// (Over its head too: there may be room beside it. With water in it, stairs say, it's dry on top and wet lower down.)
			uneven[i] |= !empty && !bad && (wet || !BlockTable.level(level, at));
			double top = by + (water ? 1 : Math.max(bad ? 1 : 0, BlockTable.top(state, level, at))); // (in water it goes by other rules: it keeps out)
			if (by >= cy + 1 && top > y + GameFacts.JUMP_HEIGHT) {
				high[i] = by;
				continue;
			}
			low[i] = top;
			return;
		}
		low[i] = cy - 2; // (a long way down: nothing in the way as far as it goes)
	}

	private int column(double x, double z) {
		int cx = (int) Math.floor(x) - x0, cz = (int) Math.floor(z) - z0;
		return cx < 0 || cz < 0 || cx >= SIZE || cz >= SIZE ? -1 : cx * SIZE + cz;
	}

	/** Where the body is while it's thought ahead: its feet, its speed up while it's in the air, and how high the ground is under it. */
	public static final class At {
		public double x, y, z, up, ground;

		public At set(double x, double y, double z, double up, double ground) {
			this.x = x;
			this.y = y;
			this.z = z;
			this.up = up;
			this.ground = ground;
			return this;
		}

		At set(At a) {
			return set(a.x, a.y, a.z, a.up, a.ground);
		}
	}

	/** There's ground under it, no further down than it may jump and drop. */
	boolean known() {
		return holds[START] != null;
	}

	/** {@code at} is where the body is now, going up at {@code up}. */
	public void from(At at, double x, double y, double z, double up) {
		double under = stands ? y : over(x, z, low[START]);
		at.set(x, y, z, stands ? 0 : up, Double.isNaN(under) ? low[START] : under);
	}

	/**
	 * A tick from there by so much across: that far, a step up or down with it; at the side of what takes a jump, up beside it till its feet
	 * are over that; past an edge, falling. As the body then goes (see Body#walk), its fall and its jump by the one rule for both (see
	 * GameFacts#inAir). False, and not moved: there's no going there on foot. (In the air it goes on up or down all the same.)
	 */
	public boolean go(double dx, double dz, At at) {
		boolean stands = at.up <= 0 && at.y <= at.ground + AT;
		if (stands && dx == 0 && dz == 0) {
			return true;
		}
		double x = at.x + dx, z = at.z + dz, to = over(x, z, at.ground);
		boolean climbs = to > at.y + (stands ? GameFacts.STEP_HEIGHT : AT);
		if (Double.isNaN(to) || climbs && (stands ? !room(at.x, at.z, to) : at.up <= 0)) {
			if (stands) {
				return false;
			}
			x = at.x;
			z = at.z;
			to = at.ground;
			climbs = false;
		}
		if (stands && climbs) {
			at.up = GameFacts.JUMP_VELOCITY;
		}
		if (at.up > 0) {
			at.y = climbs ? Math.min(at.y + at.up, to) : at.y + at.up;
			at.up = GameFacts.inAir(at.up);
			if (at.y < to - AT) {
				return true; // (not up there yet)
			}
		} else if (at.y > to + AT) {
			at.up = GameFacts.inAir(at.up);
			at.y = Math.max(to, at.y + at.up);
		}
		at.x = x;
		at.z = z;
		at.ground = to;
		if (at.y <= to + AT) {
			at.y = to;
			at.up = 0;
		}
		return true;
	}

	/**
	 * How high the feet come to rest with the middle of the body there, come from ground as high as {@code y} by a step, a jump or a drop; NaN: it
	 * can't be there. Some of it over ground it can get onto, no part of it where something is in the way or hurts; the rest may hang over the edge.
	 */
	private double over(double x, double z, double y) {
		double feet = Double.NEGATIVE_INFINITY, head = Double.POSITIVE_INFINITY, touches = feet, half = GameFacts.PLAYER_WIDTH / 2;
		int bx = (int) Math.floor(x + half), bz = (int) Math.floor(z + half);
		for (int cx = (int) Math.floor(x - half); cx <= bx; cx++) {
			for (int cz = (int) Math.floor(z - half); cz <= bz; cz++) {
				int c = column(cx, cz);
				if (c < 0) {
					return Double.NaN;
				}
				if (uneven[c]) {
					return Foothold.feetAt(level, x, z, y, GameFacts.JUMP_HEIGHT, DOWN);
				}
				touches = Math.max(touches, low[c]);
				head = Math.min(head, high[c]);
				if (holds[c] != null) {
					feet = Math.max(feet, low[c]);
				}
			}
		}
		// (Up on the highest it's over; what's higher than that is in the way, or hurts.)
		return touches > feet || feet - y > GameFacts.JUMP_HEIGHT || y - feet > DOWN + AT || feet + GameFacts.PLAYER_HEIGHT > head ? Double.NaN : feet;
	}

	/** It could rise to there where it is: nothing over it, wherever over a column it is. */
	private boolean room(double x, double z, double y) {
		return BodyBox.fits(level, x, y, z);
	}

	/** A mob could come at it over that column on foot, as far as is known: beyond the edge of this nothing is. */
	boolean open(double x, double z) {
		int c = column(x, z);
		return c < 0 || holds[c] != null;
	}
}
