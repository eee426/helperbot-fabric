package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

/**
 * From a cell it stands in, can the bot get on foot into the column next to it, nothing dug or laid, and into which cell of it: a walk, a
 * step up, a jump up, a drop. The one place that says, for the search (see Recipe#onFoot) and for the fight's footing (see bot/Ground)
 * alike. Whether it can be in a cell at all, and how high its feet are there, is Foothold's to say; what else keeps the one asking
 * out of a cell, and how far down it cares to go, is told by what it asks with (see {@link Around}).
 */
public final class OnFoot {
	/** Where {@link #into} came out, when it last said it could: the cell, and how high the feet are there. */
	public BlockPos to;
	public double feet;

	/** The cells about, as whoever asks has them. */
	public interface Around {
		BlockGetter level();

		/** How high its feet are standing in that cell; NaN: it can't (see Foothold#floorHeight), or won't. */
		double floor(BlockPos c);

		/** Its feet, or its head, may be in that cell (see Foothold#isPassable). */
		boolean passable(BlockPos c);

		/** It may go so far down, to that cell. */
		boolean mayDrop(double blocks, BlockPos to);

		/** Nothing is looked for lower than this. */
		int lowest();
	}

	/**
	 * Into the column ({@code dx}, {@code dz}) on, from {@code from} with the feet at {@code floor}: the first floor down it, no higher than
	 * a jump; on the diagonal past both columns beside, and level. False: there's no going there; else it's {@link #to}.
	 */
	public boolean into(Around cells, BlockPos from, double floor, int dx, int dz) {
		BlockPos col = from.offset(dx, 0, dz);
		boolean diagonal = dx != 0 && dz != 0;
		if (diagonal && !(columnOpen(cells, from.offset(dx, 0, 0)) && columnOpen(cells, from.offset(0, 0, dz)))) {
			return false;
		}
		boolean entryClear = columnOpen(cells, col);
		for (int y = (int) Math.floor(floor + GameFacts.JUMP_HEIGHT), lowest = cells.lowest(); y >= lowest; y--) {
			BlockPos c = new BlockPos(col.getX(), y, col.getZ());
			double f = cells.floor(c);
			if (!Double.isNaN(f)) {
				double dy = f - floor;
				boolean up = dy > GameFacts.STEP_HEIGHT, down = dy < -GameFacts.STEP_HEIGHT;
				to = c;
				feet = f;
				return !(dy > GameFacts.JUMP_HEIGHT || down && !entryClear || diagonal && (up || down) || !cells.mayDrop(-dy, c)
						|| up && !headroom(cells, from, floor, MoveRules.climbsStair(cells.level(), c, dx, dz, dy) ? dy : GameFacts.JUMP_HEIGHT));
			}
			if (y <= from.getY() && !cells.passable(c)) {
				return false;
			}
		}
		return false;
	}

	/**
	 * Room over the head to rise so far where it stands. Going up a stair from its low side is two half steps,
	 * no jump: headroom for standing up a block higher is enough. Asked for a jump's, it could walk down a
	 * cellar staircase under a low ceiling and never back up (ST1). Anything else is jumped, and a jump arcs
	 * higher than the ledge.
	 */
	private static boolean headroom(Around cells, BlockPos from, double floor, double rises) {
		int headTop = (int) Math.floor(floor + rises + GameFacts.PLAYER_HEIGHT - 1e-4);
		for (int y = from.getY() + 1; y <= headTop; y++) {
			if (!cells.passable(new BlockPos(from.getX(), y, from.getZ()))) {
				return false;
			}
		}
		return true;
	}

	/** Room to walk past or in: this cell and the one over it, open (water isn't). */
	private static boolean columnOpen(Around cells, BlockPos pos) {
		return cells.passable(pos) && cells.passable(pos.above());
	}
}
