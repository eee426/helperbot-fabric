package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;

/**
 * One thing done in a step, as its recipe says it (see moves/Recipe) and the body carries it out (see
 * bot/Doer): the search writes them down as it goes through a step, and the movement does them one after
 * another. It used to be told only what to dig, what to lay and roughly which way to go, and guessed the rest
 * from the shape: two blocks up with water over was a roof to wait under, down and there already was a step
 * done. A step of another move that happened to look so was taken for that.
 *
 * <p>Each holds the one before it: most steps are one thing, and a search makes millions.
 *
 * @param at     what it's done to (the block dug or laid), or where it goes
 * @param ticks  how long the plan has it take
 * @param before what's done before it in the step; null: nothing
 */
public record Doing(Kind kind, BlockPos at, double ticks, Doing before) {
	/** Each has a word in the recipe, and someone in the movement controller to do it (checked as the server starts). */
	public enum Kind {
		/** Mine this block. */
		DIG,
		/** Lay a block there. */
		LAY,
		/** Stay till the water let in overhead has come down to the feet. */
		AWAIT_WATER,
		/** On foot there: level, up by a step or a jump, off an edge and down. */
		WALK,
		/** Swim there. */
		SWIM,
		/** Straight down there, the floor gone. */
		FALL,
		/** Jump, lay a block at {@link Doing#at}, land on it. */
		PILLAR,
		/** Stay, head out of the water, till the breath is back (see LocalPathfinder#breathe). */
		BREATHE
	}
}
