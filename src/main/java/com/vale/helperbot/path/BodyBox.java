package com.vale.helperbot.path;

import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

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
	 * highest face under it with room for the body on top. NaN: nothing holds the feet in this cell, or there's no room.
	 */
	public static double rest(BlockGetter level, BlockPos c, double x, double z) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		double best = Double.NaN;
		for (int by = c.getY() - 1; by <= c.getY(); by++) {
			for (int bx = (int) Math.floor(x - HALF + TOUCH); bx <= (int) Math.floor(x + HALF - TOUCH); bx++) {
				for (int bz = (int) Math.floor(z - HALF + TOUCH); bz <= (int) Math.floor(z + HALF - TOUCH); bz++) {
					double[] b = BlockTable.boxes(level, at.set(bx, by, bz), c.getY()); // (feet in this cell: over all of the one below)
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
