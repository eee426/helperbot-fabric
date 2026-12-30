package com.vale.helperbot.knowledge;

import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How far a plan has got: the bag as it would be by then, what was done for that, in order, and what it took.
 * The search tries things on a copy and goes on from the cheapest.
 */
final class PlanState {
	/**
	 * What the plan is for. Never taken from the bag as an ingredient, fuel or anything else inside
	 * its own plan: a white carpet already made is something to hand over, not material (it used to
	 * dye finished white carpets blue and then back to white, because both recipes accept them).
	 */
	private final Item reserved;
	final Map<Item, Integer> inv;
	final List<CraftPlanner.Action> actions;
	double cost;

	PlanState(Item reserved, Map<Item, Integer> inv) {
		this(reserved, inv, new ArrayList<>(), 0);
	}

	private PlanState(Item reserved, Map<Item, Integer> inv, List<CraftPlanner.Action> actions, double cost) {
		this.reserved = reserved;
		this.inv = inv;
		this.actions = actions;
		this.cost = cost;
	}

	PlanState copy() {
		return new PlanState(reserved, new HashMap<>(inv), new ArrayList<>(actions), cost);
	}

	/** Better than {@code other} (which may be null). */
	boolean beats(PlanState other) {
		return other == null || cost < other.cost;
	}

	void become(PlanState other) {
		inv.clear();
		inv.putAll(other.inv);
		actions.clear();
		actions.addAll(other.actions);
		cost = other.cost;
	}

	int have(Item item) {
		return inv.getOrDefault(item, 0);
	}

	/** Take from the bag, except the item being planned for (see {@link #reserved}). */
	int take(Item item, int n) {
		int used = item == reserved ? 0 : Math.min(have(item), n);
		if (used > 0) {
			inv.merge(item, -used, Integer::sum);
		}
		return used;
	}

	/** How many of these still to get, after what the bag holds. */
	int missing(List<Item> ingredient, int n) {
		for (Item option : ingredient) {
			if (option != reserved) {
				n -= have(option);
			}
		}
		return Math.max(0, n);
	}

	void add(Item item, int n) {
		if (n > 0) {
			inv.merge(item, n, Integer::sum);
		}
	}
}
