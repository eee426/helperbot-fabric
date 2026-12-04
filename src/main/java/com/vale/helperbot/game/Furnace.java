package com.vale.helperbot.game;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * A furnace in the world, worked by hand: its three slots, whether it burns, and what fuel is worth.
 * The slot numbers, the block entity and the fuel table are the game's and change between versions.
 */
public final class Furnace {
	private static final int INPUT = 0, FUEL = 1, RESULT = 2;

	private final Level level;
	private final BlockPos pos;
	private final AbstractFurnaceBlockEntity entity;

	private Furnace(Level level, BlockPos pos, AbstractFurnaceBlockEntity entity) {
		this.level = level;
		this.pos = pos;
		this.entity = entity;
	}

	/** The furnace there, or null if there's none. */
	public static Furnace at(Level level, BlockPos pos) {
		return level.getBlockEntity(pos) instanceof AbstractFurnaceBlockEntity f ? new Furnace(level, pos, f) : null;
	}

	/** What's in the input slot: the stack itself, changing it changes the furnace's. */
	public ItemStack input() {
		return entity.getItem(INPUT);
	}

	/** What's in the fuel slot: the stack itself, changing it changes the furnace's. */
	public ItemStack fuel() {
		return entity.getItem(FUEL);
	}

	public void setInput(ItemStack stack) {
		entity.setItem(INPUT, stack);
	}

	public void setFuel(ItemStack stack) {
		entity.setItem(FUEL, stack);
	}

	/** Takes out what it has made (empty if nothing). */
	public ItemStack takeResult() {
		return entity.removeItemNoUpdate(RESULT);
	}

	/** Takes out everything: input, fuel, results. */
	public List<ItemStack> takeAll() {
		return List.of(entity.removeItemNoUpdate(INPUT), entity.removeItemNoUpdate(FUEL), entity.removeItemNoUpdate(RESULT));
	}

	/** Tells the game its slots were changed by hand (so it saves them and starts cooking). */
	public void changed() {
		entity.setChanged();
	}

	/** Burning now. */
	public boolean lit() {
		BlockState state = level.getBlockState(pos);
		return state.hasProperty(AbstractFurnaceBlock.LIT) && state.getValue(AbstractFurnaceBlock.LIT);
	}

	/** Can it go in as fuel. */
	public static boolean isFuel(Level level, ItemStack stack) {
		return level.fuelValues().isFuel(stack);
	}

	/** Ticks one of it burns for (0 if it isn't fuel). */
	public static int burnTicks(Level level, ItemStack stack) {
		return level.fuelValues().burnDuration(stack);
	}
}
