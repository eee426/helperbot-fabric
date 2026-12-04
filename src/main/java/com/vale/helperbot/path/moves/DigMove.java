package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.Estimates;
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
		digOutUnder(pf, p, from.digPenalty(), out);
	}

	/**
	 * Out of a dry mine, up through the roof into the water over it (the sea bed from below). With
	 * the head in the air it may (see Guard#ofTheSea); once through it's swimming. It ends in the
	 * roof's cell: that's water by then, as the world it plans on doesn't show, with water overhead
	 * it goes on from there as from any other (see SwimMove).
	 */
	private static void digOutUnder(Planner pf, BlockPos p, double pen, List<Candidate> out) {
		BlockPos head = p.above(), roof = head.above();
		if (pf.water(head) || !pf.water(roof.above()) || !pf.inWindow(roof.above()) || pf.water(roof) || pf.nearLava(roof) || pf.givenUp(roof)) {
			return;
		}
		List<BlockPos> breaks = new ArrayList<>(2);
		pf.resetDig();
		double dig = pf.clearCost(head, breaks, pen) + pf.clearCost(roof, breaks, pen);
		if (dig >= 0 && !breaks.isEmpty()) {
			double swim = Air.swimTicks(0, 2, 0, false); // (the same as least says for it: see there)
			out.add(new Candidate(new PathStep(PathStep.Type.WALK, p, roof, breaks), roof.getY(), swim + dig, swim + pf.dugTicks()));
		}
	}

	/**
	 * Tunnelling in (feet and head dug), digging a step up (the new head's cell at least: the cell it
	 * stands in was the head's), a stair down (the cell it goes down into at least). With the head under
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
				yield f + h == 0 ? Least.NONE : v.walk() + f + h; // (nothing to dig: walking's)
			}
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
			case DOWN -> {
				double f = Least.dig(feet, under);
				yield f == 0 ? Least.NONE : v.fall() + f;
			}
		};
	}

	private static void digInto(Planner pf, BlockPos p, Direction d, double pen, List<Candidate> out) {
		BlockPos t = p.relative(d);
		if (!pf.inWindow(t)) {
			return;
		}
		double walk = pf.walkCost();
		// (Not into a cell a step into it was just given up on, see Planner#givenUp: only the cell it
		// ends in, or goes through on the way down; sand that falls in after is dug as ever.)
		// Tunnel forward.
		List<BlockPos> breaks = new ArrayList<>(2);
		pf.resetDig();
		double dig = pf.clearCost(t, breaks, pen) + pf.clearCost(t.above(), breaks, pen);
		if (dig >= 0 && !breaks.isEmpty() && pf.support(t.below()) && !pf.nearLava(t) && !pf.givenUp(t)) {
			out.add(new Candidate(new PathStep(PathStep.Type.WALK, p, t, breaks), t.getY(), walk + dig, walk + pf.dugTicks()));
		}

		// Dig out a step and climb onto it.
		BlockPos up = t.above();
		breaks = new ArrayList<>(3);
		pf.resetDig();
		dig = pf.clearCost(p.above(2), breaks, pen) + pf.clearCost(up, breaks, pen) + pf.clearCost(up.above(), breaks, pen);
		if (dig >= 0 && !breaks.isEmpty() && pf.support(t) && !pf.nearLava(up) && !pf.givenUp(up)) {
			out.add(new Candidate(new PathStep(PathStep.Type.ASCEND, p, up, breaks), up.getY(),
					walk + Estimates.Moves.ASCEND_EXTRA + dig, walk + Estimates.Moves.ASCEND_EXTRA + pf.dugTicks()));
		}

		// Dig a stair down.
		BlockPos down = t.below();
		breaks = new ArrayList<>(3);
		pf.resetDig();
		dig = pf.clearCost(t.above(), breaks, pen) + pf.clearCost(t, breaks, pen) + pf.clearCost(down, breaks, pen);
		if (dig >= 0 && !breaks.isEmpty() && pf.support(down.below()) && !pf.nearLava(down) && !pf.givenUp(down) && !pf.givenUp(t)) {
			out.add(new Candidate(new PathStep(PathStep.Type.DESCEND, p, down, breaks), down.getY(),
					walk + DigDownMove.down(pf, p) + dig, walk + DigDownMove.down(pf, p) + pf.dugTicks()));
		}
	}
}
