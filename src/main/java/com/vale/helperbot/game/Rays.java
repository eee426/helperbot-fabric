package com.vale.helperbot.game;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Lines of sight through the world, the game's way (ClipContext): which shapes stop them, and fluids. */
public final class Rays {
	private Rays() {
	}

	/** Nothing solid (collision boxes, fluids not counted) between the two points. */
	public static boolean clear(BlockGetter world, Vec3 from, Vec3 to) {
		return world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
				.getType() == HitResult.Type.MISS;
	}

	/** The first block whose outline the line hits (what a player's crosshair would pick), or null. */
	public static BlockPos firstBlock(BlockGetter world, Vec3 from, Vec3 to) {
		BlockHitResult hit = world.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
		return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
	}

	/**
	 * What a bucket or a bottle held by {@code holder} would pick: the first block outline or fluid
	 * source the line hits (as Item#getPlayerPOVHitResult does), or null.
	 */
	public static BlockPos firstBlockOrSource(BlockGetter world, Vec3 from, Vec3 to, Entity holder) {
		BlockHitResult hit = world.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, holder));
		return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
	}
}
