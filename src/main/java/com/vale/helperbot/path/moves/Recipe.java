package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Candidate;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * A step told as what's done in it, one thing after another, from where the search stands (see
 * Planner#recipe). The move says only that; whoever it's told to goes through it in that order, each
 * thing in the world the one before left, and has the sum: may it be done, how long it takes, what it's
 * worth, the breath left, the world after. A move used to add up its own time and hand on one number, and
 * what came in which order was lost: digging with the head out went for breath held, and nobody waited for
 * the water to come down (RC1, RC2, RC3).
 *
 * <p>To add something the body can do (climb, say), a word for it here, and what it takes where the rest is
 * gone through (LocalPathfinder.Doings); then any move can have it in its recipe.
 */
public interface Recipe {
	/** Mine this block, from where the step sets off; nothing if it's open. */
	Recipe dig(BlockPos pos);

	/** Lay a block there before setting off (a bridge). */
	Recipe lay(BlockPos pos);

	/** Stay till the water let in overhead has come down to the feet, to swim up it. */
	Recipe awaitWater();

	/** On foot into a column beside, onto the {@code floor} there: level, up a stair or a jump, or off the edge and down. */
	Recipe walk(BlockPos to, double floor);

	/** Swim there, one block on (any way) or straight up: afloat or fully under, as it is by then. */
	Recipe swim(BlockPos to);

	/** The same, its feet's height there known. */
	Recipe swim(BlockPos to, double floor);

	/** Straight down onto the {@code floor} there: the one it stood on is gone. */
	Recipe fall(BlockPos to, double floor);

	/** The same into water: down to where it floats, or under. */
	Recipe fall(BlockPos to);

	/** Jump, and lay a block under itself to land on: a block up. Not in water. */
	Recipe pillar();

	/** That's the step, if it can be done. */
	void add(PathStep.Type type, List<Candidate> out);

	/** That's the step, if it can be done and there was something to dig (else it's another move's). */
	void addDug(PathStep.Type type, List<Candidate> out);
}
