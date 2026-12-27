package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.GameFacts;


/**
 * What the body may do, in one place: how far a drop may go, how fast it walks in water, when it may
 * sprint-swim, what it may dig with its head under water. Both readings of a step go by these (see Recipe:
 * the search's and its estimate's), so the two can't come to mean different things: a drop of three blocks
 * is three blocks to both. (They once didn't: the cost map took a fall of any height for one the moves would take, and
 * a block that can be dug from the dry into the sea for one that can't.)
 * <p>
 * The game's own numbers are {@link Vanilla}'s; what's here is how the bot uses them.
 */
public final class MoveRules {
	private MoveRules() {
	}

	/** A drop of {@code blocks}: onto something hard no further than {@code maxDrop} (see Mode#maxDropFor), into water any. */
	public static boolean mayDrop(double blocks, boolean intoWater, int maxDrop) {
		return intoWater || blocks <= maxDrop + 0.01;
	}

	/** What a drop costs on top of the fall itself: the health it takes landing on something hard, 10 a point. */
	public static double landing(double blocks, boolean intoWater) {
		return intoWater ? 0 : Math.max(0, blocks - GameFacts.SAFE_FALL) * 10;
	}

	/** A block across on foot: at walking speed, or swimming speed with the feet in water. */
	public static double acrossOnFoot(boolean inWater, double walk) {
		return inWater ? 1.0 / GameFacts.SWIM_SPEED : walk;
	}

	/** Sprint-swimming: food enough for it and a mode that sprints, and fully under water where it sets off and where it goes. */
	public static boolean sprintSwims(boolean mayRun, boolean fromUnder, boolean toUnder) {
		return mayRun && fromUnder && toUnder;
	}

	/** Digging a block: with the head under water only what's of the sea (see Guard#ofTheSea), but shut in there, digging its way out (see Hands#digOut). */
	public static boolean mayDig(boolean headUnderWater, boolean ofTheSea, boolean digsOut) {
		return !headUnderWater || ofTheSea || digsOut;
	}
}
