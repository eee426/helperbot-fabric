package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

/**
 * Straight down into the cell underfoot: dig it out and drop in (standing), or, if it's open
 * already (an air pocket left by a block just dug out under water, before the water flows in),
 * just drop in. Without the second, nothing led into an open cell right below: walking only goes
 * sideways, swimming only into water; the bot hovered over a drop in such a pocket and found no way to it.
 * With water under the floor (ice on a pond, a roof over a flooded cave) it lands in that water.
 */
final class DigDownMove implements Move {
	@Override
	public void tell(Recipe r, BlockPos p) {
		BlockPos below = p.below();
		r.step().open(below).floor(below).fall(below).add(PathStep.Type.DESCEND);
		if (!r.mayDigDown()) {
			return;
		}
		r.step().onto(below).dig(below).fall(below).addDug(PathStep.Type.DESCEND);
		// Through the floor, into the water two down. Ice turns to water when broken, so the head
		// is under; other blocks (packed ice) leave a hole, and it floats with its head in that.
		BlockPos under = below.below();
		r.step().water(under).safe(below).dig(below).through(below).fall(under).addDug(PathStep.Type.DESCEND);
	}
}
