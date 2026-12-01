package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Vanilla;

/**
 * What the moves are, in one place: how far a drop may go, how fast it walks in water, when it may
 * sprint-swim, what it may dig with its head under water, when it may lay a block, what a jump, a block
 * laid or a block broken takes on top of the game's own times. Every move reads these both where it
 * plans its steps (addSteps) and where it says what a step of it costs at the least (least, for the
 * cost map), so the two can't come to mean different things: a drop of three blocks is three blocks
 * to both. (They once didn't: the cost map took a fall of any height for one the moves would take, and
 * a block that can be dug from the dry into the sea for one that can't.)
 * <p>
 * The game's own numbers are {@link Vanilla}'s; what's here is how the bot uses them.
 */
public final class MoveRules {
	private MoveRules() {
	}

	/** Extra ticks a jump up takes over walking. */
	public static final double ASCEND_EXTRA = 4.0;
	/** Laying a block: the right-click interval (see Vanilla#USE_INTERVAL), plus a small charge for using a block up. */
	public static final double PLACE_COST = Vanilla.USE_INTERVAL + 2;
	/** Ticks a block takes to break on top of the game's own: aiming at it, and the swing that starts it. */
	public static final double BREAK_OVERHEAD = 3.0;

	/** A drop of {@code blocks}: onto something hard no further than {@code maxDrop} (see Mode#maxDropFor), into water any. */
	public static boolean mayDrop(double blocks, boolean intoWater, int maxDrop) {
		return intoWater || blocks <= maxDrop + 0.01;
	}

	/** What a drop costs on top of the fall itself: the health it takes landing on something hard, 10 a point. */
	public static double landing(double blocks, boolean intoWater) {
		return intoWater ? 0 : Math.max(0, blocks - Vanilla.SAFE_FALL) * 10;
	}

	/** A block across on foot: at walking speed, or swimming speed with the feet in water. */
	public static double acrossOnFoot(boolean inWater, double walk) {
		return inWater ? 1.0 / Vanilla.SWIM_SPEED : walk;
	}

	/** Sprint-swimming: food enough for it and a mode that sprints, and fully under water where it sets off and where it goes. */
	public static boolean sprintSwims(boolean mayRun, boolean fromUnder, boolean toUnder) {
		return mayRun && fromUnder && toUnder;
	}

	/** Digging a block: with the head under water only what's of the sea (see Guard#ofTheSea). */
	public static boolean mayDig(boolean headUnderWater, boolean ofTheSea) {
		return !headUnderWater || ofTheSea;
	}

	/**
	 * Going up through rock without laying blocks is a stair (DigMove's step up): each step digs three
	 * blocks, the one over the head where it stands and the feet and head of the next cell up and along.
	 * Turning back and forth, a step's block over the head is the next step's head: two new a level, the
	 * least a stair digs where all round is rock.
	 */
	public static final int STAIR_NEW_BLOCKS = 2;

	/**
	 * Up a level into a cell whose head's block costs {@code dig} to clear (0 if it's open): with blocks
	 * to lay, a pillar (that block and a block laid under it), or a stair; the stair's other blocks are
	 * rock if {@code rockAround} (where nothing is seen and rock is what's taken to be there), else not
	 * known, and then only the one that must be dug counts.
	 */
	public static double upThrough(double dig, double walk, boolean canBuild, boolean rockAround) {
		double stair = walk + ASCEND_EXTRA + (rockAround ? STAIR_NEW_BLOCKS : 1) * dig;
		return canBuild ? Math.min(stair, ASCEND_EXTRA + PLACE_COST + dig) : stair;
	}

	/** Laying a block to go on (a pillar, a bridge): blocks in the bag that it may lay, and not from the water. */
	public static boolean mayBuild(boolean canBuild, boolean feetInWater) {
		return canBuild && !feetInWater;
	}
}
