package com.vale.helperbot.knowledge;

import com.vale.helperbot.game.Attacks;
import com.vale.helperbot.game.Vitals;
import com.vale.helperbot.game.StructureIndex;
import com.vale.helperbot.game.MobDrops;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.levelgen.structure.Structure;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Getting something by killing what drops it: which mobs can be hunted for it here, or why none can, and
 * what that takes from where the bot is (the way there, waiting for one, the fight). What a mob drops and
 * where it spawns is the game's own data (see MobDrops); going hunting is HuntTask.
 */
final class ByHunting {
	private final Given given;
	/** Where the time went (nanoseconds), for CraftPlanner#stats. */
	long tHunt;

	ByHunting(Given given) {
		this.given = given;
	}

	private final Map<Item, Map<EntityType<?>, Double>> huntSources = new HashMap<>();

	/**
	 * Mobs the bot could hunt for this item here: they drop it, and are either around already or
	 * spawn somewhere in this dimension (no waiting for blazes in the overworld).
	 */
	Map<EntityType<?>, Double> huntSources(Item item) {
		if (given.noHunt.contains(item) || !(given.breaker instanceof Player killer)) {
			return Map.of();
		}
		Map<EntityType<?>, Double> known = huntSources.get(item);
		if (known != null) {
			return known;
		}
		long started = System.nanoTime();
		Map<EntityType<?>, Double> found = findHuntSources(item, killer);
		huntSources.put(item, found);
		tHunt += System.nanoTime() - started;
		return found;
	}

	private Map<EntityType<?>, Double> findHuntSources(Item item, Player killer) {
		Map<EntityType<?>, Double> all = MobDrops.sources(given.level, killer, item);
		Map<EntityType<?>, Double> usable = new HashMap<>();
		for (Map.Entry<EntityType<?>, Double> e : all.entrySet()) {
			if (canBeFound(e.getKey())) {
				usable.put(e.getKey(), e.getValue());
			}
		}
		if (usable.isEmpty() && !all.isEmpty()) {
			// Phantoms, wither skeletons, guardians...: they need special conditions or structures.
			net.minecraft.network.chat.MutableComponent who = Component.empty();
			int n = 0;
			for (EntityType<?> type : all.keySet()) {
				if (n++ > 0) {
					who.append("、");
				}
				who.append(type.getDescription());
				if (n == 3) {
					break;
				}
			}
			huntProblem.put(item, Component.literal("掉").append(item.getName()).append("的").append(who)
					.append("不会在这里的群系里自然刷新（只在特殊条件或特定结构里出现），附近也没有"));
		}
		return usable;
	}

	/** This kind lives in this dimension: some biome of it spawns it, or a structure. */
	boolean livesHere(EntityType<?> type) {
		return !MobDrops.spawnBiomes(given.level, type).isEmpty() || !StructureIndex.spawning(given.level, type).isEmpty();
	}

	/** One can be found here: it lives here, or one is around already. */
	boolean canBeFound(EntityType<?> type) {
		return livesHere(type) || nearbyPrey(Map.of(type, 1.0)) > 0;
	}

	/** Why an item can't be hunted here, shown only if it's actually considered. */
	private final Map<Item, Component> huntProblem = new HashMap<>();

	/**
	 * Ticks to hunt {@code n} of something: the trip (prey in sight, animals in a known biome, or
	 * waiting for it to get dark for monsters), then the kills it takes at its drop rate, the ones
	 * around first.
	 */
	double huntCost(Map<EntityType<?>, Double> prey, double n) {
		return huntCost(prey, n, killTicks(prey) + given.ticks(Estimates.Planner.CHASE_BLOCKS) + GameFacts.PICKUP_DELAY);
	}

	/** {@code kill}: what each one takes once there (a fight, or using something on it). */
	double huntCost(Map<EntityType<?>, Double> prey, double n, double kill) {
		double perKill = prey.values().stream().mapToDouble(Double::doubleValue).max().orElse(1.0);
		double kills = n / Math.max(1e-3, perKill);
		int around = nearbyPrey(prey);
		boolean animals = prey.keySet().stream().anyMatch(t -> t.getCategory() != MobCategory.MONSTER);
		double trip = around > 0 ? toNearestPrey(prey) : structureOnly(prey) ? given.ticks(structureDistance(prey))
				: animals ? given.ticks(Estimates.Planner.TRIP_BLOCKS) : ticksToDark();
		double near = Math.min(kills, around);
		return trip + near * kill + (kills - near) * (kill + waitPerKill(prey));
	}

	/**
	 * Ticks to the next one, once those around are used up: an average animal is the walk to the
	 * next herd, an average monster the wait for one to spawn. By how common each is among its kind
	 * (spawn weights, see MobDrops#commonness), and by what it drops: a witch turns up for every
	 * eleven of an average monster, so waiting for one takes eleven times as long. (They were all one,
	 * and witches, dropping a bit of everything, came up in plan after plan.)
	 */
	private double waitPerKill(Map<EntityType<?>, Double> prey) {
		double best = Double.POSITIVE_INFINITY;
		for (EntityType<?> type : prey.keySet()) {
			double base = type.getCategory() == MobCategory.MONSTER ? Estimates.Planner.SPAWN_WAIT_PER_KILL : given.ticks(Estimates.Planner.NEXT_HERD_BLOCKS);
			double common = MobDrops.spawnBiomes(given.level, type).isEmpty() ? 1 : MobDrops.commonness(given.level, type);
			best = Math.min(best, base / Math.max(1e-3, common));
		}
		return Double.isInfinite(best) ? Estimates.Planner.SPAWN_WAIT_PER_KILL : best;
	}

	/** None of it spawns out in the world: it's in structures or nowhere. */
	private boolean structureOnly(Map<EntityType<?>, Double> prey) {
		return prey.keySet().stream().allMatch(t -> MobDrops.spawnBiomes(given.level, t).isEmpty());
	}

	private int structureDistance(Map<EntityType<?>, Double> prey) {
		Set<Holder<Structure>> where = new java.util.HashSet<>();
		prey.keySet().forEach(t -> where.addAll(StructureIndex.spawning(given.level, t)));
		return StructureIndex.typicalDistance(given.level, where);
	}

	/** Ticks until monsters spawn in the open: none under cover, or at night. */
	private double ticksToDark() {
		if (!given.level.canSeeSky(given.breaker.blockPosition())) {
			return 0;
		}
		long time = given.level.getDayTime() % GameFacts.DAY_TICKS;
		return time >= GameFacts.DARK_FROM && time < GameFacts.DARK_TO ? 0 : Math.floorMod(GameFacts.DARK_FROM - time, GameFacts.DAY_TICKS);
	}

	/**
	 * Ticks of fighting per kill, with what it will take in hand for it (see Attacks#best). Of the prey, the quickest one: by the
	 * health those around have now, or, with none of a kind around, what the kind has by default.
	 */
	private double killTicks(Map<EntityType<?>, Double> prey) {
		nearbyPrey(prey); // (the look round, if there hasn't been one: see #nearbyMobs)
		if (weapon == null) {
			weapon = Attacks.best(given.breaker, given.realInventory);
		}
		double best = Double.POSITIVE_INFINITY;
		for (EntityType<?> type : prey.keySet()) {
			double health = nearbyMobs.getOrDefault(type, List.of()).stream().mapToDouble(Mob::getHealth).min().orElseGet(() -> Vitals.defaultMaxHealth(type));
			if (health >= 0) {
				best = Math.min(best, weapon.kills(health));
			}
		}
		return Double.isInfinite(best) ? 0 : best;
	}

	private Attacks.Weapon weapon;

	/** How many of this prey are around: as far as the hunt looks. */
	private int nearbyPrey(Map<EntityType<?>, Double> prey) {
		if (nearbyMobs == null) {
			// One look around per plan (it used to search for mobs every time a hunt was costed).
			nearbyMobs = new HashMap<>();
			for (Mob m : given.level.getEntitiesOfClass(Mob.class, given.breaker.getBoundingBox().inflate(Budgets.Hunt.SCAN_RADIUS),
					m -> m.isAlive() && MobDrops.mayHunt(m))) {
				nearbyMobs.computeIfAbsent(m.getType(), k -> new ArrayList<>()).add(m);
			}
		}
		int n = 0;
		for (EntityType<?> type : prey.keySet()) {
			n += nearbyMobs.getOrDefault(type, List.of()).size();
		}
		return n;
	}

	/** Huntable mobs around (see {@link #nearbyPrey}), by kind, looked up once per plan. */
	private Map<EntityType<?>, List<Mob>> nearbyMobs;

	/**
	 * Ticks to the nearest of these around: the walk, and the digging to get to it if it's under
	 * the ground (as for a block to mine: see MineCost#wayIn). A spider in a
	 * mineshaft forty blocks down was a walk of 32 blocks, while the cobwebs next to it were costed
	 * with all the digging: it went for spiders it couldn't get to.
	 */
	private double toNearestPrey(Map<EntityType<?>, Double> prey) {
		nearbyPrey(prey);
		double best = Double.POSITIVE_INFINITY;
		for (EntityType<?> type : prey.keySet()) {
			for (Mob m : nearbyMobs.getOrDefault(type, List.of())) {
				best = Math.min(best, given.wayTo(m.blockPosition()));
			}
		}
		return Double.isInfinite(best) ? given.ticks(32) : best;
	}

	/** Why it can't be hunted here, though something drops it; null if it can, or nothing does. */
	Component problem(Item item) {
		return huntProblem.get(item);
	}
}
