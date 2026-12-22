package com.vale.helperbot.path;

import com.vale.helperbot.game.Digging;
import com.vale.helperbot.rules.Estimates;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** Picks the best tool the player gave the bot, and says how long mining takes with it: the plans' one answer, by the game's own rules (see Digging). */
public final class BreakTimes {
	private BreakTimes() {
	}

	/**
	 * Worn down to its last point: the bot never uses it (the next use would break the player's
	 * tool), so it's as good as not there. The one rule for this, used by mining, tool choice and
	 * the planner alike (the planner used to count it as a tool it had, planned no new one, and
	 * the mining step then had nothing to mine with).
	 */
	public static boolean usedUp(ItemStack stack) {
		return stack.isDamageableItem() && stack.getDamageValue() >= stack.getMaxDamage() - 1;
	}

	/** Inventory slot (0-35) of the fastest tool for this block, or -1 to use the bare hand. */
	public static int bestToolSlot(Inventory inventory, BlockState state) {
		Digging digging = Digging.of(inventory);
		int best = -1;
		float bestSpeed = digging.progress(ItemStack.EMPTY, state, 1);
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty() || usedUp(stack)) {
				continue;
			}
			float speed = digging.progress(stack, state, 1);
			if (speed > bestSpeed) {
				bestSpeed = speed;
				best = slot;
			}
		}
		return best;
	}

	/** Wear, in ticks, of mining {@code state} once with the tool that would be used for it. */
	public static double wearCost(Inventory inventory, BlockState state) {
		int slot = bestToolSlot(inventory, state);
		if (slot < 0) {
			return 0;
		}
		ItemStack tool = inventory.getItem(slot);
		return tool.isDamageableItem() && tool.getMaxDamage() > 0 ? Estimates.Breaking.REPLACE_TICKS / tool.getMaxDamage() : 0;
	}

	/** Ticks to mine this with the fastest tool in the bag, standing; MAX_VALUE if it can't be. See {@link #ticksWith}. */
	public static int ticks(Inventory inventory, BlockGetter level, BlockPos pos, BlockState state) {
		return ticks(inventory, level, pos, state, 1);
	}

	/** The same where digging goes {@code slower} times slower (afloat, see Air#digPenalty). */
	public static int ticks(Inventory inventory, BlockGetter level, BlockPos pos, BlockState state, double slower) {
		int slot = bestToolSlot(inventory, state);
		return ticksWith(inventory, slot < 0 ? ItemStack.EMPTY : inventory.getItem(slot), level, pos, state, slower);
	}

	/**
	 * Ticks to mine this with exactly this tool (empty: the bare hand), standing, by whoever carries the bag:
	 * the game's own time (see Digging), and the tick that starts it, which makes no progress (see Hands#mine);
	 * what goes at the first hit goes in that. MAX_VALUE if it can't be mined.
	 */
	public static int ticksWith(Inventory inventory, ItemStack tool, BlockGetter level, BlockPos pos, BlockState state) {
		return ticksWith(inventory, tool, level, pos, state, 1);
	}

	private static int ticksWith(Inventory inventory, ItemStack tool, BlockGetter level, BlockPos pos, BlockState state, double slower) {
		float hardness = state.getDestroySpeed(level, pos);
		if (hardness < 0) {
			return Integer.MAX_VALUE;
		}
		double progress = Digging.of(inventory).progress(tool, state, hardness) / slower;
		return progress >= 1 ? 1 : 1 + (int) Math.ceil(1 / progress - 1e-6);
	}
}
