package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Candidate;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.function.Predicate;

/**
 * From water, swim to any neighbouring water cell: level, diving down, or rising, and across the
 * diagonal on the level (see {@link Stroke}).
 */
final class SwimMove implements Move {
	@Override
	public void addSteps(Planner pf, BlockPos p, double cur, From from, List<Candidate> out) {
		// Feet or head in water: with the feet in an air pocket (a block just dug out) and the head in
		// the water above, it swims up like from anywhere else. It used to need the feet in water: from
		// such a pocket nothing led up, and the breathing layer had to pull it out.
		if (!pf.water(p) && !pf.water(p.above())) {
			return;
		}
		Predicate<BlockPos> open = pf::swimmable;
		for (Stroke s : Stroke.ALL) {
			BlockPos c = s.from(p);
			if (!pf.water(c) || !s.pastCorners(p, open)) {
				continue;
			}
			double f = pf.floor(c);
			if (Double.isNaN(f)) {
				continue;
			}
			pf.recipe().swim(c, f).add(PathStep.Type.WALK, out);
		}
	}

	/**
	 * Into water, head not in a block: across, up or down, timed as the steps are (Air#swimTicks), sprinting
	 * by the same rule (see MoveRules#sprintSwims): where it sets off taken as under water, the best it can
	 * be; where it goes, under water only with the head in water too (at the top it can't sprint).
	 */
	/** It swims on the diagonal on the level too (see addSteps). */
	@Override
	public boolean diagonal() {
		return true;
	}

	@Override
	public double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		if (!feet.water || head.solid()) {
			return Least.NONE;
		}
		boolean sprint = MoveRules.sprintSwims(v.mayRun(), true, head.water);
		// As its steps are timed (Air#swimTicks), across and up or down at once too; never on the diagonal and up or down.
		return switch (way) {
			case ACROSS -> Air.swimTicks(1, 0, 0, sprint);
			case UP -> Air.swimTicks(0, 1, 0, sprint);
			// (With the head out it may be off its feet yet, dropping in from the block over it, its floor dug out:
			// there once it's in, see DigDownMove. That block's down is all but the rest of this.)
			case DOWN -> wet ? Air.swimTicks(0, 1, 0, sprint) : Math.min(Air.swimTicks(0, 1, 0, sprint), MoveTimes.down(1) - MoveTimes.off(1, v.walk()));
			case ACROSS_UP, ACROSS_DOWN -> Air.swimTicks(1, 1, 0, sprint);
			case DIAGONAL_UP, DIAGONAL_DOWN -> Least.NONE;
		};
	}

	/** On the diagonal, past a corner: the column it cuts, room to swim through (see {@link Stroke#corners}). */
	@Override
	public boolean pastCorner(Least.Cell feet, Least.Cell head) {
		// Least.Cell#clear: open (LocalPathfinder#isPassable) or open water (#isOpenWater), as
		// Planner#swimmable asks it but for the blocks the search keeps away from for now (see Avoided).
		return feet.clear() && head.clear();
	}
}
