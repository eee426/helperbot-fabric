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
	 * Some move that goes on the diagonal (see Move#diagonal) can go into this block across: if none can,
	 * a way through a stretch of such blocks is a zigzag (see BlockMap).
	 */
	public static boolean diagonalInto(Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		for (Move m : ALL) {
			if (m.diagonal() && m.least(Least.Way.ACROSS, feet, head, wet, v) < Least.NONE) {
				return true;
			}
		}
		return false;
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
