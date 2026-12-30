package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.GameFacts;
import java.util.List;

/**
 * Every move the bot knows, the one place they're listed: the search has each tell its steps out of every
 * cell, and the search's estimate asks here what they can cost at the least (see {@link Move}, {@link AtLeast}, BlockMap).
 */
public final class Moves {
	public static final List<Move> ALL = List.of(
			new WalkMove(),
			new SwimMove(),
			new DigMove(),
			new BuildMoves.Bridge(),
			new BuildMoves.Pillar(),
			new DigDownMove());

	private Moves() {
	}

	/**
	 * Going into a block {@code way} with these feet and head cells, standing so where it sets off
	 * ({@code off}): the least any step costs, or {@link Least#NONE}. The one question
	 * the estimates ask of the moves, the cost map in the search's window and the trip estimate beyond it.
	 *
	 * @param over the third block a step across and up or down goes by (see Least.Way)
	 */
	public static double least(Least.Way way, Least.Cell feet, Least.Cell head, Least.Cell over, Least.Stance off, Least.Speeds v) {
		return AtLeast.least(way, feet, head, over, off, v);
	}

	/** The same with nothing in the way there, or for all that's known. */
	public static double least(Least.Way way, Least.Cell feet, Least.Cell head, Least.Stance off, Least.Speeds v) {
		return least(way, feet, head, AtLeast.OPEN, off, v);
	}

	/**
	 * The steps that go on the diagonal into this block {@code way} ({@code ACROSS}, level, or
	 * {@code DIAGONAL_UP}, {@code DIAGONAL_DOWN}): a bit each. A step on the diagonal holds where one does this
	 * and goes past both corners ({@link #pastCorner}): the bits of the three together. Where none does, a way
	 * through is a zigzag, x blocks along and z across in x + z steps (see BlockMap).
	 */
	public static int diagonalInto(Least.Way way, Least.Cell feet, Least.Cell head, Least.Stance off, Least.Speeds v) {
		return AtLeast.diagonalInto(way, feet, head, off, v);
	}

	/**
	 * The steps on the diagonal that go past a column they cut the corner of (one of the two beside, at the
	 * height they set off from) with these feet and head cells: a bit each, as {@link #diagonalInto} has them.
	 * The estimate prices a step by the block it goes into and doesn't see the corners otherwise. (It didn't
	 * ask, and went past corners of rock no move gets by: from the foot of a column of water on the diagonal
	 * into a dry cave, a sea all but next to its target, docs/archive/SWIM_LIMIT_2026-12-09.md.) Less than it is for
	 * the blocks the search keeps away from for now (see Avoided), which the estimate doesn't know.
	 */
	public static int pastCorner(Least.Cell feet, Least.Cell head) {
		return AtLeast.pastCorner(feet, head);
	}

	/**
	 * Per block across open ground, at the least (see #least): what getting about
	 * costs, for what doesn't plan the way (the craft planner's guess at how far off things are).
	 */
	public static double acrossOpenGround(com.vale.helperbot.path.Mode mode) {
		Least.Cell ground = new Least.Cell(), air = new Least.Cell();
		ground.open = true;
		ground.dig = 0;
		air.open = true;
		air.dig = 0;
		Least.Speeds v = new Least.Speeds(1.0 / mode.speed(), false, GameFacts.fallTicks(1), mode.maxDrop, false);
		return least(Least.Way.ACROSS, ground, air, Least.Stance.of(false), v);
	}
}
