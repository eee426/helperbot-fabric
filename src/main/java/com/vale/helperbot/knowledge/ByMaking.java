package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.RecipeIndex;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.BreakTimes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Getting something out of a recipe: what the crafting or smelting itself takes, putting the station down and
 * all. What goes in is apart: the search gets that, or an estimate or a floor stands for it.
 */
final class ByMaking {
	private final Given given;

	ByMaking(Given given) {
		this.given = given;
	}

	/** Ticks to do this recipe so many times, putting the table down (one there is, or the bag has) and all. */
	double craftTicks(RecipeIndex.Craft craft, int times) {
		return Estimates.Planner.CRAFT_PER_OP * times + (craft.needsTable() ? stationUse(Items.CRAFTING_TABLE) : 0);
	}

	/** Ticks to smelt so many inputs, putting the furnace down and all; the fuel is apart. */
	double smeltTicks(RecipeIndex.Smelt smelt, int inputs) {
		return stationUse(Items.FURNACE) + (double) inputs * smelt.cookingTime();
	}

	/**
	 * A station used once: putting it down, and picking it up again if it can (without the right
	 * tool it stays where it is).
	 */
	double stationUse(Item station) {
		BlockState state = Block.byItem(station).defaultBlockState();
		int slot = BreakTimes.bestToolSlot(given.realInventory, state);
		ItemStack tool = slot < 0 ? ItemStack.EMPTY : given.realInventory.getItem(slot);
		if (!com.vale.helperbot.game.Digging.rightTool(tool, state)) {
			return Estimates.Planner.PLACE_TICKS;
		}
		return Estimates.Planner.PLACE_TICKS + BreakTimes.ticksWith(given.realInventory, tool, given.level, given.breaker.blockPosition(), state) + GameFacts.PICKUP_DELAY;
	}

	/** The recipes the search would try for this item. */
	List<RecipeIndex.Craft> recipes(Item item) {
		List<RecipeIndex.Craft> all = RecipeIndex.craftsFor(given.level, item);
		return all.size() > Budgets.Planner.MAX_RECIPES ? all.subList(0, Budgets.Planner.MAX_RECIPES) : all;
	}

	static Map<List<Item>, Integer> group(List<List<Item>> ingredients) {
		Map<List<Item>, Integer> grouped = new LinkedHashMap<>();
		for (List<Item> ingredient : ingredients) {
			grouped.merge(ingredient, 1, Integer::sum);
		}
		return grouped;
	}
}
