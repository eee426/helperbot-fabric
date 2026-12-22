package com.vale.helperbot.path.moves;

/**
 * What the search's estimate sees of a step (see Moves#least, BlockMap): the way it goes into a block, what's
 * in that block and the one over it, what this search's moves may do. The least a step can cost, by these, is
 * read off the moves' own recipes (see {@link AtLeast}), so a new move is known to the estimate by being in
 * {@link Moves#ALL}, with nothing to write anywhere else.
 */
public final class Least {
	/** Can't be done. */
	public static final double NONE = Double.POSITIVE_INFINITY;

	private Least() {
	}

	/**
	 * Which way it goes into the block: across (x or z), up into it from under, down into it from over;
	 * across a block and up or down one at once, straight ({@code ACROSS_UP}, {@code ACROSS_DOWN}) or on the
	 * diagonal ({@code DIAGONAL_UP}, {@code DIAGONAL_DOWN}). A step that does both at once is priced by the
	 * move that makes it, by the same rule as its steps (a jump, a fall, a stair dug, a swim up and along):
	 * the cost map has no rule of its own for it. (It had: the dearer of across and of up or down, right for
	 * a swim and a stair block, not for the rest, which pay both. A stair dug down, three blocks, went for a
	 * tunnel's two; with going down a block at a long fall's least a block, half of what the searches that
	 * ran out of nodes were short of, see BUGS.md.)
	 */
	public enum Way {
		ACROSS, UP, DOWN, ACROSS_UP, ACROSS_DOWN, DIAGONAL_UP, DIAGONAL_DOWN;

		/** Into a block {@code dy} up (1), level (0) or down (-1), across none, one or both of x and z ({@code h}): the way. */
		public static Way of(int h, int dy) {
			if (dy == 0) {
				return ACROSS;
			}
			return h == 0 ? (dy > 0 ? UP : DOWN) : h == 1 ? (dy > 0 ? ACROSS_UP : ACROSS_DOWN) : (dy > 0 ? DIAGONAL_UP : DIAGONAL_DOWN);
		}
	}

	/**
	 * One block as the estimate sees it. Reused from block to block: read it, don't keep it.
	 */
	public static final class Cell {
		/** Nothing in it: to walk, stand or fall in. */
		public boolean open;
		/** Water to swim in. */
		public boolean water;
		/** A block: what digging it out costs (path costs, best tool), infinite if it can't be dug. */
		public double dig;
		/** A block of the sea, dug with the head under water too (see Guard#ofTheSea). */
		public boolean sea;
		/**
		 * Under it, open cells this many deep (not counting itself), and then what's there: falling
		 * through it, that's the least the fall is (it may have started higher), and where it ends.
		 */
		public int drop;
		public Landing landing = Landing.UNKNOWN;
		/** A block with water right over it: dug out from under, that comes in, and it's swum up through (see DigMove). */
		public boolean underWater;

		/**
		 * Open, with nothing to stand on under it: the block under is open too, or water. A step on foot never
		 * ends there (it lands on what's under, see AtLeast#onFoot); laying a block there first, or falling through,
		 * does. Not where what's under isn't known, or is anything else (half a block, a ladder): there it may.
		 */
		public boolean overNothing() {
			return open && (drop > 0 || landing == Landing.WATER);
		}

		/** Open or water: nothing to dig. */
		public boolean clear() {
			return open || water;
		}

		/** A block in the way. */
		public boolean solid() {
			return !open && !water;
		}
	}

	/** What a fall ends on: water (any height will do), something hard, or not known (the end of what's copied), or either (a slab in the water). */
	public enum Landing {
		WATER, HARD, UNKNOWN
	}

	/**
	 * What this search's moves may do: walking speed (path cost a block), whether it may sprint-swim on the
	 * food it has (see Air#sprintBlocks), the least a block of a long fall costs (see BlockMap), the
	 * highest drop onto something hard it may take now (see Mode#maxDropFor), whether it may lay blocks
	 * (rules and blocks for it), and whether the blocks round a cell are taken for rock (where none are seen,
	 * as beyond a search's window, see TravelEstimate) or not known (the cost map, which reads a cell's
	 * own blocks but not its neighbours').
	 */
	public record Speeds(double walk, boolean mayRun, double fall, int maxDrop, boolean canBuild, boolean rockAround) {
	}

	/**
	 * Clearing this cell to go in: nothing if it's clear, digging it otherwise; with the head under
	 * water ({@code wet}) only what's of the sea may be dug (see Guard#ofTheSea), so nothing else.
	 */
	public static double dig(Cell c, boolean wet) {
		if (c.clear()) {
			return 0;
		}
		return MoveRules.mayDig(wet, c.sea) ? c.dig : NONE;
	}
}
