package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.BiomeHints;
import com.vale.helperbot.game.Interactions;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Getting something by using what's in the bag on a block or a mob: which ways can be done from here, what
 * they need in the bag, and what they take. What can be made that way is the game's own data (see
 * Interactions); doing it is UseStep and ScoopStep.
 */
final class ByUsing {
	private final Given given;
	private final ByMining mining;
	private final ByHunting hunting;

	ByUsing(Given given, ByMining mining, ByHunting hunting) {
		this.given = given;
		this.mining = mining;
		this.hunting = hunting;
	}

	private final Map<Item, List<Interactions.Way>> usable = new HashMap<>();

	/** The ways of using something that make it and can be done from here: what to use it on is around, or out in the world. */
	List<Interactions.Way> usable(Item item) {
		List<Interactions.Way> known = usable.get(item);
		if (known != null) {
			return known;
		}
		List<Interactions.Way> out = new ArrayList<>();
		for (Interactions.Way way : Interactions.waysTo(given.level, item)) {
			boolean ok = switch (way.kind()) {
				case MOB -> !given.noHunt.contains(item) && given.breaker instanceof Player && !mobsFor(way).isEmpty();
				case SCOOP -> !given.noGather.contains(item) && !Double.isNaN(scoopTrip(way));
				default -> !given.noGather.contains(item);
			};
			if (ok) {
				out.add(way);
			}
		}
		usable.put(item, out);
		return out;
	}

	/** What a way needs in the bag and keeps: an axe (any one), or the water bucket and the pick for concrete. */
	List<Item> useTools(Interactions.Way way) {
		return switch (way.kind()) {
			case STRIP -> axes();
			case SOLIDIFY -> {
				List<Item> tools = new ArrayList<>(List.of(Items.WATER_BUCKET));
				List<Item> pick = mining.gatherTools(way.result());
				if (!pick.isEmpty() && pick != ByMining.NO_PLAIN_TOOL) {
					tools.add(pick.get(0));
				}
				yield tools;
			}
			default -> List.of();
		};
	}

	private List<Item> axes;

	List<Item> axes() {
		if (axes == null) {
			axes = new ArrayList<>();
			net.minecraft.core.registries.BuiltInRegistries.ITEM.getTagOrEmpty(ItemTags.AXES).forEach(h -> axes.add(h.value()));
		}
		return axes;
	}

	/**
	 * Ticks for {@code n} once the input is in the bag: putting the block down, using the tool,
	 * mining it back (with what the bag has, see ByMining#breakTicks) and the drop coming in; the way to
	 * what it's used on and the filling; the way to a mob and using it (as a hunt, see ByHunting#huntCost).
	 */
	double useCost(Interactions.Way way, int n) {
		BlockPos here = given.breaker.blockPosition();
		return switch (way.kind()) {
			case STRIP -> n * (2 * Estimates.Planner.PLACE_TICKS + mining.breakTicks(way.result(), here, way.becomes().defaultBlockState()) + GameFacts.PICKUP_DELAY);
			// Powder down, water on, water back up, then the concrete.
			case SOLIDIFY -> n * (3 * Estimates.Planner.PLACE_TICKS + mining.breakTicks(way.result(), here, way.becomes().defaultBlockState()) + GameFacts.PICKUP_DELAY);
			case SCOOP -> scoopTrip(way) + Estimates.Planner.FILL_PER_ITEM * n + (n - 1) * given.ticks(Estimates.Planner.NEXT_FILL_BLOCKS);
			case MOB -> {
				Map<EntityType<?>, Double> mobs = mobsFor(way);
				yield mobs.isEmpty() ? Double.NaN : hunting.huntCost(mobs, n, Estimates.Planner.PLACE_TICKS + given.ticks(Estimates.Planner.CHASE_BLOCKS));
			}
			case USE -> n * Estimates.Planner.PLACE_TICKS;
		};
	}

	private final Map<Interactions.Way, Double> scoopTrips = new HashMap<>();

	/**
	 * Ticks to the nearest of what it's used on, around (digging to it if it's under the
	 * ground, see MineCost#wayIn); a trip if only the biomes have it; NaN if nowhere does.
	 */
	private double scoopTrip(Interactions.Way way) {
		Double known = scoopTrips.get(way);
		if (known != null) {
			return known;
		}
		List<BlockPos> found = BlockScanner.find(given.level, given.breaker.blockPosition(), Budgets.Planner.NEARBY_CHUNKS,
				state -> way.at().contains(state.getBlock()) && (state.getFluidState().isEmpty() || state.getFluidState().isSource()),
				p -> !com.vale.helperbot.guard.ProtectionZones.isProtected(given.level, p), 1);
		double trip;
		if (!found.isEmpty()) {
			trip = given.wayTo(found.get(0));
		} else {
			trip = BiomeHints.biomesFor(given.level, way.at()).isEmpty() ? Double.NaN : given.ticks(Estimates.Planner.TRIP_BLOCKS);
		}
		scoopTrips.put(way, trip);
		return trip;
	}

	private final Map<Interactions.Way, Map<EntityType<?>, Double>> mobsFor = new HashMap<>();

	/** The way's mobs that are around, live in the world or in its structures; one use each. */
	Map<EntityType<?>, Double> mobsFor(Interactions.Way way) {
		Map<EntityType<?>, Double> known = mobsFor.get(way);
		if (known != null) {
			return known;
		}
		Map<EntityType<?>, Double> out = new HashMap<>();
		for (EntityType<?> type : way.mobs()) {
			if (hunting.canBeFound(type)) {
				out.put(type, 1.0);
			}
		}
		mobsFor.put(way, out);
		return out;
	}
}
