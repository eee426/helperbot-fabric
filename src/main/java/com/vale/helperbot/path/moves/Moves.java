package com.vale.helperbot.path.moves;

import java.util.List;

/**
 * Every move the bot knows, the one place they're listed: the search asks each about every cell for its
 * steps, and the search's estimate asks each what it can cost at the least (see {@link Move}, CostMap).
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
	 * Per block across open ground, at the least any move says (see Move#least): what getting about
	 * costs, for what doesn't plan the way (the craft planner's guess at how far off things are).
	 */
	public static double acrossOpenGround(com.vale.helperbot.path.Mode mode) {
		Least.Cell ground = new Least.Cell(), air = new Least.Cell();
		ground.open = true;
		ground.dig = 0;
		air.open = true;
		air.dig = 0;
		Least.Speeds v = new Least.Speeds(1.0 / mode.speed(), 1 / com.vale.helperbot.path.Air.SWIM_SPEED,
				1 / com.vale.helperbot.path.Air.SWIM_UP_SPEED, com.vale.helperbot.path.LocalPathfinder.fallTicks(1));
		double least = Least.NONE;
		for (Move m : ALL) {
			least = Math.min(least, m.least(Least.Way.ACROSS, ground, air, false, v));
		}
		return least;
	}
}
