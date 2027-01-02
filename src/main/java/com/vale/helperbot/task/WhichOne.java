package com.vale.helperbot.task;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.knowledge.BlockScanner;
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
import net.minecraft.world.phys.Vec3;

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
import java.util.stream.Stream;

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
 * <p>There are four ways of picking: the soonest had by the way there really is ({@link #soonest}: blocks to mine or to fill a container at, or mobs, and items), the
 * first a search comes to ({@link WayTo}: what's under water), the cheapest by estimate (an item against what's under water: a mob there, or what
 * only the sea has), and the nearest (mobs under water, or, with none of them near, in all it can see; ground to dig for building blocks).
 */
final class WhichOne {
	/** The order's: what it can't get to. */
	private final OutOfReach unreachable;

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

	/** Those of it on the ground within {@code radius} that it may go for. */
	List<ItemEntity> items(BotPlayer bot, Item item, double radius) {
		return around(bot, ItemEntity.class, radius, e -> e.getItem().is(item));
	}

	/** How many of it lie on the ground within {@code radius}, where it may go for them. */
	int lying(BotPlayer bot, Item item, double radius) {
		return items(bot, item, radius).stream().mapToInt(e -> e.getItem().getCount()).sum();
	}

	// ---- what it costs ----------------------------------------------------------------------

	/**
	 * Ticks it takes to get the one {@code at} there, per item it gives: the way, not counting the digging of {@code free} blocks (see
	 * MineCost#way), and the {@code work} once it's there. What goes by this sum and not by the way there really is (see above) all goes by it, block,
	 * mob or item, or they couldn't be weighed against each other. NaN if {@code work} is: it can't be done.
	 */
	static double cost(BotPlayer bot, BlockPos at, Set<Block> free, double work, double gives) {
		return Double.isNaN(work) ? work : (MineCost.way(bot.level(), bot, at, free) + work) / gives;
	}

	/** How many of those {@code needed} an item on the ground is good for. */
	private static int gives(ItemEntity e, int needed) {
		return Math.max(1, Math.min(e.getItem().getCount(), needed));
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
			double cost = cost(bot, e.blockPosition(), Set.of(), 0, gives(e, needed)); // (if the breath lasts to one under water is for the planner to say)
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
		OfBlocks found = compare(bot, targets, cost);
		targets.removeAll(found.cant);
		found.cant.forEach(p -> unreachable.judged(p, Air.fullBudget(bot)));
		return found;
	}

	/**
	 * If some of the nearest few are in water, the nearest few on dry land count as well, even if further away
	 * (otherwise a near patch to float over would always win against plenty on land).
	 */
	private static OfBlocks compare(BotPlayer bot, List<BlockPos> targets, ToDoubleFunction<BlockPos> cost) {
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
			boolean wet = MineSpot.inWater(bot.level(), p);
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

	/** One to go for: one of what the step is after (a block to mine, a mob), or an item on the ground, and where that lay when the way was looked for. */
	record Source<T>(T one, ItemEntity item, Vec3 lay) {
		static <T> Source<T> of(T one) {
			return new Source<>(one, null, null);
		}

		static <T> Source<T> lying(ItemEntity item) {
			return new Source<>(null, item, item.position());
		}
	}

	/**
	 * Off to the one it has one more from soonest: one of {@code ones}, {@code oneMore} the ticks it takes for one more of what's wanted once it's there, or
	 * of what's {@code lying} on the ground. Not what all that's still wanted takes: each one more is a way of its own.
	 *
	 * <p>A pile on the ground counts for its stack, as far as that's {@code needed}: what it has over one is as many the less to get otherwise, so it
	 * may lie further off by what the quickest of {@code ones} take.
	 */
	static <T> WayTo<Source<T>> soonest(BotPlayer bot, Collection<T> ones, Function<T, PathGoal> from, Function<T, BlockPos> at, ToDoubleFunction<T> oneMore,
			Collection<ItemEntity> lying, int needed, Mode mode) {
		double one = ones.stream().mapToDouble(oneMore).min().orElse(0);
		List<Source<T>> any = Stream.concat(lying.stream().map(Source::<T>lying), ones.stream().map(Source::of)).toList();
		return new WayTo<>(bot, any, s -> s.item != null ? DropFetch.pickupSpot(bot, s.item) : from.apply(s.one), s -> s.item != null ? s.item.blockPosition() : at.apply(s.one),
				s -> s.item != null ? -one * (gives(s.item, needed) - 1) : oneMore.applyAsDouble(s.one), mode);
	}

	/** That search got to none of them: all it was about are put down as out of reach (see OutOfReach#tripFailed). How many that is. */
	int noWayTo(BotPlayer bot, WayTo<? extends Source<?>> search) {
		List<? extends Source<?>> none = search.lookedFor();
		for (Source<?> s : none) {
			if (s.item() != null) {
				unreachable.tripFailed(bot, s.item());
			} else if (s.one() instanceof Entity mob) {
				unreachable.tripFailed(bot, mob);
			} else {
				unreachable.tripFailed(bot, (BlockPos) s.one());
			}
		}
		return none.size();
	}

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
