package com.vale.helperbot.path.moves;

import net.minecraft.core.BlockPos;

/** Into a neighbouring column (8 directions) without digging: walk, step up, jump up, or drop. */
final class WalkMove implements Move {
	@Override
	public void tell(Recipe r, BlockPos p) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (dx != 0 || dz != 0) {
					r.step().onFoot(dx, dz).add(null);
				}
			}
		}
	}
}
