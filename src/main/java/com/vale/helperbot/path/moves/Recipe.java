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
 */
public interface Recipe {
	/** Mine this block, from where it stands; nothing if it's open. */
	Recipe dig(BlockPos pos);

	/** Stay till the water let in overhead has come down to the feet, to swim up it. */
	Recipe awaitWater();

	/** On foot into the next column, level: at a walk, or a swim for as much of it as is in water. */
	Recipe across(BlockPos to);

	/** Jump into the next column, a block up. */
	Recipe up(BlockPos to);

	/** Swim straight up. */
	Recipe swimUp(BlockPos to);

	/** That's the step, if it can be done and there was something to dig. */
	void add(PathStep.Type type, List<Candidate> out);
}
