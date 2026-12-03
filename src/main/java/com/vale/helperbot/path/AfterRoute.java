package com.vale.helperbot.path;

import com.vale.helperbot.guard.InDimension;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * The world as a route leaves it round where it ends: what it dug is open, and what it let the water
 * into is water. What's judged at a route's end (the goal: in reach, in sight, the head out of the
 * water, see LocalPathfinder) is judged on this. The route is those digs: walked, they're done, or it
 * fails there and is planned again from the world as it is.
 *
 * <p>Judged on the world as it was, the cells a route had just dug were still in the way, and the water
 * it let in wasn't there. Digging down beside a block of coal, its own shaft hid the coal from the
 * cell over it, and the route dug on down through the coal to stand under where it had been; and a cell
 * dug into a lake's bank was "head out of the water" for mining from (see BUGS.md, 2026-12-03).
 */
final class AfterRoute implements BlockGetter, InDimension {
	private static final BlockState OPEN = Blocks.AIR.defaultBlockState();
	private static final BlockState WATER = Blocks.WATER.defaultBlockState();

	/** The world as it is. */
	final BlockGetter world;
	private final LocalPathfinder.Dug dug;
	private final LocalPathfinder.Wet wet;

	AfterRoute(BlockGetter world, LocalPathfinder.Dug dug, LocalPathfinder.Wet wet) {
		this.world = world;
		this.dug = dug;
		this.wet = wet;
	}

	/** The world under a view of it: what's loaded, generated, the dimension's roof are its own. */
	static BlockGetter under(BlockGetter world) {
		return world instanceof AfterRoute view ? view.world : world;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		if (LocalPathfinder.Wet.has(wet, pos)) {
			return WATER;
		}
		return LocalPathfinder.Dug.has(dug, pos) ? OPEN : world.getBlockState(pos);
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public BlockEntity getBlockEntity(BlockPos pos) {
		return LocalPathfinder.Wet.has(wet, pos) || LocalPathfinder.Dug.has(dug, pos) ? null : world.getBlockEntity(pos);
	}

	@Override
	public int getHeight() {
		return world.getHeight();
	}

	@Override
	public int getMinY() {
		return world.getMinY();
	}

	@Override
	public ResourceKey<Level> dimension() {
		return world instanceof InDimension copy ? copy.dimension() : ((Level) world).dimension();
	}
}
