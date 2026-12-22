package com.vale.helperbot.path.moves;

import net.minecraft.core.BlockPos;

/**
 * One kind of move the bot knows (walk, swim, tunnel, bridge, pillar...): the steps of that kind, each told
 * as a {@link Recipe}. The search has every move in {@link Moves#ALL} tell its steps out of every cell it
 * goes on from; its estimate has them told once, and reads off them the least a step can cost going into a
 * block (see {@link AtLeast}). There is nothing else to say of a move, and nothing to say twice; carrying a
 * step out is up to the executor of its {@link com.vale.helperbot.path.PathStep.Type} in the movement
 * controller.
 *
 * <p>To add a move, one class here and one entry in {@link Moves#ALL}. If it does something no word is there
 * for, a word (see {@link Recipe}). If no existing step type moves the bot the right way, a new step type with
 * its executor (see bot/StepExecutor): a step type with none stops the server as it starts, so it can't be missed.
 */
public interface Move {
	/**
	 * Tells every step of this kind out of {@code feet}. The same words whoever listens: what's asked of the
	 * world goes through {@code r}, so the estimate can answer that it may be.
	 */
	void tell(Recipe r, BlockPos feet);
}
