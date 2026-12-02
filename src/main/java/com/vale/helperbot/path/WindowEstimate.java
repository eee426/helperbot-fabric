package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;

/**
 * What's left from a block to the target, worked out from the blocks of the search's window, for the
 * order the search looks at cells in (see LocalPathfinder#heuristic): the coarse-cell map (CostMap) or
 * the block-by-block one (BlockMap).
 */
interface WindowEstimate {
	/** What's left from here at the least. */
	double ticks(BlockPos pos);

	/** Time it took so far (for the TE scenes). */
	long nanos();
}
