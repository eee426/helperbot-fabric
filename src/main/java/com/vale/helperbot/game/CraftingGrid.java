package com.vale.helperbot.game;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * Crafting by hand, the way the recipe book does it: the recipe put into a grid (the bag's 2x2, or
 * a crafting table's 3x3), the result taken out. The menus and slot numbers are the game's.
 */
public final class CraftingGrid {
	private static final int RESULT_SLOT = 0;

	private final ServerPlayer player;
	private final AbstractCraftingMenu menu;

	private CraftingGrid(ServerPlayer player, AbstractCraftingMenu menu) {
		this.player = player;
		this.menu = menu;
	}

	/** The crafting table's grid at {@code table}, or the bag's own if null. */
	public static CraftingGrid open(ServerPlayer player, BlockPos table) {
		return new CraftingGrid(player, table != null
				? new CraftingMenu(0, player.getInventory(), ContainerLevelAccess.create(player.level(), table))
				: player.inventoryMenu);
	}

	/** One craft: the recipe placed from the bag, the result moved into the bag. */
	public void craft(RecipeHolder<CraftingRecipe> recipe) {
		menu.handlePlacement(false, false, recipe, player.level(), player.getInventory());
		menu.quickMoveStack(player, RESULT_SLOT);
	}

	/** Puts anything left in the grid back into the bag. */
	public void close() {
		menu.removed(player);
	}
}
