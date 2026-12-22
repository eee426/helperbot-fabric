package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

/**
 * From water, swim to any neighbouring water cell: level, diving down, or rising, and across the
 * diagonal on the level (see {@link Stroke}).
 */
final class SwimMove implements Move {
	@Override
	public void tell(Recipe r, BlockPos p) {
		// Feet or head in water: with the feet in an air pocket (a block just dug out) and the head in
		// the water above, it swims up like from anywhere else. It used to need the feet in water: from
		// such a pocket nothing led up, and the breathing layer had to pull it out.
		if (!r.inWater()) {
			return;
		}
		for (Stroke s : Stroke.ALL) {
			r.step().swim(s).add(PathStep.Type.WALK);
		}
	}
}
