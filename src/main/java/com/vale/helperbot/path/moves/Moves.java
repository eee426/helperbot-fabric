package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.GameFacts;
import java.util.List;

/**
 * Every move the bot knows, the one place they're listed: the search asks each about every cell for its
 * steps, and the search's estimate asks each what it can cost at the least (see {@link Move}, BlockMap).
 */
public final class Moves {
	public static final List<Move> ALL = List.of(
			new WalkMove(),
			new SwimMove(),
			new DigMove(),
			new BuildMoves.Bridge(),
			new BuildMoves.Pillar(),
			new DigDownMove());

	static {
		// A bit each in what the estimate keeps of them (see diagonalInto): no more than an int has.
		if (ALL.size() > Integer.SIZE) {
			throw new IllegalStateException("more moves than bits in Moves#diagonalInto: " + ALL.size());
		}
	}

	private Moves() {
	}

	/**
	 * Going into a block {@code way} with these feet and head cells, with the head under water when it
	 * sets off ({@code wet}) or not: the least any move says it costs (see Move#least). The one question
	 * the estimates ask of the moves, the cost map in the search's window and the trip estimate beyond it.
	 */
	public static double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		double least = Least.NONE;
		for (Move m : ALL) {
			least = Math.min(least, m.least(way, feet, head, wet, v));
		}
		return least;
	}

	/**
	 * The moves that go on the diagonal (see Move#diagonal) into this block {@code way} ({@code ACROSS},
	 * level, or {@code DIAGONAL_UP}, {@code DIAGONAL_DOWN}): a bit each, by its place in {@link #ALL}. A step
	 * on the diagonal holds where one move does this and goes past both corners ({@link #pastCorner}): the
	 * bits of the three together. Where none does, a way through is a zigzag (see BlockMap).
	 */
	public static int diagonalInto(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		int moves = 0;
		for (int i = 0; i < ALL.size(); i++) {
			Move m = ALL.get(i);
			if (m.diagonal() && m.least(way, feet, head, wet, v) < Least.NONE) {
				moves |= 1 << i;
			}
		}
		return moves;
	}

	/**
	 * The moves that go on the diagonal past a corner with these feet and head cells (see Move#pastCorner):
	 * a bit each, as {@link #diagonalInto} has them.
	 */
	public static int pastCorner(Least.Cell feet, Least.Cell head) {
		int moves = 0;
		for (int i = 0; i < ALL.size(); i++) {
			Move m = ALL.get(i);
			if (m.diagonal() && m.pastCorner(feet, head)) {
				moves |= 1 << i;
			}
		}
		return moves;
	}

	/**
	 * Per block across open ground, at the least any move says (see Move#least): what getting about
	 * costs, for what doesn't plan the way (the craft planner's guess at how far off things are).
	 */
	public static double acrossOpenGround(com.vale.helperbot.path.Mode mode) {
		Least.Cell ground = new Least.Cell(), air = new Least.Cell();
		ground.open = true;
		ground.dig = 0;
		air.open = true;
		air.dig = 0;
		Least.Speeds v = new Least.Speeds(1.0 / mode.speed(), false, GameFacts.fallTicks(1), mode.maxDrop, false, false);
		return least(Least.Way.ACROSS, ground, air, false, v);
	}
}
