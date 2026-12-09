package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Candidate;
import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * One kind of move the bot knows (walk, swim, tunnel, bridge, pillar...): which steps of that
 * kind lead out of a cell, and what each costs. The search asks every move in {@link Moves#ALL}
 * about every cell it expands; carrying a step out is up to the executor of its
 * {@link com.vale.helperbot.path.PathStep.Type} in the movement controller.
 * <p>
 * To add a move, one class here and one entry in {@link Moves#ALL}: its steps ({@link #addSteps}) and
 * the least they can cost ({@link #least}), and if they go on the diagonal, the corners they get past
 * ({@link #pastCorner}): all the search's estimate knows of it (see BlockMap). If no existing step type
 * moves the bot the right way, a new step type with its executor (see bot/StepExecutor): a step type with none stops the server as it starts, so it can't be missed.
 */
public interface Move {
	/**
	 * Adds this kind's steps out of {@code feet}.
	 *
	 * @param floor feet height there
	 * @param from  where it stands: what it may do from there (see {@link From})
	 */
	void addSteps(Planner pf, BlockPos feet, double floor, From from, List<Candidate> out);

	/**
	 * The least a step of this move can cost going into a block {@code way}, with these feet and head
	 * cells, with the head under water when it sets off ({@code wet}) or not; {@link Least#NONE} if it
	 * can't go so. For the search's estimate, which takes the least of all moves (see {@link Least}):
	 * it may be less than any step {@link #addSteps} makes, never more. Worked out by the same function as
	 * {@link #addSteps} prices its steps with, from what the estimate sees of the block; less only by what
	 * it can't see (the floors' heights, the blocks round it), and each move says where. Two ways of
	 * pricing one step drift apart: a stair down was a fall of a block where planned, a long fall's least
	 * a block where estimated.
	 */
	default double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		return Least.NONE;
	}

	/**
	 * Its steps go on the diagonal across (x and z at once) as well as straight: as {@link #addSteps}
	 * makes them. A move that only goes straight (tunnelling, bridging) gets x blocks along and z across
	 * in x + z steps, a zigzag, and the estimate counts it so where no other move can go (see BlockMap).
	 */
	default boolean diagonal() {
		return false;
	}

	/**
	 * On the diagonal, past a column it cuts the corner of (one of the two beside the step, at the height
	 * it sets off from) with these feet and head cells: whether its steps go by, as {@link #addSteps}
	 * checks them. Asked of a move that goes on the diagonal (see {@link #diagonal}). For the estimate,
	 * which prices a step by the block it goes into and doesn't see the corners otherwise: a step on the
	 * diagonal holds where one move goes into the block and past both corners (see BlockMap). It didn't
	 * ask, and went past corners of rock no move gets by: from the foot of a column of water on the
	 * diagonal into a dry cave, a sea all but next to its target (docs/SWIM_LIMIT_2026-12-09.md).
	 */
	default boolean pastCorner(Least.Cell feet, Least.Cell head) {
		return false;
	}

	/**
	 * @param digPenalty how much slower mining is from here (head under water, floating)
	 * @param canAct     not in a protected chunk: it may dig and build (there it's a ghost)
	 * @param standing   on a floor: building and digging down assume a firm stand
	 * @param afloat     in the water: it can dig sideways (the gate only asks where the
	 *                   head is, see Guard#ofTheSea), at digPenalty, but not build
	 */
	record From(double digPenalty, boolean canAct, boolean standing, boolean afloat) {
	}
}
