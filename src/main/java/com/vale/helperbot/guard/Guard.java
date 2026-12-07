package com.vale.helperbot.guard;

import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.Estimates;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * The hard rules. Every break and placement the bot makes is checked here right before it
 * happens, independently of how the path was planned.
 */
public final class Guard {

	private Guard() {
	}

	/** Never walk into or onto these, anywhere in the world, under any rules. */
	public static boolean isNoStep(BlockState state) {
		return Conduct.Footing.NO_STEP.contains(state.getBlock())
				|| state.is(BlockTags.PRESSURE_PLATES)
				|| state.is(BlockTags.DOORS)
				|| state.is(BlockTags.TRAPDOORS)
				|| state.is(BlockTags.FENCE_GATES)
				|| state.is(BlockTags.BUTTONS)
				|| state.is(BlockTags.RAILS);
	}

	public static boolean isDangerous(BlockState state) {
		return Conduct.Footing.DANGEROUS.contains(state.getBlock()) || state.getFluidState().is(FluidTags.LAVA);
	}

	/**
	 * Only the sea has it, and it takes no time to break: what comes with water in it (kelp, sea
	 * grass, sea pickles, coral). The one thing the bot mines with its head under water: that's the
	 * gate, for what the plan may ask and for the hand alike (LocalPathfinder#clearCost,
	 * MovementController#mine). Mining there is 5 to 25 times slower than on shore, and each block
	 * gone changes the water around it: anything else it gets with its head out.
	 */
	public static boolean ofTheSea(BlockState state) {
		return com.vale.helperbot.path.BlockTable.ofTheSea(state); // (worked out once per state, see there)
	}

	/** {@link #ofTheSea}, asked of the block itself: for the table that keeps the answer (path/BlockTable). */
	public static boolean ofTheSeaAsAsked(BlockState state) {
		Block block = state.getBlock();
		return block.defaultBlockState().getFluidState().is(FluidTags.WATER) && block.defaultDestroyTime() == 0;
	}

	/** May the bot break this block, in the way or what a task collects alike? */
	public static boolean canBreak(BlockGetter level, BlockPos pos, BlockState state) {
		return !ProtectionZones.isProtected(level, pos) && !Restrictions.isBlocked(state.getBlock()) && state.getDestroySpeed(level, pos) >= 0
				&& !state.is(Blocks.TNT) && !isNextTo(level, pos, true);
	}

	/**
	 * Extra planning cost (ticks) for risky breaks: a gravity block
	 * coming down, or water flooding in.
	 */
	public static double breakRiskCost(BlockGetter level, BlockPos pos) {
		double cost = 0;
		if (level.getBlockState(pos.above()).getBlock() instanceof FallingBlock) {
			cost += Estimates.Breaking.FALLING_RISK;
		}
		if (isNextTo(level, pos, false)) {
			cost += Estimates.Breaking.FLOOD_RISK;
		}
		return cost;
	}

	/** Lava (lavaOnly) or any liquid next to this block. */
	private static boolean isNextTo(BlockGetter level, BlockPos pos, boolean lavaOnly) {
		for (Direction dir : Direction.values()) {
			var fluid = level.getFluidState(pos.relative(dir));
			if (lavaOnly ? fluid.is(FluidTags.LAVA) : !fluid.isEmpty()) {
				return true;
			}
		}
		return false;
	}
}
