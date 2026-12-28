package com.vale.helperbot.path;

import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

/**
 * The body as it is, a box {@link GameFacts#PLAYER_WIDTH} across and {@link GameFacts#PLAYER_HEIGHT} high, against the
 * blocks' own collision boxes: does it fit there, what holds it up, which cell is it in. One sum for the body where it
 * really is and for a plan where it will be (the middle of a cell), in any world. It never asks what kind of block it
 * is: a shape no one thought of, another mod's, is worked out like any other.
 *
 * <p>A shape that reaches out of its own cell sideways or down is only seen in that cell: looking for them would take nine
 * columns for one. Of the game's own that's the arm of a piston, always inside the piston behind it, and a pitcher crop,
 * a sixteenth down into the dip of its farmland. Up out of it, as a fence, is seen.
 *
 * <p>Only the box against the blocks goes in here. What must not be stood on or in for other reasons (it hurts, it's a
 * door) is {@link Foothold}'s and Guard's to say; water, afloat and breath, {@link Air}'s.
 */
public final class BodyBox {
	private BodyBox() {
	}

	private static final double HALF = GameFacts.PLAYER_WIDTH / 2;
	/** This little into a box is touching it, not being in it: the game's own measure (VoxelShape's). */
	private static final double TOUCH = 1e-7;
	/** Feet this little under the top of a cell are in the one above: what's right under it holds them up, not quite. */
	private static final double NEXT_CELL = 0.01;

	/** No block is in the way of the body, its feet at this point. */
	public static boolean fits(BlockGetter level, double x, double y, double z) {
		return clear(level, x, y, z, y);
	}

	/** The box, its bottom at {@code y}, meets no block; the feet are at {@code feet}, which a few blocks go by (see {@link BlockTable#boxes}). */
	private static boolean clear(BlockGetter level, double x, double y, double z, double feet) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		// (From a block lower: a fence reaches half a block up out of its cell.)
		for (int by = (int) Math.floor(y + TOUCH) - 1; by <= (int) Math.floor(y + GameFacts.PLAYER_HEIGHT - TOUCH); by++) {
			for (int bx = (int) Math.floor(x - HALF + TOUCH); bx <= (int) Math.floor(x + HALF - TOUCH); bx++) {
				for (int bz = (int) Math.floor(z - HALF + TOUCH); bz <= (int) Math.floor(z + HALF - TOUCH); bz++) {
					double[] b = BlockTable.boxes(level, at.set(bx, by, bz), feet);
					for (int i = 0; i < b.length; i += 6) {
						if (over(b, i, x - bx, z - bz) && by + b[i + 1] < y + GameFacts.PLAYER_HEIGHT - TOUCH && by + b[i + 4] > y + TOUCH) {
							return false;
						}
					}
				}
			}
		}
		return true;
	}

	/** Something holds the body up, its feet at this height: a block within {@link Foothold#ON_GROUND} under them. */
	public static boolean stands(BlockGetter level, double x, double y, double z) {
		return !clear(level, x, y - Foothold.ON_GROUND, z, y);
	}

	/**
	 * How high the feet are in cell {@code c} when the body, over this point of it, has come down on what's there: on the
	 * highest face under it, of a block of these, with room for the body on top (the other blocks are in the way as they are).
	 * NaN: nothing holds the feet in this cell, or there's no room.
	 */
	public static double rest(BlockGetter level, BlockPos c, double x, double z, Predicate<BlockState> on) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		double best = Double.NaN;
		for (int by = c.getY() - 1; by <= c.getY(); by++) {
			for (int bx = (int) Math.floor(x - HALF + TOUCH); bx <= (int) Math.floor(x + HALF - TOUCH); bx++) {
				for (int bz = (int) Math.floor(z - HALF + TOUCH); bz <= (int) Math.floor(z + HALF - TOUCH); bz++) {
					double[] b = BlockTable.boxes(level, at.set(bx, by, bz), c.getY()); // (feet in this cell: over all of the one below)
					if (b.length > 0 && !on.test(level.getBlockState(at))) {
						continue;
					}
					for (int i = 0; i < b.length; i += 6) {
						double top = by + b[i + 4];
						if (over(b, i, x - bx, z - bz) && (int) Math.floor(top + NEXT_CELL) == c.getY() && !(top <= best) && fits(level, x, top, z)) {
							best = top;
						}
					}
				}
			}
		}
		return best;
	}

	// ---- in the middle of a cell, where plans have it: by what the table keeps of each block ----

	/**
	 * Of these boxes, those a body over the middle of the cell is over: how far up each begins and ends, two numbers each.
	 * A hole in the top that a walk carries it over is no hole here (a cauldron, a hopper): it's stood on as high as its rim.
	 */
	static double[] middleOf(double[] b) {
		double top = 0;
		double[] middle = new double[b.length / 3];
		int n = 0;
		for (int i = 0; i < b.length; i += 6) {
			top = Math.max(top, b[i + 4]);
			if (over(b, i, 0.5, 0.5)) {
				middle[n++] = b[i + 1];
				middle[n++] = b[i + 4];
			}
		}
		double step = GameFacts.WALK_SPEED / 2;
		if (top > highest(middle, n) && heldAt(b, top, step, 0) && heldAt(b, top, -step, 0) && heldAt(b, top, 0, step) && heldAt(b, top, 0, -step)) {
			return new double[] {0, top};
		}
		return n == middle.length ? middle : java.util.Arrays.copyOf(middle, n);
	}

	private static double highest(double[] middle, int n) {
		double top = 0;
		for (int i = 1; i < n; i += 2) {
			top = Math.max(top, middle[i]);
		}
		return top;
	}

	/** This far off the middle, something holds it up as high as {@code top}. */
	private static boolean heldAt(double[] b, double top, double dx, double dz) {
		for (int i = 0; i < b.length; i += 6) {
			if (b[i + 4] == top && over(b, i, 0.5 + dx, 0.5 + dz)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * {@link #rest} in the middle of the cell, by this cell and the one below it alone, their blocks in hand: if there's room
	 * higher up is still to be asked.
	 */
	public static double legsRest(BlockGetter level, BlockPos c, BlockState inCell, BlockPos below, BlockState underCell) {
		double[] in = BlockTable.middle(inCell, level, c, c.getY()), under = BlockTable.middle(underCell, level, below, c.getY());
		double best = Double.NaN;
		for (int i = 1; i < in.length; i += 2) {
			double top = in[i];
			if (top + NEXT_CELL < 1 && !(top <= best) && clear(in, 0, top) && clear(under, -1, top)) {
				best = top;
			}
		}
		for (int i = 1; i < under.length; i += 2) {
			double top = under[i] - 1;
			if (top + NEXT_CELL >= 0 && top + NEXT_CELL < 1 && !(top <= best) && clear(in, 0, top) && clear(under, -1, top)) {
				best = top;
			}
		}
		return c.getY() + best;
	}

	/** The block there holds the body up in the middle of the cell over it, at that one's bottom or higher (a fence). */
	static boolean fillsUp(BlockState state, BlockGetter level, BlockPos pos) {
		double[] middle = BlockTable.middle(state, level, pos, pos.getY() + 1);
		return highest(middle, middle.length) + NEXT_CELL >= 1;
	}

	/**
	 * {@link #stands} in the middle of the cell. As the game has it, a block the body is stuck in holds it up too: with sand
	 * down on its legs it stands, and may dig itself out (BB4).
	 */
	public static boolean stands(BlockGetter level, BlockPos c, double y) {
		double down = y - Foothold.ON_GROUND - c.getY();
		BlockPos below = c.below();
		return !clear(BlockTable.middle(level.getBlockState(below), level, below, y), -1, down) || !clear(BlockTable.middle(level.getBlockState(c), level, c, y), 0, down);
	}

	/** None of what the body meets in a cell {@code by} over the feet's own is in its way, the feet {@code up} that one. */
	private static boolean clear(double[] middle, int by, double up) {
		for (int i = 0; i < middle.length; i += 2) {
			if (by + middle[i] < up + GameFacts.PLAYER_HEIGHT - TOUCH && by + middle[i + 1] > up + TOUCH) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The cell the body is in, its feet at this point: the one they're over, if it has room for the body in its middle at
	 * this height; else the nearest of the others the body is partly over that has. Beside a fence it is in the next cell, though
	 * the point between its feet is over the fence's: there it can't go to the middle, and no step can set off from it.
	 */
	public static BlockPos cell(BlockGetter level, double x, double y, double z) {
		BlockPos under = BlockPos.containing(x, y + NEXT_CELL, z), best = null;
		if (fits(level, under.getX() + 0.5, y, under.getZ() + 0.5)) {
			return under;
		}
		double nearest = Double.POSITIVE_INFINITY;
		for (int bx = (int) Math.floor(x - HALF + TOUCH); bx <= (int) Math.floor(x + HALF - TOUCH); bx++) {
			for (int bz = (int) Math.floor(z - HALF + TOUCH); bz <= (int) Math.floor(z + HALF - TOUCH); bz++) {
				double dx = bx + 0.5 - x, dz = bz + 0.5 - z, far = dx * dx + dz * dz;
				if (far < nearest && fits(level, bx + 0.5, y, bz + 0.5)) {
					nearest = far;
					best = new BlockPos(bx, under.getY(), bz);
				}
			}
		}
		return best == null ? under : best;
	}

	/** Seen from above, box {@code i} of these and the body overlap; the body's middle is this far across the box's cell. */
	private static boolean over(double[] b, int i, double x, double z) {
		return b[i] < x + HALF - TOUCH && b[i + 3] > x - HALF + TOUCH && b[i + 2] < z + HALF - TOUCH && b[i + 5] > z - HALF + TOUCH;
	}
}
