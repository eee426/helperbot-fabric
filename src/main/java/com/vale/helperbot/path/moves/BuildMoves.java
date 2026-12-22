package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.path.Candidate;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;

/** Moves that place a block: bridge forward, pillar up. Open rules and blocks in the bag only. */
final class BuildMoves {
	private BuildMoves() {
	}

	/**
	 * Place a block in front, below foot level, and walk onto it (over a gap or water).
	 *
	 * <p>No "is there something to place against" check: we only get here standing on a full block,
	 * and the new block goes right next to it.
	 */
	static final class Bridge implements Move {
		@Override
		public void addSteps(Planner pf, BlockPos p, double cur, From from, List<Candidate> out) {
			if (!from.canAct() || !from.standing() || !MoveRules.mayBuild(pf.canBuild(), false)) {
				return;
			}
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos t = p.relative(d);
				BlockPos under = t.below();
				if (!pf.passable(t) || !pf.passable(t.above()) || !Double.isNaN(pf.floor(t))
						|| !pf.canPlace(under) || pf.nearLava(t)) {
					continue;
				}
				out.add(new Candidate(new PathStep(PathStep.Type.WALK, p, t, List.of(), under), t.getY(), price(pf.walkCost()), pf.walkCost() + MoveTimes.LAY));
			}
		}

		/** Across into the open, a block laid under it first; not from the water (see addSteps). */
		@Override
		public double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
			return way == Least.Way.ACROSS && !wet && MoveRules.mayBuild(v.canBuild(), false) && feet.open && head.clear()
					? price(v.walk()) : Least.NONE;
		}

		/** Across, a block laid first, and what the block is worth: the one price, planned and estimated. */
		static double price(double walk) {
			return walk + MoveTimes.LAY + Estimates.Moves.BLOCK_USED;
		}
	}

	/** Jump and place a block under ourselves. */
	static final class Pillar implements Move {
		@Override
		public void addSteps(Planner pf, BlockPos p, double cur, From from, List<Candidate> out) {
			if (!from.canAct() || !from.standing() || !MoveRules.mayBuild(pf.canBuild(), false)) {
				return;
			}
			BlockPos up = p.above();
			// (passable: not where it's steering round either. A player standing in it, which no plan
			// sees, refused the block every time; the step went on the list after three, and the next
			// plan, not looking, put it there again: it jumped on the spot till the player moved.)
			if (!pf.passable(up) || !pf.canPlace(p) || !MoveRules.mayBuild(pf.canBuild(), pf.water(p))) {
				return;
			}
			List<BlockPos> breaks = new ArrayList<>(1);
			double dig = pf.clearCost(p.above(2), breaks, from.digPenalty());
			if (dig >= 0 && !pf.nearLava(up) && !pf.water(p)) { // (nor with the water that let in under it by then)
				out.add(new Candidate(new PathStep(PathStep.Type.PILLAR, p, up, breaks, p), up.getY(), price(dig), MoveTimes.PILLAR + pf.dugTicks()));
			}
		}

		/** Up into the open, a block laid under it mid-jump, the head's cell dug if it must be; not in water. */
		@Override
		public double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
			return way == Least.Way.UP && !wet && MoveRules.mayBuild(v.canBuild(), feet.water) && feet.open
					? price(Least.dig(head, false)) : Least.NONE;
		}

		/** A jump, a block laid under it and what that is worth, and what's dug over the head: the one price, planned and estimated. */
		static double price(double dug) {
			return MoveTimes.PILLAR + Estimates.Moves.BLOCK_USED + dug;
		}
	}
}
