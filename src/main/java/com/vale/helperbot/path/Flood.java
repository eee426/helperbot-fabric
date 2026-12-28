package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;

/**
 * Where a liquid comes into a block that's dug out from: the one place that says, for water and lava alike, they run the same
 * ways. What it means isn't the same: with water in, it's a matter of breath, and the digging goes on (see Air, AfterRoute#dug);
 * where lava would come in nothing is dug (see Guard#canBreak), so how fast it runs, three to six times slower than water, doesn't come into it.
 */
public final class Flood {
	/** What runs in. */
	public enum Liquid {
		WATER, LAVA;

		boolean in(BlockGetter level, BlockPos pos) {
			return this == WATER ? BlockTable.water(level, pos) : level.getFluidState(pos).is(FluidTags.LAVA);
		}
	}

	private Flood() {
	}

	/**
	 * Would it get into this block, dug out? What stands on it and falls comes down with it (see AfterRoute#topFalling), and
	 * what was held back by that comes in after it: a sand bed under the sea, gravel with lava beside it.
	 */
	public static boolean whenDug(BlockGetter level, BlockPos pos, Liquid liquid) {
		BlockPos top = AfterRoute.topFalling(level, pos);
		for (BlockPos c = pos; c.getY() <= top.getY(); c = c.above()) {
			if (open(level, c, liquid)) {
				return true;
			}
		}
		return false;
	}

	/** The same of this one block, whatever stands on it: open, does it get in? From over it, or from beside it. */
	static boolean open(BlockGetter level, BlockPos pos, Liquid liquid) {
		if (liquid.in(level, pos.above()) || fromAbove(level, pos, liquid)) {
			return true;
		}
		for (Direction dir : Direction.Plane.HORIZONTAL) {
			if (liquid.in(level, pos.relative(dir))) {
				return true;
			}
		}
		return false;
	}

	/** Is there some straight above, through open cells only? Then it's about to come down here. (AirField#breathes has the same of its own table, to be quick: change both.) */
	static boolean fromAbove(BlockGetter level, BlockPos cell, Liquid liquid) {
		BlockPos p = cell.above();
		for (int i = 0; i < Air.POCKET_HEIGHT; i++, p = p.above()) {
			if (liquid.in(level, p)) {
				return true;
			}
			if (!Foothold.isPassable(level, p)) {
				return false;
			}
		}
		return false;
	}
}
