package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.Furnace;
import com.vale.helperbot.game.Interactions;
import com.vale.helperbot.game.DropAnalysis;
import com.vale.helperbot.game.RecipeIndex;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.Mode;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out how to get N of an item from what the bot has: use it from the inventory, craft it,
 * smelt it, or gather it, recursively for every ingredient (and the crafting table, furnace and
 * fuel those need). Every option is costed in rough game ticks and the cheapest kept.
 *
 * <p>Plans against a virtual copy of the inventory, so leftovers of one step (4 planks from a log)
 * feed the next, and stations are made once and reused. The caller executes only the first action
 * and plans again from the real inventory, which absorbs any surprises.
 *
 * <p>Whether something can be had one way from here, and what that takes, is for that way to say:
 * ByMining, ByHunting, ByUsing, ByMaking, each from what's Given. This is the search over them.
 */
public final class CraftPlanner {
	public sealed interface Action permits Gather, Hunt, Craft, Smelt, Use {
	}

	public record Gather(Item item, int count) implements Action {
	}

	/** Kill mobs that drop the item ({@code sources}: mob type -> drops per kill). */
	public record Hunt(Item item, int count, Map<EntityType<?>, Double> sources) implements Action {
	}

	public record Craft(RecipeIndex.Craft recipe, int times) implements Action {
	}

	public record Smelt(RecipeIndex.Smelt recipe, int count) implements Action {
	}

	/**
	 * Make {@code count} by using something on a block or a mob (see Interactions): strip logs,
	 * turn powder into concrete, fill a bucket, milk a cow. {@code mobs}: those of the way's mobs
	 * that are around or live in the world, for a MOB way.
	 */
	public record Use(Interactions.Way way, int count, Map<EntityType<?>, Double> mobs) implements Action {
	}

	/** Actions in order; empty if the inventory already has everything. Null actions = impossible. */
	public record Plan(List<Action> actions, Set<Component> problems, boolean timedOut, double ticks) {
		public boolean possible() {
			return actions != null;
		}
	}

	private int budget = Budgets.Planner.SEARCH_BUDGET;
	private long timeLimit = Budgets.Planner.TIME_LIMIT_NANOS;
	private long deadline;

	/**
	 * Planning again straight after {@code timedOut} ran out of time, from the same place: what it
	 * found around it (where each thing is) is still what's there, so it isn't looked for again,
	 * and this one gets on further in its time. Only for that retry: any other plan looks afresh.
	 */
	public CraftPlanner reuseScans(CraftPlanner timedOut) {
		mining.reuseScans(timedOut.mining);
		return this;
	}

	/** For a test scene: the next plan made gets this little time (once), to see what a timeout does. */
	public static volatile long nextPlanLimitNanos = -1;

	/** For measuring: plan without the time limit. */
	public CraftPlanner unlimited() {
		timeLimit = Long.MAX_VALUE / 4;
		return this;
	}

	/** Search nodes, and time spent looking at the world and at loot tables, of the last plan. */
	public String stats() {
		String slowest = mining.scanTimes.entrySet().stream().sorted(Map.Entry.<Item, Long>comparingByValue().reversed()).limit(4)
				.map(e -> e.getKey() + "=" + e.getValue() / 1_000_000).toList().toString();
		return "节点 " + (Budgets.Planner.SEARCH_BUDGET - budget) + "，扫描资源 " + mining.scanTimes.size() + " 种 " + mining.tScan / 1_000_000 + " ms（其中查掉落表 " + mining.tScanKnowledge / 1_000_000
				+ " ms，看方块 " + (mining.tScan - mining.tScanKnowledge) / 1_000_000 + " ms） " + slowest + "，估路线 " + mining.tRoute / 1_000_000
				+ " ms，掉落判断 " + mining.tDrops / 1_000_000 + " ms，猎物 " + hunting.tHunt / 1_000_000 + " ms，群系 " + mining.tBiome / 1_000_000 + " ms";
	}
	private boolean timedOut;
	/**
	 * What the plan is for. Never taken from the bag as an ingredient, fuel or anything else inside
	 * its own plan: a white carpet already made is something to hand over, not material (it used to
	 * dye finished white carpets blue and then back to white, because both recipes accept them).
	 */
	private Item reserved;

	private final Given given;
	private final ByHunting hunting;
	private final ByMining mining;
	private final ByUsing using;
	private final ByMaking making;

	public CraftPlanner(ServerLevel level, Player breaker, Inventory realInventory, Set<Item> noGather) {
		this(level, breaker, realInventory, noGather, Set.of(), Mode.DEFAULT);
	}

	public CraftPlanner(ServerLevel level, Player breaker, Inventory realInventory, Set<Item> noGather, Mode mode) {
		this(level, breaker, realInventory, noGather, Set.of(), mode);
	}

	public CraftPlanner(ServerLevel level, Player breaker, Inventory realInventory, Set<Item> noGather, Set<Item> noHunt, Mode mode) {
		given = new Given(level, breaker, realInventory, noGather, noHunt, mode);
		hunting = new ByHunting(given);
		mining = new ByMining(given, hunting);
		using = new ByUsing(given, mining, hunting);
		making = new ByMaking(given);
	}

	/** Snapshot of an inventory as item counts. Used-up tools don't count: they won't be used. */
	public static Map<Item, Integer> counts(Inventory inventory) {
		Map<Item, Integer> counts = new HashMap<>();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			ItemStack stack = inventory.getItem(i);
			if (!stack.isEmpty() && !com.vale.helperbot.path.BreakTimes.usedUp(stack)) {
				counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
			}
		}
		return counts;
	}

	/**
	 * Plan for {@code count} more of {@code item}. Whatever of it {@code inventory} holds is ignored:
	 * the caller counts what is already done, and it is never material for its own plan.
	 */
	public Plan plan(Item item, int count, Map<Item, Integer> inventory) {
		Map<Item, Integer> inv = new HashMap<>(inventory);
		inv.remove(item);
		reserved = item;
		long limit = timeLimit;
		if (nextPlanLimitNanos >= 0) {
			limit = nextPlanLimitNanos;
			nextPlanLimitNanos = -1;
		}
		deadline = System.nanoTime() + limit;
		traceOptions = com.vale.helperbot.trace.Trace.on() ? new ArrayList<>() : null;
		State state = new State(inv);
		if (!acquire(state, item, count, 0, new HashSet<>())) {
			if (timedOut) {
				given.problems.add(Component.literal("规划超时（物品链太复杂）"));
			}
			return new Plan(null, given.problems, timedOut, Double.NaN);
		}
		return new Plan(state.actions, given.problems, timedOut, state.cost);
	}

	/**
	 * For the record (see Trace), only while one is kept: each way it weighed for the item asked and
	 * for what that takes directly (depth 0 and 1), with what it came to, so the record says why
	 * the plan is what it is. Null when no record is kept.
	 */
	private List<Map<String, Object>> traceOptions;

	/** See {@link #traceOptions}; null if none were kept. */
	public List<Map<String, Object>> traceOptions() {
		return traceOptions;
	}

	private void option(Item item, int n, int depth, Object way, Object came) {
		if (traceOptions != null && depth <= 1 && traceOptions.size() < 400) {
			traceOptions.add(com.vale.helperbot.trace.Trace.fields("item", item, "n", n, "depth", depth, "way", way, "result", came));
		}
	}

	/** A way's cost over what was spent before it, or why it came to nothing. */
	private static Object came(State before, State after, boolean ok) {
		return ok ? (Object) (after.cost - before.cost) : "failed";
	}

	/** Take from the virtual bag, except the item being planned for (see {@link #reserved}). */
	private int take(State s, Item item, int n) {
		return item == reserved ? 0 : s.take(item, n);
	}

	// ---- search -------------------------------------------------------------------------

	private static final class State {
		final Map<Item, Integer> inv;
		final List<Action> actions;
		double cost;

		State(Map<Item, Integer> inv) {
			this(inv, new ArrayList<>(), 0);
		}

		State(Map<Item, Integer> inv, List<Action> actions, double cost) {
			this.inv = inv;
			this.actions = actions;
			this.cost = cost;
		}

		State copy() {
			return new State(new HashMap<>(inv), new ArrayList<>(actions), cost);
		}

		/** Better than {@code other} (which may be null). */
		boolean beats(State other) {
			return other == null || cost < other.cost;
		}

		void become(State other) {
			inv.clear();
			inv.putAll(other.inv);
			actions.clear();
			actions.addAll(other.actions);
			cost = other.cost;
		}

		int have(Item item) {
			return inv.getOrDefault(item, 0);
		}

		int take(Item item, int n) {
			int used = Math.min(have(item), n);
			if (used > 0) {
				inv.merge(item, -used, Integer::sum);
			}
			return used;
		}

		void add(Item item, int n) {
			if (n > 0) {
				inv.merge(item, n, Integer::sum);
			}
		}
	}

	/** Make {@code n} of {@code item} available (and consumed) in {@code s}. False if impossible. */
	private boolean acquire(State s, Item item, int n, int depth, Set<Item> resolving) {
		n -= take(s, item, n);
		if (n <= 0) {
			return true;
		}
		if (resolving.contains(item) || deadEnd(item, resolving)) {
			return false; // a loop (e.g. iron ingot <-> iron block), or known not to work
		}
		if (depth > Budgets.Planner.MAX_DEPTH || --budget < 0) {
			cutShort++;
			return false; // too deep, or the search has had its share: keep what we have
		}
		if (System.nanoTime() > deadline) {
			timedOut = true;
			cutShort++;
			return false;
		}
		int cutsBefore = cutShort;
		resolving.add(item);
		State best = null;

		if (mining.gatherable(item)) {
			State t = s.copy();
			// The right tool first, if it takes one the bot doesn't have (make it, like any ingredient).
			if (ensureGatherTool(t, item, depth, resolving)) {
				double trip = mining.gatherCost(item, n, !RecipeIndex.craftsFor(given.level, item).isEmpty());
				if (!Double.isNaN(trip)) {
					t.cost += trip;
					t.actions.add(new Gather(item, n));
					best = t;
				}
				option(item, n, depth, "gather", Double.isNaN(trip) ? "no source known" : t.cost - s.cost);
			} else {
				option(item, n, depth, "gather", "no tool");
			}
		} else if (given.noGather.contains(item)) {
			option(item, n, depth, "gather", "ruled out: it failed before in this order");
		}
		for (Interactions.Way way : using.usable(item)) {
			if (best != null && useFloor(way, n) >= best.cost - s.cost) {
				option(item, n, depth, "use " + way.kind() + " " + way.input(), "skipped: at least " + useFloor(way, n));
				continue;
			}
			State t = s.copy();
			boolean ok = useInto(t, way, n, depth, resolving, limit(s, best));
			option(item, n, depth, "use " + way.kind() + " " + way.input(), came(s, t, ok));
			if (ok && t.beats(best)) {
				best = t;
			}
		}
		Map<EntityType<?>, Double> prey = hunting.huntSources(item);
		if (prey.isEmpty() && hunting.problem(item) != null) {
			given.problems.add(hunting.problem(item));
		}
		if (given.noHunt.contains(item)) {
			option(item, n, depth, "hunt", "ruled out: it failed before in this order");
		}
		if (!prey.isEmpty()) {
			State t = s.copy();
			t.cost += hunting.huntCost(prey, n);
			t.actions.add(new Hunt(item, n, prey));
			option(item, n, depth, "hunt " + prey.keySet(), t.cost - s.cost);
			if (t.beats(best)) {
				best = t;
			}
		}
		// Recipes, cheapest-looking first (see estimate). The ones that can't compete aren't
		// searched: what a way takes at the very least (see #floor) already more than what's in hand.
		List<Object> ways = new ArrayList<>();
		Map<Object, Double> wayCost = new HashMap<>();
		int tried = 0;
		for (RecipeIndex.Craft craft : RecipeIndex.craftsFor(given.level, item)) {
			if (tried++ >= Budgets.Planner.MAX_RECIPES) {
				break;
			}
			if (swapsWithin(craft)) {
				continue;
			}
			ways.add(craft);
			wayCost.put(craft, craftWay(s, craft, n));
		}
		for (RecipeIndex.Smelt smelt : RecipeIndex.smeltsFor(given.level, item)) {
			ways.add(smelt);
			wayCost.put(smelt, smeltWay(s, smelt, n));
		}
		ways.sort(Comparator.comparingDouble(wayCost::get));
		for (Object way : ways) {
			// Never ruled out by what it only looks like: the estimate is an average, and an average
			// above twice the best once skipped smelting gold, the way that worked.
			if (best != null && wayFloor(s, way, n) >= best.cost - s.cost) {
				option(item, n, depth, traceWay(way), "skipped: at least " + wayFloor(s, way, n));
				continue;
			}
			State t = s.copy();
			boolean ok = way instanceof RecipeIndex.Craft craft
					? craftInto(t, craft, n, depth, resolving, limit(s, best))
					: smeltInto(t, (RecipeIndex.Smelt) way, n, depth, resolving, limit(s, best));
			option(item, n, depth, traceWay(way), came(s, t, ok));
			if (ok && t.beats(best)) {
				best = t;
			}
		}
		resolving.remove(item);
		option(item, n, depth, "chosen", best == null ? "none" : best.cost - s.cost);
		if (best == null) {
			if (ways.isEmpty() && prey.isEmpty() && hunting.problem(item) == null && !mining.gatherable(item) && using.usable(item).isEmpty()
					&& Obtainability.refusal(given.level, item) == null) {
				given.problems.add(Component.literal("不知道怎么弄到").append(item.getName()).append("：挖、打、做都得不到"));
			}
			if (cutShort == cutsBefore) {
				// Only a real dead end: one that was cut short (too deep, out of budget) may work elsewhere.
				deadEnds.computeIfAbsent(item, i -> new ArrayList<>()).add(new HashSet<>(resolving));
			}
			return false;
		}
		s.become(best);
		return true;
	}

	/** A recipe as the record names it: craft or smelt, and what goes in. */
	private static String traceWay(Object way) {
		if (way instanceof RecipeIndex.Craft c) {
			java.util.Set<Item> in = new java.util.LinkedHashSet<>();
			for (List<Item> ing : c.ingredients()) {
				if (!ing.isEmpty()) {
					in.add(ing.get(0));
				}
			}
			return "craft " + in.stream().map(i -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath()).toList();
		}
		RecipeIndex.Smelt sm = (RecipeIndex.Smelt) way;
		return "smelt " + sm.input().stream().limit(3).map(i -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath()).toList();
	}

	/**
	 * It didn't work with fewer things off limits than now: it won't now either. With estimates
	 * only sorting, every alternative of a failing item gets its try, and without this the same
	 * dead ends were searched over and over until the search budget was gone.
	 */
	private boolean deadEnd(Item item, Set<Item> resolving) {
		List<Set<Item>> known = deadEnds.get(item);
		if (known != null) {
			for (Set<Item> offLimits : known) {
				if (resolving.containsAll(offLimits)) {
					return true;
				}
			}
		}
		return false;
	}

	private final Map<Item, List<Set<Item>>> deadEnds = new HashMap<>();
	/** Searches stopped for depth, budget or time so far: a failure under one of those proves nothing. */
	private int cutShort;

	/**
	 * Branch and bound: a way that already costs more than the best one found can stop there.
	 * Costs only ever add up, so this never loses the cheapest plan, it just skips exploring the
	 * rest of ways that can't win.
	 */
	private static double limit(State from, State best) {
		return best == null ? Double.MAX_VALUE : best.cost;
	}

	private boolean craftInto(State t, RecipeIndex.Craft craft, int n, int depth, Set<Item> resolving, double limit) {
		int times = craft.times(n);
		if (craft.needsTable() && !keepStation(t, Items.CRAFTING_TABLE, depth, resolving)) {
			return false;
		}
		for (Map.Entry<List<Item>, Integer> e : ByMaking.group(craft.ingredients()).entrySet()) {
			if (t.cost >= limit) {
				return false;
			}
			if (!acquireIngredient(t, e.getKey(), e.getValue() * times, depth, resolving)) {
				return false;
			}
		}
		t.cost += making.craftTicks(craft, times);
		t.actions.add(new CraftPlanner.Craft(craft, times));
		t.add(craft.result(), times * craft.resultCount() - n); // leftovers stay in the bag
		return true;
	}

	private boolean smeltInto(State t, RecipeIndex.Smelt smelt, int n, int depth, Set<Item> resolving, double limit) {
		int inputs = smelt.times(n);
		if (!keepStation(t, Items.FURNACE, depth, resolving) || t.cost >= limit
				|| !acquireIngredient(t, smelt.input(), inputs, depth, resolving) || t.cost >= limit
				|| !acquireFuel(t, inputs * smelt.cookingTime(), depth, resolving)) {
			return false;
		}
		t.cost += making.smeltTicks(smelt, inputs);
		t.actions.add(new CraftPlanner.Smelt(smelt, inputs));
		t.add(smelt.result(), inputs * smelt.resultCount() - n);
		return true;
	}

	/** A crafting table or furnace: needed, but not used up. */
	private boolean keepStation(State t, Item station, int depth, Set<Item> resolving) {
		if (t.have(station) > 0) {
			return true;
		}
		if (!acquire(t, station, 1, depth + 1, resolving)) {
			given.problems.add(Component.literal("需要").append(station.getName()).append("，但做不出来"));
			return false;
		}
		t.add(station, 1);
		return true;
	}

	/** Any mix of the accepted items; if more are needed, the cheapest way to get one kind. */
	private boolean acquireIngredient(State t, List<Item> ingredient, int n, int depth, Set<Item> resolving) {
		List<Item> options = ingredient;
		for (Item option : options) {
			n -= take(t, option, n);
			if (n <= 0) {
				return true;
			}
		}
		// Only a few alternatives get a full search, so try the likely-cheap ones: for "any wool but
		// pink", white wool from a sheep, not black wool that first needs dyeing (the recipe lists
		// white last). The rest are for when those turn out not to work.
		State best = null;
		int tried = 0;
		Set<Item> family = options.size() > 1 ? Set.copyOf(options) : null;
		if (family != null) {
			choosing.push(family);
		}
		try {
			for (Item option : byEstimate(options)) {
				if (enough(t, best, tried, option, n)) {
					break;
				}
				tried++;
				State u = t.copy();
				if (acquire(u, option, n, depth + 1, resolving) && u.beats(best)) {
					best = u;
				}
			}
		} finally {
			if (family != null) {
				choosing.pop();
			}
		}
		if (best == null) {
			return false;
		}
		t.become(best);
		return true;
	}

	/**
	 * Families of things it's choosing one of right now (any wool, any bed, any planks): while it
	 * is, none of them is made out of another one of them. Blue wool for "any wool" is made from
	 * white wool and blue dye, not dyed from red wool, itself dyed from green...: that went round all
	 * sixteen colours until the search budget was gone, and a white bed couldn't be planned. A
	 * family of one isn't one: iron ingots from an iron block are fine.
	 */
	private final java.util.ArrayDeque<Set<Item>> choosing = new java.util.ArrayDeque<>();

	/** This recipe makes one of a family being chosen from out of another one of it. */
	private boolean swapsWithin(RecipeIndex.Craft craft) {
		for (Set<Item> family : choosing) {
			if (!family.contains(craft.result())) {
				continue;
			}
			for (List<Item> ingredient : craft.ingredients()) {
				int shared = 0;
				for (Item option : ingredient) {
					if (family.contains(option) && ++shared >= 2) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/** Enough fuel for {@code burnTicks} of smelting: from the bag first, else the cheapest fuel to get. */
	private boolean acquireFuel(State t, int burnTicks, int depth, Set<Item> resolving) {
		List<Item> owned = new ArrayList<>(t.inv.keySet());
		owned.sort(Comparator.comparingInt((Item i) -> Furnace.burnTicks(given.level, new ItemStack(i))).reversed());
		for (Item item : owned) {
			int per = Furnace.burnTicks(given.level, new ItemStack(item));
			if (per <= 0 || item == Items.LAVA_BUCKET) {
				continue; // a lava bucket would come back as an empty bucket: keep it simple
			}
			while (burnTicks > 0 && take(t, item, 1) == 1) {
				burnTicks -= per;
			}
			if (burnTicks <= 0) {
				return true;
			}
		}
		State best = null;
		for (Item candidate : GameFacts.FUEL_CANDIDATES) {
			int per = Furnace.burnTicks(given.level, new ItemStack(candidate));
			if (per <= 0 || resolving.contains(candidate)) {
				continue;
			}
			State u = t.copy();
			if (acquire(u, candidate, Math.ceilDiv(burnTicks, per), depth + 1, resolving)
					&& u.beats(best)) {
				best = u;
			}
		}
		if (best == null) {
			given.problems.add(Component.literal("熔炼需要燃料（煤、木炭、原木、木板等），但弄不到"));
			return false;
		}
		t.become(best);
		return true;
	}

	/**
	 * Make sure the plan has something to mine {@code item} with: the bare hand, a tool already in
	 * the bag (or made earlier in the plan), or else the cheapest tool that works, made first like
	 * any other ingredient (an iron pickaxe before diamonds: it used to just say "can't" unless the
	 * bot happened to own one already). The tool is kept, not used up. False if none can be had.
	 */
	private boolean ensureGatherTool(State t, Item item, int depth, Set<Item> resolving) {
		List<Item> tools = mining.gatherTools(item);
		if (tools == ByMining.NO_PLAIN_TOOL) {
			// Only with something that can't be made (silk touch...): the player has to give it.
			given.problems.add(Component.literal("采").append(item.getName()).append("需要："
					+ DropAnalysis.describeOptions(DropAnalysis.candidates(given.level, given.breaker, item))));
			return false;
		}
		if (tools.isEmpty() || tools.stream().anyMatch(tool -> t.have(tool) > 0)) {
			return true;
		}
		State best = null;
		int tried = 0;
		for (Item tool : byEstimate(tools)) {
			if (enough(t, best, tried, tool, 1)) {
				break;
			}
			tried++;
			State u = t.copy();
			boolean ok = acquire(u, tool, 1, depth + 1, resolving);
			option(item, 1, depth, "tool " + tool, came(t, u, ok));
			if (ok) {
				u.add(tool, 1); // a tool is kept, not used up
				if (u.beats(best)) {
					best = u;
				}
			}
		}
		if (best == null) {
			given.problems.add(Component.literal("采").append(item.getName()).append("要先有").append(tools.get(0).getName()).append("，但做不出来"));
			return false;
		}
		t.become(best);
		return true;
	}

	// ---- estimates ----------------------------------------------------------------------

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
	private double craftWay(State s, RecipeIndex.Craft craft, int n) {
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

	private double smeltWay(State s, RecipeIndex.Smelt smelt, int n) {
		int inputs = smelt.times(n);
		return making.smeltTicks(smelt, inputs) + (s.have(Items.FURNACE) > 0 ? 0 : estimate(Items.FURNACE).total())
				+ stillToGet(s, smelt.input(), inputs);
	}

	private double stillToGet(State s, List<Item> ingredient, int n) {
		int still = missing(s, ingredient, n);
		return still == 0 ? 0 : cheapestOption(ingredient).of(still);
	}

	/** Cheapest-looking first (in the given order if none can be estimated). */
	private List<Item> byEstimate(List<Item> options) {
		List<Item> ranked = new ArrayList<>(options);
		ranked.sort(Comparator.comparingDouble(o -> estimate(o).total()));
		return ranked;
	}

	/**
	 * Enough alternatives tried, with {@code next} up: when what it takes at the very least is
	 * already more than the one in hand, or the search has given each kind its share. As long as
	 * none has worked, the next is tried, however it looks.
	 */
	private boolean enough(State from, State best, int tried, Item next, int n) {
		if (best == null) {
			return false;
		}
		return tried >= Budgets.Planner.MAX_ALTERNATIVES || floor(next, n) >= best.cost - from.cost;
	}

	// ---- floors -----------------------------------------------------------------------------

	/**
	 * Ticks that getting {@code n} of {@code item} takes at the very least, by the plan's own costs:
	 * what can't be had for less in any way, with nothing in the bag. Gathering and hunting are
	 * what they cost from here; making it is the crafts, the cooking time and the stations it puts
	 * down, plus the floors of the ingredients. Tools, stations made and fuel count for nothing:
	 * the bag may have them. A loop, or a recipe tree too deep, counts for nothing too. So a floor
	 * is never more than what the plan would come to, and a way whose floor is more than what's in
	 * hand can be left alone without losing the cheapest plan.
	 */
	private double floor(Item item, double n) {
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
	private double wayFloor(State s, Object way, int n) {
		if (way instanceof RecipeIndex.Craft craft) {
			int times = craft.times(n);
			double c = making.craftTicks(craft, times);
			for (Map.Entry<List<Item>, Integer> e : ByMaking.group(craft.ingredients()).entrySet()) {
				c += optionFloor(e.getKey(), missing(s, e.getKey(), e.getValue() * times));
			}
			return c;
		}
		RecipeIndex.Smelt smelt = (RecipeIndex.Smelt) way;
		int inputs = smelt.times(n);
		return making.smeltTicks(smelt, inputs) + optionFloor(smelt.input(), missing(s, smelt.input(), inputs));
	}

	/** How many of these still to get, after what the bag holds. */
	private int missing(State s, List<Item> ingredient, int n) {
		for (Item option : ingredient) {
			if (option != reserved) {
				n -= s.have(option);
			}
		}
		return Math.max(0, n);
	}

	// ---- using things on blocks and mobs (see Interactions) --------------------------------

	private boolean useInto(State t, Interactions.Way way, int n, int depth, Set<Item> resolving, double limit) {
		switch (way.kind()) {
			case STRIP -> {
				if (!keepAny(t, using.axes(), depth, resolving)) {
					return false;
				}
			}
			case SOLIDIFY -> {
				if (!keepStation(t, Items.WATER_BUCKET, depth, resolving) || !ensureGatherTool(t, way.result(), depth, resolving)) {
					return false;
				}
			}
			default -> {
			}
		}
		double cost = using.useCost(way, n);
		if (Double.isNaN(cost) || Double.isInfinite(cost) || t.cost >= limit) {
			return false;
		}
		if (!acquire(t, way.input(), n, depth + 1, resolving)) {
			return false;
		}
		t.cost += cost;
		t.actions.add(new Use(way, n, way.kind() == Interactions.Kind.MOB ? using.mobsFor(way) : Map.of()));
		return true;
	}

	/** One of these in the bag, kept: the one there, or the cheapest-looking one that can be made. */
	private boolean keepAny(State t, List<Item> tools, int depth, Set<Item> resolving) {
		for (Item tool : tools) {
			if (t.have(tool) > 0) {
				return true;
			}
		}
		int tried = 0;
		for (Item tool : byEstimate(tools)) {
			if (tried++ >= Budgets.Planner.MAX_ALTERNATIVES) {
				break;
			}
			State u = t.copy();
			if (acquire(u, tool, 1, depth + 1, resolving)) {
				u.add(tool, 1);
				t.become(u);
				return true;
			}
		}
		if (!tools.isEmpty()) {
			given.problems.add(Component.literal("需要").append(tools.get(0).getName()).append("，但做不出来"));
		}
		return false;
	}

	/** What it takes at the very least (see #floor): the use itself, and the floor of what's used up. */
	private double useFloor(Interactions.Way way, int n) {
		double use = using.useCost(way, n);
		return Double.isNaN(use) ? Double.POSITIVE_INFINITY : use + floor(way.input(), n);
	}
}
