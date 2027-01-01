package com.vale.helperbot.task;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.knowledge.BlockScanner;
import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.MineCost;
import com.vale.helperbot.path.MineSpot;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.trace.Trace;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Of what there is round here, which one to go for first: asked by every step that walks to something to get something, a block to
 * mine, a mob to hit or milk, an item on the ground, water for a bucket. The step says what will do, and what each takes once it's
 * there and how many it gives; this lists what's there, less what's out of reach (see {@link OutOfReach}), prices it and picks. What turns
 * out in the pricing not to be had at all it puts down there as well.
 *
 * <p>What goes in here: choosing among things it sees and then walks to. What doesn't: which way to look when there are none, or which
 * structure ({@link Expedition}, {@link Explorer}); whom to fight first (bot/Fight); where to flee to (path/Escape, LavaExit, ZoneExit);
 * which tool, weapon or food. Going there is the step's own, by the movement, and so is saying that the trip failed (OutOfReach#tripFailed);
 * {@link WayTo} sets the movement looking only because the way it finds is the choice.
 *
 * <p>There are three ways of picking: the cheapest by estimate (blocks to mine, items), the nearest (mobs, what fills a bucket, ground
 * to dig for building blocks), and the first a search comes to ({@link WayTo}: what's under water).
 */
final class WhichOne {
	/** The order's: what it can't get to. */
	private final OutOfReach unreachable;
	/** What it remembers, a step long (see Memory.Choosing). */
	private final Memory.Choosing memory = new Memory.Choosing();

	WhichOne(OutOfReach unreachable) {
		this.unreachable = unreachable;
	}

	// ---- what there is ----------------------------------------------------------------------

	/** Blocks in the loaded chunks round it that it may go for, nearest first, {@code max} at most (see BlockScanner). */
	List<BlockPos> blocks(BotPlayer bot, int chunks, Predicate<BlockState> match, Predicate<BlockPos> ok, int max) {
		return BlockScanner.find(bot.level(), bot.blockPosition(), chunks, match, p -> !unreachable.covers(bot, p) && ok.test(p), max);
	}

	/** Mobs or items within {@code radius} that it may go for: alive, not out of reach, not in a protected chunk. */
	<E extends Entity> List<E> around(BotPlayer bot, Class<E> kind, double radius, Predicate<E> ok) {
		return bot.level().getEntitiesOfClass(kind, bot.getBoundingBox().inflate(radius), e -> e.isAlive() && ok.test(e)
				&& !unreachable.covers(bot, e) && !ProtectionZones.isProtected(bot.level(), e.blockPosition()));
	}

	private List<ItemEntity> items(BotPlayer bot, Item item, double radius) {
		return around(bot, ItemEntity.class, radius, e -> e.getItem().is(item));
	}

	/** How many of it lie on the ground within {@code radius}, where it may go for them. */
	int lying(BotPlayer bot, Item item, double radius) {
		return items(bot, item, radius).stream().mapToInt(e -> e.getItem().getCount()).sum();
	}

	// ---- what it costs ----------------------------------------------------------------------

	/**
	 * Ticks it takes to get the one {@code at} there, per item it gives: the way, not counting the digging of {@code free} blocks (see
	 * MineCost#way), and the {@code work} once it's there. The one sum for blocks, mobs and items, or they couldn't be weighed against each other. NaN if {@code work} is: it can't be done.
	 */
	static double cost(BotPlayer bot, BlockPos at, Set<Block> free, double work, double gives) {
		return Double.isNaN(work) ? work : (MineCost.way(bot.level(), bot, at, free) + work) / gives;
	}

	/** How many of those {@code needed} an item on the ground is good for. */
	static int gives(ItemEntity e, int needed) {
		return Math.max(1, Math.min(e.getItem().getCount(), needed));
	}

	/** Whether the breath lasts to an item under water is for the planner to say. */
	private double cost(BotPlayer bot, ItemEntity e, int needed) {
		double reckoned = cost(bot, e.blockPosition(), Set.of(), 0, gives(e, needed));
		Memory.Choosing.Known known = memory.known.get(e.getUUID());
		return known == null || e.position().distanceTo(known.itemAt()) > Budgets.Steps.REAIM_DISTANCE ? reckoned
				: Math.max(reckoned, known.ticks() / gives(e, needed));
	}

	/** The planner found the way to it takes {@code ticks}: no less than that from now on, for as long as it stays where it is. */
	void priced(ItemEntity e, double ticks) {
		memory.known.put(e.getUUID(), new Memory.Choosing.Known(ticks, e.position()));
	}

	// ---- which --------------------------------------------------------------------------------

	/** The nearest there is of those blocks (see {@link #blocks}); null if none. */
	BlockPos nearestBlock(BotPlayer bot, int chunks, Predicate<BlockState> match, Predicate<BlockPos> ok) {
		List<BlockPos> found = blocks(bot, chunks, match, ok, 1);
		return found.isEmpty() ? null : found.get(0);
	}

	/** The one with the fewest failed trips to it (see OutOfReach#tries), and of those the nearest; null if there are none. */
	<E extends Entity> E nearest(BotPlayer bot, List<E> of) {
		return of.stream().min(Comparator.<E>comparingInt(unreachable::tries).thenComparingDouble(bot::distanceToSqr)).orElse(null);
	}

	/** Of the items on the ground: the cheapest (null: there's none), what it costs, and how many lie there in all. */
	record OnTheGround(ItemEntity item, double cost, int lying) {
		/** There is one, and it's no dearer than something at that cost. */
		boolean beats(double other) {
			return item != null && cost <= other;
		}
	}

	OnTheGround onTheGround(BotPlayer bot, Item item, double radius, int needed) {
		ItemEntity best = null;
		double bestCost = Double.POSITIVE_INFINITY;
		int lying = 0;
		for (ItemEntity e : items(bot, item, radius)) {
			lying += e.getItem().getCount();
			double cost = cost(bot, e, needed);
			if (cost < bestCost) {
				bestCost = cost;
				best = e;
			}
		}
		return new OnTheGround(best, bestCost, lying);
	}

	/**
	 * Of blocks: the cheapest (null: none can be had) and what it costs; those looked at that can't be had at all; and, for the record
	 * (see Trace), what each looked at cost.
	 */
	record OfBlocks(BlockPos block, double cost, List<BlockPos> cant, List<Object> compared) {
	}

	/**
	 * The cheapest of the nearest few of {@code targets}, by {@code cost} (NaN: it can't be had). Those that can't, the bottom of a kelp
	 * stalk deeper than it can dive, say, with the top of the same stalk right there, are taken off the list and put down as out of reach.
	 */
	OfBlocks cheapest(BotPlayer bot, List<BlockPos> targets, ToDoubleFunction<BlockPos> cost) {
		OfBlocks found = compare(bot, targets, cost, true);
		targets.removeAll(found.cant);
		found.cant.forEach(p -> unreachable.judged(p, Air.fullBudget(bot)));
		return found;
	}

	/**
	 * What the cheapest of the nearest few costs now, infinite if there's none: to weigh something else against. Nothing is taken off the
	 * list or put down (it does get sorted).
	 */
	double cheapestCost(BotPlayer bot, List<BlockPos> targets, ToDoubleFunction<BlockPos> cost) {
		return compare(bot, targets, cost, false).cost;
	}

	/**
	 * {@code dryToo}: if some of the nearest few are in water, the nearest few on dry land count as well, even if further away
	 * (otherwise a near patch to float over would always win against plenty on land).
	 */
	private static OfBlocks compare(BotPlayer bot, List<BlockPos> targets, ToDoubleFunction<BlockPos> cost, boolean dryToo) {
		BlockPos here = bot.blockPosition();
		targets.sort(Comparator.comparingDouble(p -> p.distSqr(here)));
		int few = Budgets.Gather.TARGETS_COMPARED, looked = 0, dry = 0;
		boolean sawWater = false;
		BlockPos best = null;
		double bestCost = Double.POSITIVE_INFINITY;
		List<BlockPos> cant = new ArrayList<>();
		List<Object> compared = Trace.on() ? new ArrayList<>() : null;
		for (BlockPos p : targets) {
			boolean onlyDry = looked >= few; // (past the nearest few)
			if (onlyDry && !(sawWater && dry < few)) {
				break;
			}
			boolean wet = dryToo && MineSpot.inWater(bot.level(), p);
			if (onlyDry && wet) {
				continue;
			}
			looked++;
			sawWater |= wet;
			dry += wet ? 0 : 1;
			double c = cost.applyAsDouble(p);
			if (compared != null) {
				compared.add(Trace.fields("pos", p, "cost", c, "wet", wet, "dist", Math.sqrt(p.distSqr(here))));
			}
			if (Double.isNaN(c)) {
				cant.add(p);
			} else if (c < bestCost) {
				bestCost = c;
				best = p;
			}
		}
		return new OfBlocks(best, bestCost, cant, compared);
	}

	// ---- which the way gets to ------------------------------------------------------------------

	/**
	 * One search for a way to any of several at once, and which of them it gets to: the soonest had, or, under water, the first there's any way
	 * to. Each goes by where it was when the search began (a mob may have moved since).
	 */
	static final class WayTo<T> {
		/** {@code from}: where it can be got at from; {@code weighed}: that, as the search was given it, against the others (see PathGoal#withLeft). */
		private record Spot(PathGoal from, PathGoal weighed, BlockPos at) {
		}

		private final BotPlayer bot;
		private final Map<T, Spot> spots = new LinkedHashMap<>();

		/**
		 * Off to the one it has soonest, by the way there really is, round what's in between or through it (see MovementController#goToAny), and the
		 * ticks it takes there, {@code left}. {@code from}: where one can be got at from; {@code at}: where it is.
		 */
		WayTo(BotPlayer bot, Collection<T> any, Function<T, PathGoal> from, Function<T, BlockPos> at, ToDoubleFunction<T> left, Mode mode) {
			this.bot = bot;
			// (What each takes over the least of them: within reach of one that takes that, it's there, and there's nothing to search for.)
			double least = any.stream().mapToDouble(left).min().orElse(0);
			any.forEach(t -> {
				PathGoal goal = from.apply(t);
				spots.put(t, new Spot(goal, PathGoal.withLeft(goal, left.applyAsDouble(t) - least), at.apply(t)));
			});
			bot.movement().goToAny(places(), anyOf(), mode);
		}

		/**
		 * Is there any way to one of them, nothing dug on it (see MovementController#findWay)? For what's under water: whether it can be got at at all
		 * decides there, and finding out by going costs the air.
		 */
		WayTo(BotPlayer bot, Collection<T> any, Function<T, PathGoal> from, Function<T, BlockPos> at, Mode mode) {
			this.bot = bot;
			any.forEach(t -> {
				PathGoal goal = from.apply(t);
				spots.put(t, new Spot(goal, goal, at.apply(t)));
			});
			bot.movement().findWay(places(), anyOf(), mode);
		}

		private List<BlockPos> places() {
			return spots.values().stream().map(Spot::at).toList();
		}

		private PathGoal anyOf() {
			return PathGoal.anyOf(spots.values().stream().map(Spot::weighed).toList());
		}

		Set<T> all() {
			return spots.keySet();
		}

		/** Those a search that found no way was about: all, but for the furthest if its box couldn't take them in (see MovementController#searched). */
		List<T> lookedFor() {
			return spots.keySet().stream().filter(t -> bot.movement().searched(spots.get(t).at)).toList();
		}

		/** Of {@code those}, the one the way gets to; null if none (or there's no way). */
		T reached(Predicate<T> those) {
			return bot.movement().wayReaches(spots.keySet().stream().filter(those).toList(), t -> spots.get(t).weighed, t -> spots.get(t).at);
		}

		/** On along that way, to this one alone. */
		void settle(T one) {
			bot.movement().settle(spots.get(one).from, spots.get(one).at);
		}

		/** Where it was when the search began. */
		BlockPos wasAt(T one) {
			return spots.get(one).at;
		}
	}
}
