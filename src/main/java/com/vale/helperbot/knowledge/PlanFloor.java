package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.Interactions;
import com.vale.helperbot.game.RecipeIndex;
import com.vale.helperbot.rules.Budgets;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What getting something takes at the very least, never more than the plan would come to: a way that takes
 * more than what's in hand by this alone needn't be searched, and the cheapest plan isn't lost. About what
 * it takes is PlanEstimate.
 */
final class PlanFloor {
	private final Given given;
	private final ByHunting hunting;
	private final ByMining mining;
	private final ByUsing using;
	private final ByMaking making;

	PlanFloor(Given given, ByHunting hunting, ByMining mining, ByUsing using, ByMaking making) {
		this.given = given;
		this.hunting = hunting;
		this.mining = mining;
		this.using = using;
		this.making = making;
	}

	/**
	 * Ticks that getting {@code n} of {@code item} takes at the very least, by the plan's own costs:
	 * what can't be had for less in any way, with nothing in the bag. Gathering and hunting are
	 * what they cost from here; making it is the crafts, the cooking time and the stations it puts
	 * down, plus the floors of the ingredients. Tools, stations made and fuel count for nothing:
	 * the bag may have them. A loop, or a recipe tree too deep, counts for nothing too. So a floor
	 * is never more than what the plan would come to, and a way whose floor is more than what's in
	 * hand can be left alone without losing the cheapest plan.
	 */
	double floor(Item item, double n) {
		if (n <= 0) {
			return 0;
		}
		Map<Integer, Double> known = floors.computeIfAbsent(item, i -> new HashMap<>());
		int count = (int) Math.ceil(n);
		Double cached = known.get(count);
		if (cached != null) {
			return cached;
		}
		if (flooring.size() > Budgets.Planner.MAX_DEPTH || !flooring.add(item)) {
			return 0;
		}
		double best = Double.POSITIVE_INFINITY;
		if (mining.gatherable(item)) {
			double g = mining.gatherCost(item, count, true);
			if (!Double.isNaN(g)) {
				best = g;
			}
		}
		for (Interactions.Way way : using.usable(item)) {
			best = Math.min(best, useFloor(way, count));
		}
		Map<EntityType<?>, Double> prey = hunting.huntSources(item);
		if (!prey.isEmpty()) {
			best = Math.min(best, hunting.huntCost(prey, count));
		}
		for (RecipeIndex.Craft craft : making.recipes(item)) {
			int times = craft.times(count);
			double c = making.craftTicks(craft, times);
			for (Map.Entry<List<Item>, Integer> e : ByMaking.group(craft.ingredients()).entrySet()) {
				c += optionFloor(e.getKey(), e.getValue() * times);
			}
			best = Math.min(best, c);
		}
		for (RecipeIndex.Smelt smelt : RecipeIndex.smeltsFor(given.level, item)) {
			int inputs = smelt.times(count);
			best = Math.min(best, making.smeltTicks(smelt, inputs) + optionFloor(smelt.input(), inputs));
		}
		flooring.remove(item);
		known.put(count, best);
		return best;
	}

	private final Map<Item, Map<Integer, Double>> floors = new HashMap<>();
	/** Items whose floor is being worked out: one met again is a loop (see #floor). */
	private final Set<Item> flooring = new HashSet<>();

	private double optionFloor(List<Item> ingredient, double n) {
		double best = Double.POSITIVE_INFINITY;
		for (Item option : ingredient) {
			best = Math.min(best, floor(option, n));
		}
		return best;
	}

	/** The floor of a way, for what this bag doesn't hold already. */
	double wayFloor(PlanState s, Object way, int n) {
		if (way instanceof RecipeIndex.Craft craft) {
			int times = craft.times(n);
			double c = making.craftTicks(craft, times);
			for (Map.Entry<List<Item>, Integer> e : ByMaking.group(craft.ingredients()).entrySet()) {
				c += optionFloor(e.getKey(), s.missing(e.getKey(), e.getValue() * times));
			}
			return c;
		}
		RecipeIndex.Smelt smelt = (RecipeIndex.Smelt) way;
		int inputs = smelt.times(n);
		return making.smeltTicks(smelt, inputs) + optionFloor(smelt.input(), s.missing(smelt.input(), inputs));
	}

	/** What it takes at the very least (see #floor): the use itself, and the floor of what's used up. */
	double useFloor(Interactions.Way way, int n) {
		double use = using.useCost(way, n);
		return Double.isNaN(use) ? Double.POSITIVE_INFINITY : use + floor(way.input(), n);
	}
}
