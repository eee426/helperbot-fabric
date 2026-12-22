package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Candidate;
import com.vale.helperbot.path.Escape;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * Straight down into the cell underfoot: dig it out and drop in (standing), or, if it's open
 * already (an air pocket left by a block just dug out under water, before the water flows in),
 * just drop in. Without the second, nothing led into an open cell right below: walking only goes
 * sideways, swimming only into water; the bot hovered over a drop in such a pocket and found no way to it.
 * With water under the floor (ice on a pond, a roof over a flooded cave) it lands in that water.
 */
final class DigDownMove implements Move {
	/**
	 * Down into it: dug out first (standing in the cell over it: water there is the head under, and with
	 * the head under only what's of the sea is dug), or open already; either way with something right
	 * under it to land on (see addSteps: a floor in the cell below, support or water under the dug one),
	 * a block down and no more. Without that it said an open shaft could be gone down a block at a time
	 * at falling speed, round the rule of the drop (TE9: a shaft 30 deep, 102 for what takes 752).
	 */
	@Override
	public double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		if (way != Least.Way.DOWN || feet.water || feet.drop > 0) {
			return Least.NONE; // (into water: SwimMove's; further down: walking's drop)
		}
		// (A block down and no more: a block's fall, not the least a block of a long one. A stair dug down goes
		// through here too, the block after its tunnel's (see DigMove), and that's quicker: it's falling
		// before it's done going across. Which it is the estimate doesn't know. Swum down into water it's longer.)
		return digDown(Math.min(MoveTimes.down(1), MoveTimes.off(1, v.walk())), Least.dig(feet, wet || head.water));
	}

	/** Down a block ({@code down}) into the cell dug out: for the estimate. */
	static double digDown(double down, double dug) {
		return down + dug;
	}

	@Override
	public void addSteps(Planner pf, BlockPos p, double cur, From from, List<Candidate> out) {
		BlockPos below = p.below(), under = below.below();
		if (pf.passable(below)) {
			double f = pf.floor(below);
			if (!Double.isNaN(f) && f < cur - 1e-3) {
				pf.recipe().fall(below, f).add(PathStep.Type.DESCEND, out);
			}
			return;
		}
		if (!from.canAct() || !from.standing() || pf.nearLava(below) || pf.givenUp(below)) {
			return; // (given up: a step down into it just kept failing, see Planner#givenUp)
		}
		if (pf.support(under)) {
			pf.recipe().dig(below).fall(below, below.getY()).add(PathStep.Type.DESCEND, out);
		} else if (pf.water(under) && !pf.givenUp(under)) {
			// Through the floor, into the water two down. Ice turns to water when broken, so the head
			// is under; other blocks (packed ice) leave a hole, and it floats with its head in that.
			pf.recipe().dig(below).fall(under).add(PathStep.Type.DESCEND, out);
		}
	}
}
