package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.Furnace;
import com.vale.helperbot.game.Interactions;
import com.vale.helperbot.game.RecipeIndex;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * About what getting something would take: from nothing, an average, worked out through the whole recipe graph
 * once per plan; and by one recipe, less what's in the bag. Only for the order the search tries things in:
 * it may be too high or too low, and rules nothing out (that's PlanFloor).
 */
final class PlanEstimate {
	private final Given given;
	private final ByHunting hunting;
	private final ByMining mining;
	private final ByUsing using;
	private final ByMaking making;

	PlanEstimate(Given given, ByHunting hunting, ByMining mining, ByUsing using, ByMaking making) {
		this.given = given;
		this.hunting = hunting;
		this.mining = mining;
		this.using = using;
		this.making = making;
	}

	/**
	 * Estimated cost of {@code item} from nothing, in two parts: what each one takes, and what's
	 * needed once however many it is (a tool, a station, the trip there). Spread over what comes out
	 * of a recipe, only the first part divides: nine raw iron from one block still take a whole
	 * pickaxe, not a ninth of one. (As one number, iron looked cheaper than the stone pickaxe it
	 * takes, and the planner went for an iron pickaxe to mine iron, and then for zombies.)
	 */
	private record Est(double unit, double once) {
		static final Est NONE = new Est(Double.POSITIVE_INFINITY, 0);

		double of(double n) {
			return unit * n + once;
		}

		double total() {
			return of(1);
		}
	}

	/**
	 * The cheapest of gathering it (with the tool it needs), hunting it, or making it from the
	 * estimates of its ingredients, worked out through the whole recipe graph once per plan. The
	 * full search uses it to try the likely-cheap ways first and skip hopeless ones. (It used to rank
	 * everything that has to be made as one flat "expensive" number, so it couldn't tell
	 * sticks-from-planks from sticks-from-leaves, and searched every recipe of every ingredient until
	 * the search budget ran out.)
	 */
	private Est estimate(Item item) {
		if (!estimates.containsKey(item)) {
			estimateFrom(item);
		}
		return estimates.get(item);
	}

	private final Map<Item, Est> estimates = new HashMap<>();
	/**
	 * Fills in {@link #estimates} for {@code root} and everything it could be made from: collect
	 * that part of the recipe graph, then lower the estimates until nothing changes (recipes go in
	 * circles, e.g. wool dyed from wool of another colour, so a single recursive pass would get
	 * some of them wrong).
	 */
	private void estimateFrom(Item root) {
		List<Item> items = new ArrayList<>();
		java.util.ArrayDeque<Item> queue = new java.util.ArrayDeque<>();
		queue.add(root);
		queue.add(Items.CRAFTING_TABLE);
		queue.add(Items.FURNACE);
		queue.addAll(GameFacts.FUEL_CANDIDATES);
		while (!queue.isEmpty()) {
			Item item = queue.poll();
			if (estimates.containsKey(item)) {
				continue;
			}
			estimates.put(item, Est.NONE);
			items.add(item);
			for (Interactions.Way way : using.usable(item)) {
				queue.add(way.input());
				queue.addAll(using.useTools(way));
			}
			for (RecipeIndex.Craft craft : making.recipes(item)) {
				for (List<Item> ingredient : craft.ingredients()) {
					queue.addAll(ingredient);
				}
			}
			for (RecipeIndex.Smelt smelt : RecipeIndex.smeltsFor(given.level, item)) {
				queue.addAll(smelt.input());
			}
			if (mining.gatherable(item)) {
				queue.addAll(mining.gatherTools(item));
			}
		}
		for (int round = 0; round < 64; round++) {
			boolean changed = false;
			for (Item item : items) {
				Est v = localEstimate(item);
				if (v.total() < estimates.get(item).total() - 1e-6) {
					estimates.put(item, v);
					changed = true;
				}
			}
			if (!changed) {
				break;
			}
		}
	}

	private static Est cheaper(Est a, Est b) {
		return b.total() < a.total() ? b : a;
	}

	/** One item's estimate from the current estimates of what it's made from. */
	private Est localEstimate(Item item) {
		Est best = Est.NONE;
		if (mining.gatherable(item)) {
			Est gather = gatherBase.computeIfAbsent(item, i -> split(mining.gatherCost(i, 1, true), mining.gatherCost(i, SPLIT_AT, true)));
			List<Item> tools = mining.gatherTools(item);
			double tool = tools.isEmpty() && tools != ByMining.NO_PLAIN_TOOL ? 0 : Double.POSITIVE_INFINITY;
			for (Item t : tools) {
				tool = Math.min(tool, estimates.getOrDefault(t, Est.NONE).total());
			}
			best = new Est(gather.unit(), gather.once() + tool);
		}
		for (Interactions.Way way : using.usable(item)) {
			Est input = estimates.getOrDefault(way.input(), Est.NONE);
			Est use = split(using.useCost(way, 1), using.useCost(way, SPLIT_AT));
			double tools = 0;
			for (Item tool : using.useTools(way)) {
				tools += estimates.getOrDefault(tool, Est.NONE).total();
			}
			if (way.kind() == Interactions.Kind.STRIP) {
				tools = Double.POSITIVE_INFINITY; // any one axe
				for (Item axe : using.useTools(way)) {
					tools = Math.min(tools, estimates.getOrDefault(axe, Est.NONE).total());
				}
			}
			best = cheaper(best, new Est(input.unit() + use.unit(), input.once() + use.once() + tools));
		}
		Map<EntityType<?>, Double> prey = hunting.huntSources(item);
		if (!prey.isEmpty()) {
			best = cheaper(best, split(hunting.huntCost(prey, 1), hunting.huntCost(prey, SPLIT_AT)));
		}
		for (RecipeIndex.Craft craft : making.recipes(item)) {
			best = cheaper(best, craftEstimate(craft));
		}
		for (RecipeIndex.Smelt smelt : RecipeIndex.smeltsFor(given.level, item)) {
			best = cheaper(best, smeltEstimate(smelt));
		}
		return best;
	}

	/** How many are costed to tell what one more takes from what it takes to start. */
	private static final int SPLIT_AT = 17;

	/** {@link Est} from the cost of one and of {@link #SPLIT_AT}. */
	private static Est split(double one, double many) {
		if (Double.isNaN(one) || Double.isNaN(many)) {
			return Est.NONE;
		}
		// Never more than the first one took: many can cost far more each (what's near runs out),
		// and an estimate that starts below nothing would rule out everything else.
		double unit = Math.clamp((many - one) / (SPLIT_AT - 1), 0, one);
		return new Est(unit, one - unit);
	}

	private final Map<Item, Est> gatherBase = new HashMap<>();

	/** A station to have: nothing extra if it's the bag's already. */
	private double stationEstimate(Item station) {
		return estimates.getOrDefault(station, Est.NONE).total() + making.stationUse(station);
	}

	/** Per item made, from the current estimates of the ingredients. */
	private Est craftEstimate(RecipeIndex.Craft craft) {
		double unit = Estimates.Planner.CRAFT_PER_OP, once = craft.needsTable() ? stationEstimate(Items.CRAFTING_TABLE) : 0;
		for (Map.Entry<List<Item>, Integer> e : ByMaking.group(craft.ingredients()).entrySet()) {
			Est option = cheapestOption(e.getKey());
			unit += e.getValue() * option.unit();
			once += option.once();
		}
		return new Est(unit / craft.resultCount(), once);
	}

	/** Per item made. */
	private Est smeltEstimate(RecipeIndex.Smelt smelt) {
		Est input = cheapestOption(smelt.input());
		double unit = input.unit() + smelt.cookingTime() * (1 + fuelPerTick());
		return new Est(unit / smelt.resultCount(), input.once() + stationEstimate(Items.FURNACE));
	}

	/** What a tick of burning takes to get, by the cheapest fuel. */
	private double fuelPerTick() {
		double best = Double.POSITIVE_INFINITY;
		for (Item candidate : GameFacts.FUEL_CANDIDATES) {
			int burn = Furnace.burnTicks(given.level, new ItemStack(candidate));
			if (burn > 0) {
				best = Math.min(best, estimates.getOrDefault(candidate, Est.NONE).unit() / burn);
			}
		}
		return Double.isInfinite(best) ? 0 : best;
	}

	private Est cheapestOption(List<Item> ingredient) {
		Est best = Est.NONE;
		for (Item option : ingredient) {
			best = cheaper(best, estimate(option));
		}
		return best;
	}

	/**
	 * What this recipe would take for {@code n} from this bag: the estimates leave out what's in
	 * it, so four strings looked like four spiders, and it went for a sheep instead of making wool.
	 */
	double craftWay(PlanState s, RecipeIndex.Craft craft, int n) {
		int times = craft.times(n);
		double cost = making.craftTicks(craft, times);
		if (craft.needsTable() && s.have(Items.CRAFTING_TABLE) == 0) {
			cost += estimate(Items.CRAFTING_TABLE).total();
		}
		for (Map.Entry<List<Item>, Integer> e : ByMaking.group(craft.ingredients()).entrySet()) {
			cost += stillToGet(s, e.getKey(), e.getValue() * times);
		}
		return cost;
	}

	double smeltWay(PlanState s, RecipeIndex.Smelt smelt, int n) {
		int inputs = smelt.times(n);
		return making.smeltTicks(smelt, inputs) + (s.have(Items.FURNACE) > 0 ? 0 : estimate(Items.FURNACE).total())
				+ stillToGet(s, smelt.input(), inputs);
	}

	private double stillToGet(PlanState s, List<Item> ingredient, int n) {
		int still = s.missing(ingredient, n);
		return still == 0 ? 0 : cheapestOption(ingredient).of(still);
	}

	/** Cheapest-looking first (in the given order if none can be estimated). */
	List<Item> byEstimate(List<Item> options) {
		List<Item> ranked = new ArrayList<>(options);
		ranked.sort(Comparator.comparingDouble(o -> estimate(o).total()));
		return ranked;
	}
}
