package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Candidate;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;

/** Moves that need mining first, standing: tunnel forward, dig a step up, dig a stair down (4 directions). */
final class DigMove implements Move {
	@Override
	public void addSteps(Planner pf, BlockPos p, double cur, From from, List<Candidate> out) {
		if (!from.canAct() || !(from.standing() || from.afloat())) {
			return;
		}
		for (Direction d : Direction.Plane.HORIZONTAL) {
			digInto(pf, p, d, from.digPenalty(), out);
		}
		digOutUnder(pf, p, out);
	}

	/**
	 * Out of a dry mine, up through the roof into the water over it (the sea bed from below). With
	 * the head in the air it may (see Guard#ofTheSea); once through it's swimming. It ends in the
	 * roof's cell: that's water by then, as the world it plans on doesn't show, with water overhead
	 * it goes on from there as from any other (see SwimMove).
	 */
	private static void digOutUnder(Planner pf, BlockPos p, List<Candidate> out) {
		BlockPos head = p.above(), roof = head.above();
		if (!pf.water(head) && pf.water(roof.above()) && !pf.water(roof) && !pf.nearLava(roof) && !pf.givenUp(roof)) {
			pf.recipe().dig(head).dig(roof).awaitWater().swimUp(roof).add(PathStep.Type.WALK, out);
		}
	}

	/**
	 * Tunnelling in (feet and head dug); up a level dug (the new head's cell at least: the cell it stands in
	 * was the head's), as the trip estimate climbs a column; a step dug up and along. With the head under
	 * water only what's of the sea (see Least#dig). Across and down it digs with its head at the head
	 * cell's height: water there is the head under water too (without that the sea bed's top was dug
	 * "from the dry", and the search went through a million cells of sea under an island, W66). Up into
	 * water from under it (out of a dry mine into the sea, see digOutUnder) is the step up: the roof dug
	 * from the dry, the water over it swum after.
	 */
	@Override
	public double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		boolean under = wet || head.water;
		return switch (way) {
			case ACROSS -> {
				double f = Least.dig(feet, under), h = Least.dig(head, under);
				yield f + h == 0 ? Least.NONE : tunnel(v.walk(), f + h); // (nothing to dig: walking's)
			}
			// A step dug up into this block: its feet and head; the block over the head where it sets off is
			// the other column's, which the estimate doesn't see (turning back and forth, the last step's
			// head: dug already).
			case ACROSS_UP -> {
				double f = Least.dig(feet, under), h = Least.dig(head, under);
				yield f + h == 0 ? Least.NONE : stairUp(v.walk(), f + h);
			}
			// A stair down is a block of tunnel and a block dug down (see stairDown): the estimate goes through
			// the block between, where it sees all three blocks. Straight down is DigDownMove's.
			case DOWN, ACROSS_DOWN, DIAGONAL_UP, DIAGONAL_DOWN -> Least.NONE;
			case UP -> {
				// The cell it goes up into was the head's, dug on the way (from the dry: it was the head's).
				// With nothing over it to dig, it's still this move's if that cell was a block: walking and
				// swimming only go into open cells, and up through a roof into the water over it was no one's
				// (TE7: out of a dry mine into the sea, no way by the map).
				double h = Least.dig(head, wet);
				if (Least.dig(feet, false) == Least.NONE || (h == 0 && feet.clear())) {
					yield Least.NONE;
				}
				// Into the water over the roof: swum up as digOutUnder times it. Otherwise up through a block: a
				// pillar or a stair, by the one rule (see MoveRules#upThrough).
				yield head.water ? Air.swimTicks(0, 1, 0, false) + h : MoveRules.upThrough(h, v.walk(), v.canBuild(), v.rockAround());
			}
		};
	}

	private static void digInto(Planner pf, BlockPos p, Direction d, double pen, List<Candidate> out) {
		BlockPos t = p.relative(d);
		double walk = pf.walkCost();
		// Tunnel forward.
		if (mayEndIn(pf, t)) {
			pf.recipe().dig(t).dig(t.above()).across(t).add(PathStep.Type.WALK, out);
		}
		// Dig out a step and climb onto it.
		BlockPos up = t.above();
		if (mayEndIn(pf, up)) {
			pf.recipe().dig(p.above(2)).dig(up).dig(up.above()).up(up).add(PathStep.Type.ASCEND, out);
		}

		// Dig a stair down.
		BlockPos down = t.below();
		if (mayEndIn(pf, down) && !pf.givenUp(t)) {
			List<BlockPos> breaks = new ArrayList<>(3);
			double dig = pf.clearCost(t.above(), breaks, pen) + pf.clearCost(t, breaks, pen) + pf.clearCost(down, breaks, pen);
			if (dig >= 0 && !breaks.isEmpty()) {
				double under = pf.water(p) ? Air.swimTicks(0, 1, 0) : MoveTimes.off(1, walk);
				out.add(new Candidate(new PathStep(PathStep.Type.DESCEND, p, down, breaks), down.getY(),
						stairDown(walk, under, dig), stairDown(walk, under, pf.dugTicks())));
			}
			pf.newStep();
		}
	}

	/**
	 * Something to stand on, no lava by it, and not a cell a step into it was just given up on (see
	 * Planner#givenUp): only the cell it ends in, or goes through on the way down; sand that falls in after is
	 * dug as ever. First, as these are to hand and what a dig makes of the world isn't.
	 */
	private static boolean mayEndIn(Planner pf, BlockPos cell) {
		return pf.support(cell.below()) && !pf.nearLava(cell) && !pf.givenUp(cell);
	}

	/** A block of tunnel: across, and what's dug (the feet's and the head's blocks). For the estimate, and never more than the step's own, that goes by its recipe (see addSteps). */
	static double tunnel(double walk, double dug) {
		return walk + dug;
	}

	/** A step dug up: across, a jump, and what's dug (the block over the head and the next cell's feet and head). For the estimate, as {@link #tunnel}. */
	static double stairUp(double walk, double dug) {
		return walk + MoveTimes.up(1, walk) + dug;
	}

	/**
	 * A stair dug down: across, down a block ({@code down}: off the edge, or swum), and what's dug (the next
	 * column's three blocks, from the head's height down). The estimate has it as a block of tunnel and a block
	 * dug down, one after the other, through the block between, with every block it digs seen (see {@link #least};
	 * down, by the quicker of a stair's and a shaft's: DigDownMove#least).
	 */
	static double stairDown(double walk, double down, double dug) {
		return walk + down + dug;
	}
}
