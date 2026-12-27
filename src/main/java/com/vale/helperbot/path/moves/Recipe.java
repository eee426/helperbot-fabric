package com.vale.helperbot.path.moves;

import net.minecraft.core.BlockPos;

/**
 * A step told as what must be so and what's done in it, one thing after another, from where the bot stands.
 * The move says only that, once (see Move#tell), and it's read two ways:
 * <ul>
 * <li>by the search ({@code LocalPathfinder.Doings}), in the world as it is there: each thing in the world the
 * one before left; may it be done, how long it takes, what it's worth, the breath left, the world after;</li>
 * <li>by the search's estimate ({@link AtLeast}), which sees no more than the block a step goes into and the
 * one over it (and on a step across and up or down one, the one more it goes by: see Least.Way): what it sees as it
 * is, what it doesn't at the best it can be.</li>
 * </ul>
 * A move used to add up its own time and hand on one number, and what came in which order was lost: digging
 * with the head out went for breath held, and nobody waited for the water to come down (RC1, RC2, RC3). And it
 * told the estimate the least it cost a second time, by hand: through a floor into water was a block's swim
 * less once told as what's done, and the other had to be put right after it (RC4).
 *
 * <p>What's done goes with the step, word by word (see Doing), and the body does it so.
 *
 * <p>To add something the body can do (climb, say), a word for it here, what it takes in each of the two, and
 * its kind of Doing with someone to do it (see bot/Doer); then any move can have it.
 */
public interface Recipe {
	// ---- where it stands: asked once, before any step (the estimate doesn't know: it may be)

	/** It may dig from here: firm on its feet or afloat, and not in a protected chunk (there it's a ghost). */
	boolean mayDig();

	/** It may dig out its own floor from here: firm on its feet. */
	boolean mayDigDown();

	/** It may lay a block to go on: firm on its feet, with blocks it may use. */
	boolean mayBuild();

	/** Its feet or its head is in water. */
	boolean inWater();

	/** Shut in under water, it's digging its way out: the one time it digs with its head under (see Hands#digOut). */
	boolean digsOut();

	// ---- a step: what must be so, before anything is done

	/** A step of its own, from where it stands: the first word of each. */
	Recipe step();

	/** Nothing in it. */
	Recipe open(BlockPos cell);

	/** Water in it. */
	Recipe water(BlockPos cell);

	/** No water in it. */
	Recipe noWater(BlockPos cell);

	/** It can stand in it as it is. */
	Recipe floor(BlockPos cell);

	/** Nothing to stand on in it as it is. */
	Recipe noFloor(BlockPos cell);

	/** No lava by it. (Nor does a step go through or end in a cell one into it was just given up on, see Avoided: that needn't be said.) */
	Recipe safe(BlockPos cell);

	/** Safe, and a full block under it: somewhere to end, whatever's in it now. */
	Recipe onto(BlockPos cell);

	// ---- what's done, in order

	/** Mine this block, from where the step sets off; nothing if it's open. */
	Recipe dig(BlockPos pos);

	/** Lay a block there before setting off (a bridge). */
	Recipe lay(BlockPos pos);

	/** Stay till the water let in overhead has come down to the feet, to swim up it. */
	Recipe awaitWater();

	/**
	 * The way on goes through this cell, next to the one before: nothing done, but the estimate goes a cell at a
	 * time, and a step more than one long is so many of its. What's told before it is done by then.
	 */
	Recipe through(BlockPos cell);

	/** It goes by this cell too, on a step no more than one long: the estimate has it all in one. */
	Recipe by(BlockPos cell);

	/**
	 * On foot into the column next to it ({@code dx}, {@code dz}), nothing dug or laid: onto the first floor down
	 * it, no higher than a jump, no further down than it may drop. On the diagonal past both columns beside.
	 */
	Recipe onFoot(int dx, int dz);

	/** On foot onto the bottom of a cell beside: level, up a jump, or off the edge and down a block. */
	Recipe walk(BlockPos to);

	/** Swim that stroke, past its corners (see Stroke). */
	Recipe swim(Stroke s);

	/** Swim straight up there: afloat or fully under, as it is by then. */
	Recipe swimUp(BlockPos to);

	/** Straight down to the bottom of that cell, or into the water in it: the floor it stood on is gone. */
	Recipe fall(BlockPos to);

	/** Jump, and lay a block under itself to land on: a block up. Not in water. */
	Recipe pillar();

	// ---- that's the step

	/** If it can be done. */
	void add();

	/** If it can be done and there was something to dig (else it's another move's). */
	void addDug();
}
