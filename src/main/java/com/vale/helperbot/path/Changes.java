package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a route has changed of the world by the time it's where it is: which block is now what, the
 * latest first; null for nothing. It says what a cell is, not how it came to be so: dug, flooded or
 * anything a later move does is a block like any other. Asked through {@link AfterRoute}, as the world is.
 *
 * <p>It used to be two lists, of cells dug and of cells flooded, and who asked had to know of both.
 */
record Changes(BlockPos pos, BlockState state, Changes next) {
	/** What {@code pos} is now, or null if the route hasn't changed it. */
	static BlockState at(Changes c, BlockPos pos) {
		for (; c != null; c = c.next) {
			if (c.pos.equals(pos)) {
				return c.state;
			}
		}
		return null;
	}

	/** The route made water of {@code pos}. */
	static boolean water(Changes c, BlockPos pos) {
		BlockState now = at(c, pos);
		return now != null && BlockTable.water(now);
	}

	/**
	 * Those within {@code keep} of {@code to} each way, in the same order: further back they don't touch
	 * what the route does next. Shared as they are, as far as nothing's dropped.
	 */
	static Changes near(Changes c, BlockPos to, int keep) {
		if (c == null) {
			return null;
		}
		Changes rest = near(c.next, to, keep);
		if (Math.max(Math.abs(c.pos.getX() - to.getX()), Math.max(Math.abs(c.pos.getY() - to.getY()),
				Math.abs(c.pos.getZ() - to.getZ()))) > keep) {
			return rest;
		}
		return rest == c.next ? c : new Changes(c.pos, c.state, rest);
	}
}
