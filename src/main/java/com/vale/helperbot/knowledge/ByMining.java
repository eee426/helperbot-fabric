package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.StructureOdds;
import com.vale.helperbot.game.StructureIndex;
import com.vale.helperbot.game.BiomeHints;
import com.vale.helperbot.game.DropAnalysis;
import com.vale.helperbot.game.MobDrops;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.BreakTimes;
import com.vale.helperbot.path.Escape;
import com.vale.helperbot.path.MineCost;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Getting something by mining what drops it: which blocks are around, what tool it takes, what going
 * there and mining takes, and whether only a structure has any. What a block drops is the game's own data
 * (see DropAnalysis), what mining one takes is path/MineCost; going gathering is GatherTask.
 */
final class ByMining {
	private final Given given;
	private final ByHunting hunting;
	/** Where the time went (nanoseconds), for CraftPlanner#stats. */
	long tScan, tRoute, tDrops, tBiome;
	/** Of tScan: asking the drop tables what to look for (the rest is looking at blocks). */
	long tScanKnowledge;
	final Map<Item, Long> scanTimes = new HashMap<>();

	ByMining(Given given, ByHunting hunting) {
		this.given = given;
		this.hunting = hunting;
	}

	/** See CraftPlanner#reuseScans. */
	void reuseScans(ByMining timedOut) {
		sites.putAll(timedOut.sites);
		sourceBlocks.putAll(timedOut.sourceBlocks);
		gatherRate.putAll(timedOut.gatherRate);
	}

	/** Source blocks found nearby, nearest first. */
	private final Map<Item, List<BlockPos>> sites = new HashMap<>();
	private final Map<Item, Set<Block>> sourceBlocks = new HashMap<>();
	/** Expected items per broken block. */
	private final Map<Item, Double> gatherRate = new HashMap<>();

	/** Some block drops it, and it may be gathered at all. */
	boolean gatherable(Item item) {
		return gatherable.computeIfAbsent(item, i -> {
			String restricted = com.vale.helperbot.guard.Restrictions.refusal(i);
			if (restricted != null) {
				given.problems.add(Component.literal(restricted)); // say so, so it isn't taken for "can't find any"
				return false;
			}
			return !given.noGather.contains(i) && Obtainability.refusal(given.level, i) == null
					&& !DropAnalysis.candidates(given.level, given.breaker, i).isEmpty();
		});
	}

	private final Map<Item, Boolean> gatherable = new HashMap<>();

	/**
	 * Ticks to gather {@code n}, from where its sources really are: walking from one to the next,
	 * digging to the ones that are buried, mining each (see MineCost). A tree next to the bot is cheap; chests at the bottom of a mineshaft are not, even
	 * though both are "nearby". (It used to be a flat cost for anything in the loaded chunks, and
	 * dug up four buried chests for ten minutes rather than chop a tree.) With no source nearby:
	 * a trip to a biome that makes it, or NaN if none does (structures only, player-placed).
	 */
	double gatherCost(Item item, int n, boolean quiet) {
		List<BlockPos> found = sites(item);
		Route r = found.isEmpty() ? null : route(item, found);
		if (r == null || r.cost.length == 1) {
			long started = System.nanoTime();
			boolean nowhere = BiomeHints.biomesFor(given.level, sourceBlocks.get(item)).isEmpty();
			tBiome += System.nanoTime() - started;
			// What a structure is built with: only what nothing else gives. Gold blocks are made from
			// ingots, not taken off ruined portals two at a time.
			Set<Holder<Structure>> built = nowhere && onlyInStructures(item) ? StructureIndex.holding(given.level, sourceBlocks.get(item)) : Set.of();
			if (nowhere && built.isEmpty()) {
				if (!quiet) given.problems.add(found.isEmpty() ? Component.literal("附近没有").append(item.getName()).append("，也不知道该去哪找")
						: Component.literal("附近的").append(item.getName()).append("拿不到（挖的时候头得在水下，或者一口气不够），也不知道别处该去哪找"));
				return Double.NaN;
			}
			// To a structure: as far as one that has it, by the chance one does (see StructureOdds).
			return given.ticks(nowhere ? StructureOdds.typicalTrip(given.level, built, sourceBlocks.get(item)) : Estimates.Planner.TRIP_BLOCKS)
					+ Math.ceil(n / Math.max(1e-3, gatherRate(item))) * perSource(item);
		}
		int all = r.cost.length - 1;
		for (int k = 1; k <= all; k++) {
			if (r.yield[k] >= n) {
				return r.cost[k];
			}
		}
		// More than the nearby ones give: the rest at the same cost per item, somewhere else if
		// that's all there is around here.
		double rest = (n - r.yield[all]) * (r.cost[all] / Math.max(1e-3, r.yield[all]));
		return r.cost[all] + rest + (found.size() < Budgets.Planner.MAX_SITES ? given.ticks(Estimates.Planner.TRIP_BLOCKS) : 0);
	}

	/**
	 * One source of it, somewhere it doesn't know yet: the way from the last one, mining it. The
	 * way between them is by how many a chunk of the richest biome has (one in 256 columns: 16
	 * blocks apart, the whole surface: next to each other).
	 */
	private double perSource(Item item) {
		double mine = Double.POSITIVE_INFINITY;
		BlockPos here = given.breaker.blockPosition();
		for (Block block : sourceBlocks.get(item)) {
			mine = Math.min(mine, breakTicks(item, here, block.defaultBlockState()));
		}
		double perChunk = BiomeHints.richest(given.level, sourceBlocks.get(item));
		double apart = perChunk > 0 ? Math.max(1, Math.sqrt(256 / perChunk)) : Estimates.Planner.BETWEEN_SOURCES_BLOCKS;
		return given.ticks(apart) + (Double.isInfinite(mine) ? 0 : mine) + GameFacts.PICKUP_DELAY;
	}

	/**
	 * Ticks to mine this block once, with the tool it would use for the job: the one in the bag, or
	 * the first that gets {@code item} if the bag has none (one the plan makes first).
	 */
	double breakTicks(Item item, BlockPos p, BlockState state) {
		int slot = BreakTimes.bestToolSlot(given.realInventory, state);
		ItemStack tool = slot < 0 ? ItemStack.EMPTY : given.realInventory.getItem(slot);
		if (!com.vale.helperbot.game.Digging.rightTool(tool, state)) {
			List<Item> tools = gatherTools(item);
			if (!tools.isEmpty()) {
				tool = new ItemStack(tools.get(0));
			}
		}
		int ticks = BreakTimes.ticksWith(given.realInventory, tool, given.level, p, state);
		return ticks == Integer.MAX_VALUE ? Double.POSITIVE_INFINITY : ticks;
	}

	/** Visiting the first k sources, cheapest first: what that costs, and how many of the item it gives. */
	private record Route(double[] cost, double[] yield) {
	}

	/**
	 * {@link Route} for every k, worked out once per item and plan. (It used to be redone, columns
	 * of blocks counted again, every time an option was costed: thousands of times for a dyed
	 * carpet, which froze the server for half a minute.) Each source counts what its own block gives:
	 * sticks are 1 per dead bush but 1 in 50 leaves (it used to count every source at the best
	 * rate, so two leaves looked like two sticks, and it went for leaves instead of making sticks).
	 */
	private Route route(Item item, List<BlockPos> found) {
		return routes.computeIfAbsent(item, i -> {
			long started = System.nanoTime();
			Air.Profile air = Air.profile(given.breaker, true, 0, given.mode.runs(given.breaker) ? Air.sprintBlocks(given.breaker) : 0);
			MineCost mining = new MineCost(given.level, given.breaker, air, new Escape(given.level, given.realInventory, air).fromAbove());
			// What mining each takes, once there: under water its share of the dives for all of them. What it won't mine isn't a source.
			Map<BlockPos, Double> work = new HashMap<>();
			for (BlockPos p : found) {
				double dig = breakTicks(item, p, given.level.getBlockState(p)), w = Double.isInfinite(dig) ? Double.NaN : mining.work(p, dig, found.size()) / found.size();
				if (!Double.isNaN(w)) {
					work.put(p, w);
				}
			}
			BlockPos start = given.breaker.blockPosition();
			Map<BlockPos, Double> first = new HashMap<>();
			work.forEach((p, w) -> first.put(p, wayTo(item, given.breaker.getEyePosition(), start, p) + w));
			List<BlockPos> order = new ArrayList<>(work.keySet());
			order.sort(Comparator.comparingDouble(first::get));
			double[] cost = new double[order.size() + 1];
			double[] yield = new double[order.size() + 1];
			BlockPos prev = start;
			for (int k = 0; k < order.size(); k++) {
				BlockPos p = order.get(k);
				// (From the one before: a vein is dug down to once.)
				cost[k + 1] = cost[k] + (k == 0 ? first.get(p) : wayTo(item, Vec3.atCenterOf(prev), prev, p) + work.get(p)) + GameFacts.PICKUP_DELAY;
				yield[k + 1] = yield[k] + DropAnalysis.rate(item, given.level.getBlockState(p).getBlock());
				prev = p;
			}
			tRoute += System.nanoTime() - started;
			return new Route(cost, yield);
		});
	}

	/** Ticks from one place to a source of the item, digging its way in (see MineCost#wayIn) with the tool it will have for that; the sources in between it mines anyway. */
	private double wayTo(Item item, Vec3 eye, BlockPos from, BlockPos to) {
		return given.ticks(Math.sqrt(from.distSqr(to))) + MineCost.wayIn(given.level, eye, to, sourceBlocks.get(item), (q, state) -> breakTicks(item, q, state));
	}

	private final Map<Item, Route> routes = new HashMap<>();

	/** Expected items per broken block. */
	private double gatherRate(Item item) {
		sites(item);
		return gatherRate.getOrDefault(item, 1.0);
	}

	private List<BlockPos> sites(Item item) {
		return sites.computeIfAbsent(item, i -> {
			long started = System.nanoTime();
			Set<Block> blocks = DropAnalysis.candidates(given.level, given.breaker, i).keySet();
			long known = System.nanoTime();
			tScanKnowledge += known - started;
			sourceBlocks.put(i, blocks);
			gatherRate.put(i, DropAnalysis.bestRate(i, blocks));
			List<BlockPos> found = BlockScanner.find(given.level, given.breaker.blockPosition(), Budgets.Planner.NEARBY_CHUNKS,
					state -> blocks.contains(state.getBlock()) && DropAnalysis.dropsFrom(i, state),
					// The same test the gathering step uses: protected chunks and restrictions count.
					p -> com.vale.helperbot.guard.Guard.canBreak(given.level, p, given.level.getBlockState(p)), Budgets.Planner.MAX_SITES);
			long took = System.nanoTime() - started;
			tScan += took;
			scanTimes.put(i, took);
			return found;
		});
	}

	/**
	 * Tools to make before gathering it; empty if the hand or something in the bag will do;
	 * {@link #NO_PLAIN_TOOL} if only something that can't be made does (silk touch: the iron ore
	 * block itself). That last one used to come back empty too, so the estimate read it as "by
	 * hand": smelting iron ore looked cheapest, failed in the full search, and pushed the real way
	 * (raw iron) out of range, leaving hunting zombies for ingots.
	 */
	List<Item> gatherTools(Item item) {
		return gatherTools.computeIfAbsent(item, i -> {
			long started = System.nanoTime();
			List<Item> tools = new ArrayList<>();
			boolean ready = false;
			for (Block block : found(i, DropAnalysis.candidates(given.level, given.breaker, i).keySet())) {
				if (DropAnalysis.handDrops(given.level, given.breaker, block, i)
						|| DropAnalysis.toolSlotFor(given.level, given.breaker, given.realInventory, block, i) != DropAnalysis.NONE) {
					ready = true;
					tools.clear();
					break;
				}
				for (Item tool : DropAnalysis.toolItemsFor(given.level, given.breaker, block, i)) {
					if (!tools.contains(tool)) {
						tools.add(tool);
					}
				}
			}
			tDrops += System.nanoTime() - started;
			return !ready && tools.isEmpty() ? NO_PLAIN_TOOL : tools;
		});
	}

	/**
	 * Of the blocks that drop it, those it would really find: around it, or made by the world
	 * (biomes, see BiomeHints). All of them if none is. Redstone wire gives redstone to a bare hand,
	 * but nobody's laid any in the wild: going by it, redstone looked like it took no pickaxe, and
	 * the ore it found then couldn't be mined.
	 */
	private Collection<Block> found(Item item, Collection<Block> candidates) {
		Set<Block> there = new HashSet<>();
		for (BlockPos p : sites(item)) {
			there.add(given.level.getBlockState(p).getBlock());
		}
		for (Block block : candidates) {
			if (!BiomeHints.perChunk(given.level, List.of(block)).isEmpty()) {
				there.add(block);
			}
		}
		there.retainAll(candidates);
		return there.isEmpty() ? candidates : there;
	}

	/** See {@link #gatherTools}: compared by identity. */
	static final List<Item> NO_PLAIN_TOOL = java.util.Collections.unmodifiableList(new ArrayList<>());

	private final Map<Item, List<Item>> gatherTools = new HashMap<>();

	/**
	 * Nothing out in the world gives it: no biome grows it, no mob drops it, and no recipe makes it
	 * from things that are. The one case where a structure is where to go. A recipe that only leads
	 * back to itself doesn't count: wheat is made from hay bales and hay bales from wheat, and with
	 * "made by a recipe" alone, villages were never looked at for either.
	 */
	private boolean onlyInStructures(Item item) {
		if (worldly == null) {
			worldly = fromTheWorld();
		}
		return !worldly.contains(item);
	}

	/** Everything that comes from out in the world (see #onlyInStructures), worked out once a plan. */
	private Set<Item> worldly;

	/**
	 * What a biome grows or a mob drops, and whatever comes of those (see WhereFrom#spread). What structures are
	 * built of is left out: whatever isn't in this is only to be had from one (see #onlyInStructures).
	 */
	private Set<Item> fromTheWorld() {
		Set<Item> yes = new HashSet<>();
		List<Item> rest = new ArrayList<>();
		for (Item item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
			Set<Block> blocks = sourceBlocks.computeIfAbsent(item, i -> DropAnalysis.candidates(given.level, given.breaker, i).keySet());
			// A mob that spawns out in the world drops it (quietly: not every item's hunt is a problem).
			boolean dropped = given.breaker instanceof Player killer && MobDrops.sources(given.level, killer, item).keySet().stream()
					.anyMatch(hunting::livesHere);
			if (!BiomeHints.biomesFor(given.level, blocks).isEmpty() || dropped) {
				yes.add(item);
			} else {
				rest.add(item);
			}
		}
		WhereFrom.spread(yes, rest, item -> WhereFrom.made(given.level, item, yes, at -> !BiomeHints.biomesFor(given.level, at).isEmpty(), hunting::livesHere));
		return yes;
	}
}
