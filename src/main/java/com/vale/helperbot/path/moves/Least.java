package com.vale.helperbot.path.moves;

/**
 * What a move says of itself for the search's estimate (see Move#least, BlockMap): the least a step of
 * it can cost going into a block, by what's in that block and the one over it. Each move says it for
 * itself, next to the steps it plans, so a new move is known to the estimate by being in
 * {@link Moves#ALL}, with nothing to write anywhere else. It may say less than any real step costs,
 * never more: a move faster than the estimate knows (a boat, say) would steer the search off ways
 * that are there, as the old trip estimate did under water.
 */
public final class Least {
	/** Can't be done. */
	public static final double NONE = Double.POSITIVE_INFINITY;

	private Least() {
	}

	/** Which way it goes into the block: across (x or z), up into it from under, down into it from over. */
	public enum Way {
		ACROSS, UP, DOWN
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

		/** Open or water: nothing to dig. */
		public boolean clear() {
			return open || water;
		}

		/** A block in the way. */
		public boolean solid() {
			return !open && !water;
		}
	}

	/** What a fall ends on: water (any height will do), something hard, or not known (the end of what's copied). */
	public enum Landing {
		WATER, HARD, UNKNOWN
	}

	/**
	 * What this search's moves may do: walking speed (path cost a block), whether it may sprint-swim on the
	 * food it has (see Planner#sprintSwim), the least a block of a long fall costs (see BlockMap), the
	 * highest drop onto something hard it may take now (see Planner#maxDrop), whether it may lay blocks
	 * (see Planner#canBuild), and whether the blocks round a cell are taken for rock (where none are seen,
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
