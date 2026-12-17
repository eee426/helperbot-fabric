package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a route has changed of the world by the time it's where it is: which block is now what, the
 * latest first; null for nothing. It says what a cell is, not how it came to be so: dug, flooded, laid
 * or anything a later move does is a block like any other. Each route goes on from the one it came from,
 * so they share what they have in common. Asked through {@link AfterRoute}, as the world is.
 *
 * <p>It used to be two lists, of cells dug and of cells flooded, and who asked had to know of both.
 */
record Changes(BlockPos pos, BlockState state, Changes next, long columns) {
	/** {@code columns}: a bit for each column changed (several share one): no bit, and nothing in it has been. */
	Changes(BlockPos pos, BlockState state, Changes next) {
		this(pos, state, next, (next == null ? 0 : next.columns) | column(pos.getX(), pos.getZ()));
	}

	/** The bit of a column: neighbours, which a step asks about together, each have their own. */
	static long column(int x, int z) {
		return 1L << ((x & 7) << 3 | z & 7);
	}
}
