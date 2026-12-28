package com.vale.helperbot.path;

import com.vale.helperbot.rules.Conduct;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * Which inventory blocks the bot may spend on bridges and pillars, cheapest first: the ground's own
 * (see knowledge/BuildingSources, set at server start), then planks. And how many it keeps.
 */
public final class BuildingBlocks {

	/** Items the ground gives when dug (see knowledge/BuildingSources), set at server start and on /reload. */
	private static volatile Set<Item> ground = Set.of();

	private BuildingBlocks() {
	}

	public static void setGround(Set<Item> items) {
		ground = Set.copyOf(items);
	}

	/** Lower is spent first; -1 means never use this item for building. */
	private static int priority(ItemStack stack) {
		if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)) {
			return -1;
		}
		Block block = item.getBlock();
		if (com.vale.helperbot.guard.Restrictions.isBlocked(block)) {
			return -1;
		}
		if (!layable(block)) {
			return -1;
		}
		return ground.contains(item) ? 0 : block.defaultBlockState().is(BlockTags.PLANKS) ? 1 : -1;
	}

	/**
	 * A block that can go into a bridge or a pillar: a whole block, that doesn't fall and holds nothing. The one
	 * place that says so: what it lays (here) and where to get more (BuildingSources) both ask it.
	 */
	public static boolean layable(Block block) {
		BlockState state = block.defaultBlockState();
		return !(block instanceof FallingBlock) && !state.hasBlockEntity() && state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
	}

	public static boolean isBuildingBlock(ItemStack stack) {
		return priority(stack) >= 0;
	}

	/** Inventory slot of the block to place next, or -1 if there is none. */
	public static int bestSlot(Inventory inventory) {
		int best = -1;
		int bestPriority = Integer.MAX_VALUE;
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			int p = priority(inventory.getItem(slot));
			if (p >= 0 && p < bestPriority) {
				best = slot;
				bestPriority = p;
			}
		}
		return best;
	}

	/** It has a full stock of them, what a restock tops up to: with that it's never short of blocks for a way. */
	public static boolean stocked(Inventory inventory) {
		return count(inventory) >= Conduct.Building.TOP_UP;
	}

	/** What it lays next, for the plan's world (the bag may run on to another kind half way: as full a block). Null if there is none. */
	static BlockState next(Inventory inventory) {
		int slot = bestSlot(inventory);
		return slot < 0 ? null : ((BlockItem) inventory.getItem(slot).getItem()).getBlock().defaultBlockState();
	}

	public static int count(Inventory inventory) {
		int n = 0;
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (priority(stack) >= 0) {
				n += stack.getCount();
			}
		}
		return n;
	}
}
