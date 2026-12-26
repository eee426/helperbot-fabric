package com.vale.helperbot.task;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.game.Spawning;
import com.vale.helperbot.game.Terrain;
import com.vale.helperbot.game.Interactions;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.knowledge.CraftPlanner;
import com.vale.helperbot.knowledge.Habitat;
import com.vale.helperbot.game.MobDrops;
import com.vale.helperbot.path.Mode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.biome.Biome;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One step of a plan: kill mobs that drop the item until enough has been picked up. Fights like a
 * player: has to reach and see the mob, and respects the weapon cooldown.
 *
 * <p>How it looks for them depends on how the game makes them appear (read from the spawn lists,
 * nothing per mob):
 * <ul>
 * <li>animals are mostly placed when the land is generated and respawn very rarely (Java: one try
 * every 20 seconds, only with few animals loaded around): it goes looking (see {@link Explorer}),
 * never the same place twice;</li>
 * <li>monsters keep spawning in the dark around players (the bot counts as one): it waits, for
 * the night if it's day under the open sky, first going to where they spawn if they don't here;</li>
 * <li>mobs in no spawn list of this dimension (phantoms, wither skeletons, guardians...) only
 * appear under special conditions: hunted if some are around, otherwise it says so and stops.</li>
 * </ul>
 */
final class HuntTask {

	private enum Phase {
		FIND, LOCATE, EXPLORE, STRUCTURE, WAIT, WAY, CHASE, FETCH
	}

	private final ServerPlayer requester;
	private final Item item;
	private final int wanted;
	private final Mode mode;
	private final Map<EntityType<?>, Double> sources;
	/** What's used on them instead of a weapon; null for a hunt. */
	private final Item use;
	/** What this step remembers (see Memory.Hunting). */
	private final Memory.Hunting memory = new Memory.Hunting();
	/**
	 * Mobs a whole search proved out of reach, for the whole order (see AcquireTask), with how far
	 * off each was then: a new hunt doesn't go back to them. (Only this hunt's own list, it locked
	 * on to the one spider in a cave under the sea, hunt after hunt.) One more look only once it's
	 * as close as never before: at most half as far, and at least {@link Budgets.Hunt#CLOSER} blocks closer
	 * (dug down under the sea bed, or the blaze came down); each look that fails sets the bar
	 * there, so a mob gets two or three looks at most however it moves. 0: never again (a pocket
	 * under water).
	 */
	private final Map<UUID, Double> unreachable;
	/**
	 * Mobs a whole search could only get to by building, with no blocks for it: with how many
	 * blocks it had then. Back on the list once it has more: there is a way, it couldn't lay it.
	 */
	private final Map<UUID, Integer> shortOfBlocks;
	private Phase phase = Phase.FIND;
	/** Items on the ground are sources too (a kill's drops, say): the one it's fetching, in FETCH (see DropFetch). */
	private final DropFetch drops = new DropFetch();
	private int startCount = -1;
	private Mob target;
	private BlockPos aimedAt;
	private int phaseTicks;
	private int chaseTicks;
	private String failure;

	/** For this item, the whole order long (see Explorer). */
	private final Map<Item, Explorer> explorers;
	private Explorer explorer;
	/** The explorer's clock was started over for this try (once: see lookFurther). */
	private boolean clockRestarted;
	private final Map<Holder<Biome>, Double> biomeYield = new HashMap<>();
	private BlockPos waypoint;
	private boolean announcedExplore;
	private boolean waitedAlready;
	private int waited;
	private int nightWaited;

	HuntTask(ServerPlayer requester, Item item, int wanted, Mode mode, Map<EntityType<?>, Double> sources, Map<Item, Explorer> explorers) {
		this(requester, item, wanted, mode, sources, explorers, null, new HashMap<>(), new HashMap<>(), new java.util.ArrayList<>());
	}

	/**
	 * Not killing them: using {@code use} on them (a bucket on a cow, a water bucket on a fish, see
	 * Interactions). Finding and getting to them is the same as for a hunt.
	 */
	HuntTask(ServerPlayer requester, Item item, int wanted, Mode mode, Map<EntityType<?>, Double> sources, Map<Item, Explorer> explorers,
			 Item use, Map<UUID, Double> unreachable, Map<UUID, Integer> shortOfBlocks, List<BlockPos> structuresSeen) {
		this.use = use;
		this.structuresSeen = structuresSeen;
		this.unreachable = unreachable;
		this.shortOfBlocks = shortOfBlocks;
		this.explorers = explorers;
		this.requester = requester;
		this.item = item;
		this.wanted = wanted;
		this.mode = mode;
		this.sources = sources;
	}

	String failure() {
		return failure;
	}

	boolean wantsPickup(ItemStack stack) {
		return stack.is(item);
	}

	BotTask.Status tick(BotPlayer bot) {
		if (startCount < 0) {
			startCount = count(bot.getInventory());
			bot.say(requester, Component.literal(use != null ? "去找：" : "去打猎：").append(names()).append("，要 ").append(CraftPlanner.name(item))
					.append(" ×" + wanted + "。"));
		}
		if (count(bot.getInventory()) - startCount >= wanted) {
			bot.movement().stop();
			return BotTask.Status.DONE;
		}
		if (use != null && bot.getInventory().findSlotMatchingItem(new ItemStack(use)) < 0) {
			return fail(bot, "背包里没有" + CraftPlanner.name(use).getString());
		}
		phaseTicks++;
		// No stopping to heal when hurt: health comes back walking as well (it's the food bar, 18 and
		// up, and eating keeps it there, see BotPlayer#foodToEat), and standing there let a skeleton
		// out of the fighting range shoot it till it died.
		return switch (phase) {
			case FIND -> find(bot);
			case LOCATE -> locate(bot);
			case EXPLORE -> explore(bot);
			case STRUCTURE -> toStructure(bot);
			case WAIT -> waitForSpawns(bot);
			case WAY -> way(bot);
			case CHASE -> chase(bot);
			case FETCH -> {
				if (drops.tick(bot, mode) != DropFetch.Result.RUNNING) {
					setPhase(Phase.FIND);
				}
				yield BotTask.Status.RUNNING;
			}
		};
	}

	private void setPhase(Phase next) {
		phase = next;
		phaseTicks = 0;
	}

	// ---- finding ------------------------------------------------------------------------

	/** Out of the running for now: proven out of reach and not much closer since, or short of blocks and still so. */
	private boolean ruledOut(BotPlayer bot, Mob m) {
		Double then = unreachable.get(m.getUUID());
		if (then != null) {
			double now = bot.distanceTo(m);
			if (!(now <= then / 2 && now <= then - Budgets.Hunt.CLOSER)) {
				return true;
			}
		}
		Integer blocks = shortOfBlocks.get(m.getUUID());
		return blocks != null && com.vale.helperbot.path.BuildingBlocks.count(bot.getInventory()) <= blocks;
	}

	private Mob nearestPrey(BotPlayer bot, int radius) {
		ServerLevel level = bot.level();
		List<Mob> mobs = level.getEntitiesOfClass(Mob.class, bot.getBoundingBox().inflate(radius),
				m -> sources.containsKey(m.getType()) && m.isAlive() && !memory.rejected.contains(m.getUUID()) && !ruledOut(bot, m)
						&& MobDrops.mayHunt(m) && !ProtectionZones.isProtected(level, m.blockPosition()));
		Mob best = null;
		for (Mob m : mobs) {
			if (best == null || bot.distanceToSqr(m) < bot.distanceToSqr(best)) {
				best = m;
			}
		}
		return best;
	}

	/** Spawns naturally somewhere in this dimension (it's in some biome's spawn list). */
	private boolean natural(ServerLevel level, EntityType<?> type) {
		return !MobDrops.spawnBiomes(level, type).isEmpty();
	}

	private boolean anyAnimals(ServerLevel level) {
		return sources.keySet().stream().anyMatch(t -> t.getCategory() != MobCategory.MONSTER && natural(level, t));
	}

	private boolean anyMonsters(ServerLevel level) {
		return sources.keySet().stream().anyMatch(t -> t.getCategory() == MobCategory.MONSTER && natural(level, t));
	}

	/** What that prey costs now, on the drops' scale (see find): infinite if there's none. */
	private double preyCost(BotPlayer bot, Mob prey) {
		return prey == null ? Double.POSITIVE_INFINITY
				: (bot.distanceTo(prey) * 5 + Estimates.Hunt.KILL_TICKS) / Math.max(0.01, sources.getOrDefault(prey.getType(), 1.0));
	}

	private BotTask.Status find(BotPlayer bot) {
		target = nearestPrey(bot, Budgets.Hunt.SCAN_RADIUS);
		if (com.vale.helperbot.trace.Trace.on()) {
			traceFind(bot);
		}
		// What lies on the ground (its kills' drops, or anyone's) against the nearest mob, on one scale.
		int needed = wanted - (count(bot.getInventory()) - startCount);
		DropFetch.Best lyingBest = drops.best(bot, item, Budgets.Hunt.SCAN_RADIUS, needed);
		com.vale.helperbot.trace.Trace.event(bot, "hunt.weigh", "drop", lyingBest.item(), "dropCost", lyingBest.cost(), "lying", lyingBest.lying(),
				"needed", needed, "prey", target);
		// The cheaper, by the very sum it's held to on the way there (DropFetch#tooDear). Enough lying there used to
		// go first whatever it took, and was turned down on the way: 695 times over, standing still (HU7).
		if (lyingBest.item() != null && lyingBest.cost() <= preyCost(bot, target)) {
			target = null;
			drops.start(bot, lyingBest.item(), mode, needed, () -> preyCost(bot, nearestPrey(bot, Budgets.Hunt.SCAN_RADIUS)));
			setPhase(Phase.FETCH);
			return BotTask.Status.RUNNING;
		}
		if (target != null) {
			if (target.isUnderWater() && !bot.movement().headUnderwater()) {
				return findWay(bot);
			}
			return lockOn(bot);
		}
		ServerLevel level = bot.level();
		if (explorer != null) {
			explorer.look(bot.blockPosition());
		}
		if (!anyAnimals(level) && !anyMonsters(level) && structuresSeen.size() < Budgets.Hunt.MAX_STRUCTURES) {
			Set<Holder<net.minecraft.world.level.levelgen.structure.Structure>> where = new java.util.HashSet<>();
			sources.keySet().forEach(t -> where.addAll(com.vale.helperbot.game.StructureIndex.spawning(level, t)));
			BlockPos at = com.vale.helperbot.game.StructureIndex.nearest(level, where, bot.blockPosition(), structuresSeen);
			if (at != null) {
				structuresSeen.add(at);
				bot.log("去 " + at.getX() + ", " + at.getZ() + " 的结构里找（这一单第 " + structuresSeen.size() + " 个）");
				bot.say(requester, Component.literal("附近没有").append(names()).append("，去 " + at.getX() + ", " + at.getZ() + " 的结构里找。"));
				headFor(bot, at);
				setPhase(Phase.STRUCTURE);
				return BotTask.Status.RUNNING;
			}
		}
		if (!anyAnimals(level) && !anyMonsters(level)) {
			return fail(bot, "附近没有" + names().getString() + "，而它们不会在这个维度的任何群系里自然刷新"
					+ "（只在特殊条件或特定结构里出现），这次不去找了");
		}
		if (waitedAlready) {
			return fail(bot, "等了很久也没刷出" + names().getString());
		}
		return lookFurther(bot);
	}

	/**
	 * For the record (see Trace): every mob of the kinds wanted in reach of the scan, and what it is
	 * to the hunt (taken, or why not), with the one chosen.
	 */
	private void traceFind(BotPlayer bot) {
		ServerLevel level = bot.level();
		List<Object> seen = new java.util.ArrayList<>();
		for (Mob m : level.getEntitiesOfClass(Mob.class, bot.getBoundingBox().inflate(Budgets.Hunt.SCAN_RADIUS), m -> sources.containsKey(m.getType()))) {
			String why = !m.isAlive() ? "dead" : memory.rejected.contains(m.getUUID()) ? "rejected" : ruledOut(bot, m) ? "ruled out"
					: !MobDrops.mayHunt(m) ? "may not hunt" : ProtectionZones.isProtected(level, m.blockPosition()) ? "protected" : "candidate";
			seen.add(com.vale.helperbot.trace.Trace.fields("mob", m, "dist", bot.distanceTo(m), "underWater", m.isUnderWater(), "is", why));
		}
		com.vale.helperbot.trace.Trace.event(bot, "hunt.find", "chosen", target, "mobs", seen, "radius", Budgets.Hunt.SCAN_RADIUS);
	}

	private BotTask.Status lockOn(BotPlayer bot) {
		bot.log("盯上了 " + target.getType().getDescription().getString() + " @" + target.blockPosition().toShortString());
		aimedAt = null;
		chaseTicks = 0;
		bot.holdWeapon();
		setPhase(Phase.CHASE);
		return BotTask.Status.RUNNING;
	}

	/** Where one of the prey can be hit from, as it was at {@code at} (it may have moved since). */
	private record Spot(com.vale.helperbot.path.PathGoal goal, BlockPos at) {
	}

	/** The prey under water around here, each with where it can be hit from (see findWay). */
	private final Map<Mob, Spot> wayTo = new HashMap<>();

	/**
	 * In a closed-off cave under water it can look near and be out of reach: before going in, one
	 * search says if any of it can be got at, from where it is now (see MovementController#findWay).
	 * It doesn't say it will catch what swims off; it only leaves out what's plainly not to be had.
	 * Only for what's under water: on land, chasing it is how it finds out, at no risk.
	 */
	private BotTask.Status findWay(BotPlayer bot) {
		ServerLevel level = bot.level();
		wayTo.clear();
		for (Mob m : level.getEntitiesOfClass(Mob.class, bot.getBoundingBox().inflate(Budgets.Hunt.SCAN_RADIUS),
				m -> sources.containsKey(m.getType()) && m.isAlive() && !memory.rejected.contains(m.getUUID()) && !ruledOut(bot, m)
						&& MobDrops.mayHunt(m) && !ProtectionZones.isProtected(level, m.blockPosition()) && m.isUnderWater())) {
			wayTo.put(m, new Spot(com.vale.helperbot.bot.Sight.attackSpot(bot, m), m.blockPosition()));
		}
		com.vale.helperbot.trace.Trace.event(bot, "hunt.way", "mobs", new java.util.ArrayList<>(wayTo.keySet()));
		bot.movement().findWay(wayTo.values().stream().map(Spot::at).toList(),
				com.vale.helperbot.path.PathGoal.anyOf(wayTo.values().stream().map(Spot::goal).toList()), mode);
		bot.movement().workAtGoal(Estimates.Hunt.FIGHT_UNDERWATER_TICKS);
		setPhase(Phase.WAY);
		return BotTask.Status.RUNNING;
	}

	private BotTask.Status way(BotPlayer bot) {
		if (bot.movement().findingWay()) {
			return BotTask.Status.RUNNING;
		}
		BlockPos end = bot.movement().wayEnd();
		target = null;
		for (Map.Entry<Mob, Spot> e : wayTo.entrySet()) {
			if (end != null && e.getKey().isAlive() && e.getValue().goal().test(bot.movement().wayWorld(), end)
					&& (target == null || e.getKey().distanceToSqr(bot) < target.distanceToSqr(bot))) {
				target = e.getKey();
			}
		}
		com.vale.helperbot.trace.Trace.event(bot, "hunt.way.end", "end", end, "chosen", target);
		if (target != null && bot.movement().wayQuickest()) {
			// On along it: thrown away, the chase began with the same search over again, from the same place.
			// Moved off meanwhile, it's re-aimed at like any prey that has (see chase).
			lockOn(bot);
			Spot spot = wayTo.get(target);
			bot.movement().settle(spot.goal(), spot.at());
			aimedAt = spot.at();
			return BotTask.Status.RUNNING;
		}
		bot.movement().stop(); // (the flood's way is the first it came to, not the quickest: the chase looks for its own)
		if (target != null) {
			return lockOn(bot);
		}
		// There is a way, to where one was: it's gone meanwhile (swum off, or gone as squid do when no
		// player is near, the search taking half a minute in a real world). Not out of reach: look
		// again. Taken for out of reach, the water it was in was given up for the order, and with
		// nothing else near it went off to look somewhere else ("129 steps get there", then "out of
		// reach").
		boolean gone = false;
		for (Map.Entry<Mob, Spot> e : wayTo.entrySet()) {
			if (end != null && !e.getKey().isAlive() && e.getValue().goal().test(bot.movement().wayWorld(), end)) {
				gone = true;
			}
		}
		if (gone) {
			bot.log("找到了去" + names().getString() + "那里的路，可它在这段时间里没了（游走或者消失）：不算到不了，重新找");
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		// The way that digs was looked for to the nearest: that one is out of reach, and so, most
		// likely, is the rest of its pocket. The others, off in other directions, get their turn
		// (they all used to be given up on with it, five squid on five sides of it).
		Mob nearest = null;
		for (Mob m : wayTo.keySet()) {
			if (nearest == null || m.distanceToSqr(bot) < nearest.distanceToSqr(bot)) {
				nearest = m;
			}
		}
		int left = 0, out = 0;
		for (Mob m : wayTo.keySet()) {
			if (nearest != null && m.getType() == nearest.getType()
					&& Math.abs(m.getBlockX() - nearest.getBlockX()) <= OutOfReach.POCKET && Math.abs(m.getBlockY() - nearest.getBlockY()) <= OutOfReach.POCKET
					&& Math.abs(m.getBlockZ() - nearest.getBlockZ()) <= OutOfReach.POCKET) {
				com.vale.helperbot.trace.Trace.remember(bot, "attempt.unreachableMobs", m, m.blockPosition(), "under water, in the pocket of the nearest the way found no way to");
				unreachable.put(m.getUUID(), 0.0); // under water: not again this order
				out++;
			} else {
				left++;
			}
		}
		bot.log("水下最近的" + names().getString() + "到不了，连同它附近的共 " + out + " 只这一单不打"
				+ (left > 0 ? "；还有 " + left + " 只在别处，接着试" : ""));
		if (left == 0) {
			bot.say(requester, Component.literal("附近水下的").append(names()).append("到不了（太深，一口气打不完，或者没有不用在水下挖的路），换地方找。有水下呼吸的话，深水也能去。"));
		}
		setPhase(Phase.FIND);
		return BotTask.Status.RUNNING;
	}

	// ---- looking further ------------------------------------------------------------------

	/** Where to look from here (see Explorer). */
	private BotTask.Status lookFurther(BotPlayer bot) {
		ServerLevel level = bot.level();
		if (explorer == null) {
			explorer = explorers.computeIfAbsent(item, i -> new Explorer(level, bot.blockPosition(), worth(level), layer(level) != Habitat.Layer.SURFACE, false, Budgets.Hunt.SCAN_RADIUS, mode.speed()));
			if (!clockRestarted) {
				clockRestarted = true;
				explorer.restartClock(); // this try's own time to look (see Explorer#restartClock)
			}
		}
		if (!explorer.ready()) {
			setPhase(Phase.LOCATE);
			return BotTask.Status.RUNNING;
		}
		boolean monsters = !anyAnimals(level);
		int left = Math.max(1, wanted - (count(bot.getInventory()) - startCount));
		// Monsters come to where it is: staying is a place too, weighed like the others (see Explorer#staying).
		if (monsters && !waitedAlready && explorer.staying(level, bot.blockPosition(),
				worth(level).getOrDefault(level.getBiome(bot.blockPosition()), 0.0), left)) {
			return startWait(bot);
		}
		var owner = bot.current(requester);
		BlockPos next = explorer.timeUp() ? null : explorer.next(level, bot.blockPosition(),
				owner != null && owner.level() == level ? owner.blockPosition() : null, left);
		if (next != null) {
			if (!announcedExplore) {
				announcedExplore = true;
				bot.log("探索地图算好了，用了 " + explorer.tookMillis() + " 毫秒");
				bot.say(requester, Component.literal("附近没有").append(names()).append("，到方圆 " + Budgets.Explore.RADIUS + " 格内找。"));
			}
			waypoint = next;
			bot.log("去 " + next.getX() + ", " + next.getZ() + " 找（" + biomeName(explorer.headingBiome()) + "）");
			headFor(bot, next);
			setPhase(Phase.EXPLORE);
			return BotTask.Status.RUNNING;
		}
		if (explorer.nowhereInRange() && !memory.triedFar) {
			memory.triedFar = true;
			return startFarSearch(bot);
		}
		if (monsters && !waitedAlready) {
			return startWait(bot);
		}
		return fail(bot, explorer.timeUp() ? "找了 " + explorer.seconds() / 60 + " 分钟，没找到" + names().getString()
				: "方圆 " + Budgets.Explore.RADIUS + " 格内能去的地方都找过了，没找到" + names().getString());
	}

	/** Nowhere in range: the nearest biome that has them, wherever it is. Then it looks around there. */
	private BotTask.Status startFarSearch(BotPlayer bot) {
		Map<Holder<Biome>, Double> worth = worth(bot.level());
		locating = new FarBiome(bot.level(), b -> worth.getOrDefault(b, 0.0) > 0, bot.blockPosition(), 32);
		setPhase(Phase.LOCATE);
		return BotTask.Status.RUNNING;
	}

	private BotTask.Status locate(BotPlayer bot) {
		if (locating == null) {
			return explorer.ready() ? lookFurther(bot) : BotTask.Status.RUNNING;
		}
		FarBiome search = locating;
		FarBiome.Result result = search.poll();
		if (result == FarBiome.Result.SEARCHING) {
			return BotTask.Status.RUNNING;
		}
		locating = null;
		if (result == FarBiome.Result.ERROR) {
			return fail(bot, FarBiome.errorText());
		}
		if (result == FarBiome.Result.NONE) {
			return fail(bot, Budgets.Explore.FAR + " 格内没有" + names().getString() + "的群系");
		}
		if (search.here()) {
			// It stands in such a biome, a patch the explorer's map stepped over: no trip to where it
			// already is (it used to set off for it, "arrive" at once and give up all the same). It
			// looks through what's loaded around here instead, as gathering does.
			Mob seen = nearestPrey(bot, Budgets.Explore.WIDE_SCAN_CHUNKS * 16);
			if (seen != null) {
				target = seen;
				return lockOn(bot);
			}
			if (!anyAnimals(bot.level()) && !waitedAlready) {
				return startWait(bot);
			}
			return fail(bot, "就在" + names().getString() + "会出现的群系（" + search.biomeName() + "）里，但附近没看到");
		}
		BlockPos t = search.at();
		bot.say(requester, Component.literal("附近没有").append(names()).append("，去 " + search.distance() + " 格外的 "
				+ search.biomeName() + " 找。"));
		waypoint = t;
		memory.farTrip = true;
		headFor(bot, t);
		setPhase(Phase.EXPLORE);
		return BotTask.Status.RUNNING;
	}

	/** Structures tried for what no biome has, the whole order long (see AcquireTask): a new hunt doesn't go round the same ones again. */
	private final List<BlockPos> structuresSeen;

	private BotTask.Status toStructure(BotPlayer bot) {
		if (phaseTicks % 40 == 0 && nearestPrey(bot, Budgets.Hunt.SCAN_RADIUS) != null) {
			bot.movement().stop();
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		MovementController.Status status = bot.movement().status();
		if (status != MovementController.Status.MOVING) {
			String why = bot.movement().failReason();
			boolean stuck = Stuck.here(bot);
			bot.movement().stop();
			if (stuck) {
				return fail(bot, Stuck.say(why));
			}
			setPhase(Phase.FIND);
		}
		return BotTask.Status.RUNNING;
	}

	private FarBiome locating;

	// ---- exploring ----------------------------------------------------------------------

	private BotTask.Status explore(BotPlayer bot) {
		explorer.tick();
		ServerLevel level = bot.level();
		if (phaseTicks % 20 == 0 && (layer(level) != Habitat.Layer.SURFACE || Habitat.onSurface(level, bot.blockPosition()))) {
			explorer.look(bot.blockPosition()); // passing underneath, through the rock, it hasn't seen what's up there
		}
		if (phaseTicks % 40 == 0 && nearestPrey(bot, Budgets.Hunt.SCAN_RADIUS) != null) {
			bot.movement().stop();
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		MovementController.Status status = bot.movement().status();
		boolean over = !memory.farTrip && explorer.timeUp();
		if (status == MovementController.Status.ARRIVED || over) {
			if (memory.farTrip) {
				memory.farTrip = false;
				explorers.remove(item);
				explorer = null;
			} else {
				explorer.leavePlace();
			}
			bot.movement().stop();
			setPhase(Phase.FIND);
		} else if ((status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) && Stuck.here(bot)) {
			String why = bot.movement().failReason();
			bot.movement().stop();
			return fail(bot, Stuck.say(why));
		} else if (memory.farTrip && (status == MovementController.Status.FAILED || status == MovementController.Status.IDLE)
				&& ++memory.farTripFailures <= Budgets.Explore.TRIP_RETRIES) {
			// The one trip far off: the way there was blocked from here, not the place; from where it
			// got to, the next stretch may well go.
			bot.log("去 " + waypoint.getX() + ", " + waypoint.getZ() + " 的路上受阻（" + bot.movement().failReason() + "），从这里再走（第 "
					+ memory.farTripFailures + " 次）");
			headFor(bot, waypoint);
		} else if (status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) {
			bot.log("去不了那里（" + bot.movement().failReason() + "），换一处");
			explorer.leavePlace();
			memory.farTrip = false;
			setPhase(Phase.FIND);
		}
		return BotTask.Status.RUNNING;
	}

	/** What each biome of this dimension is worth looking for this prey in (animals if any of it are; then monsters). */
	private Map<Holder<Biome>, Double> worth(ServerLevel level) {
		if (biomeWorth == null) {
			biomeWorth = new HashMap<>();
			boolean animals = anyAnimals(level);
			for (Holder<Biome> b : Terrain.possibleBiomes(level)) {
				biomeWorth.put(b, animals ? dropsPerChunk(b) : monsterShare(b));
			}
		}
		return biomeWorth;
	}

	private Map<Holder<Biome>, Double> biomeWorth;

	/** Of the monsters that spawn in this biome, the share that's prey, by the drops they give. */
	private double monsterShare(Holder<Biome> biome) {
		int total = 0;
		double prey = 0;
		for (Spawning.Spawn entry : Spawning.spawns(biome, MobCategory.MONSTER)) {
			total += entry.weight();
			prey += entry.weight() * sources.getOrDefault(entry.type(), 0.0);
		}
		return total > 0 ? prey / total : 0;
	}

	/**
	 * Expected drops of the item per chunk of this biome, from its spawn settings: the chance a
	 * chunk gets a group of animals when generated, the share of groups that are prey (its
	 * spawn weight out of all), the group size, and drops per kill. Kinds that spawn all the time
	 * instead (fish, squid, bats) get a rough guess from their share.
	 */
	private double dropsPerChunk(Holder<Biome> biome) {
		return biomeYield.computeIfAbsent(biome, b -> {
			double drops = 0;
			for (MobCategory category : MobCategory.values()) {
				if (category == MobCategory.MONSTER) {
					continue;
				}
				List<Spawning.Spawn> entries = Spawning.spawns(b, category);
				int total = 0;
				for (Spawning.Spawn entry : entries) {
					total += entry.weight();
				}
				if (total <= 0) {
					continue;
				}
				double groupChance = category == MobCategory.CREATURE ? Spawning.creatureChance(b) : Estimates.Hunt.CONTINUOUS_SPAWN_GUESS;
				for (Spawning.Spawn entry : entries) {
					Double perKill = sources.get(entry.type());
					if (perKill != null) {
						double group = (entry.minCount() + entry.maxCount()) / 2.0;
						drops += groupChance * entry.weight() / total * group * perKill;
					}
				}
			}
			return drops;
		});
	}

	/** Where the prey lives: animals on the surface; monsters anywhere dark (see {@link Habitat}). */
	private Habitat.Layer layer(ServerLevel level) {
		if (layer == null) {
			layer = Habitat.in(level, Habitat.ofAll(sources.keySet()));
		}
		return layer;
	}

	private Habitat.Layer layer;

	/** Off towards that x/z, at the height the prey lives at (see {@link Habitat}). */
	private void headFor(BotPlayer bot, BlockPos xz) {
		ServerLevel level = bot.level();
		Habitat.Layer l = layer(level);
		bot.movement().goTo(Habitat.arrived(xz, 16, l), Habitat.target(level, xz, l, bot.blockPosition()), mode,
				!Habitat.heightKnown(l));
	}

	// ---- waiting for spawns -------------------------------------------------------------

	private BotTask.Status startWait(BotPlayer bot) {
		waitedAlready = true;
		waited = 0;
		nightWaited = 0;
		bot.movement().stop();
		bot.say(requester, Component.literal("附近没有").append(names())
				.append("，在这里等它们刷出来（怪物只在黑暗处刷新，白天在露天就等到天黑）。"));
		setPhase(Phase.WAIT);
		return BotTask.Status.RUNNING;
	}

	private BotTask.Status waitForSpawns(BotPlayer bot) {
		ServerLevel level = bot.level();
		if (layer(level) == Habitat.Layer.SURFACE && !Habitat.onSurface(level, bot.blockPosition())) {
			// Animals only appear on the surface (grass, daylight): waiting in a cave is pointless.
			MovementController.Status status = bot.movement().status();
			if (status != MovementController.Status.MOVING) {
				if (status == MovementController.Status.FAILED && phaseTicks > 1) {
					return fail(bot, "上不到地面（" + bot.movement().failReason() + "），在地下等不到" + names().getString());
				}
				bot.log("先上到地面再等（" + names().getString() + "只在地面上刷）");
				headFor(bot, bot.blockPosition());
			}
			return BotTask.Status.RUNNING;
		}
		// Monsters only spawn in the dark: under the open sky that means at night.
		boolean monsters = anyMonsters(level) && !anyAnimals(level);
		boolean canSpawn = !monsters || !level.canSeeSky(bot.blockPosition().above()) || level.isDarkOutside();
		if (canSpawn) {
			waited++;
		} else if (++nightWaited == 1) {
			bot.log("现在是白天、在露天，怪物刷不出来，等天黑");
		}
		if (waited > Budgets.Hunt.SPAWN_WAIT) {
			return fail(bot, "等了 " + Budgets.Hunt.SPAWN_WAIT / 1200 + " 分钟也没刷出" + names().getString());
		}
		if (nightWaited > Budgets.Hunt.NIGHT_WAIT) {
			return fail(bot, "等天黑等太久了，没刷出" + names().getString());
		}
		if (phaseTicks % Budgets.Hunt.RESCAN_INTERVAL == 0 && nearestPrey(bot, Budgets.Hunt.SCAN_RADIUS) != null) {
			setPhase(Phase.FIND);
		}
		return BotTask.Status.RUNNING;
	}

	// ---- fighting -----------------------------------------------------------------------

	private BotTask.Status chase(BotPlayer bot) {
		if (target == null || target.isRemoved() || !target.isAlive()) {
			// What it dropped lies around now: a source like the next mob (see find).
			bot.movement().stop();
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		// Close by: on the way there, however long the way, it isn't chasing yet.
		if (bot.distanceTo(target) <= Budgets.Movement.FOLLOW_RANGE) {
			chaseTicks++;
		}
		if (chaseTicks > Budgets.Hunt.CHASE_TIMEOUT || !MobDrops.mayHunt(target)) {
			bot.log("追不上 " + target.getType().getDescription().getString() + "，换一只");
			com.vale.helperbot.trace.Trace.remember(bot, "hunting.rejected", target, target.blockPosition(), "chase timed out or may not hunt");
			memory.rejected.add(target.getUUID());
			bot.movement().stop();
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		if (bot.isWithinEntityInteractionRange(target, 0) && bot.hasLineOfSight(target)) {
			bot.movement().stop();
			bot.movement().hands().lookAt(target.getBoundingBox().getCenter());
			if (use != null) {
				int had = count(bot.getInventory());
				bot.movement().hands().selectSlot(bot.getInventory().findSlotMatchingItem(new ItemStack(use)));
				bot.interactOn(target, net.minecraft.world.InteractionHand.MAIN_HAND);
				bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
				if (count(bot.getInventory()) <= had) {
					// (A baby, say: nothing to be had from this one.)
					bot.log("从 " + target.getType().getDescription().getString() + " 身上什么也没拿到，换一只");
					com.vale.helperbot.trace.Trace.remember(bot, "hunting.rejected", target, target.blockPosition(), "nothing to be had from it");
					memory.rejected.add(target.getUUID());
					bot.movement().stop();
					setPhase(Phase.FIND);
				}
				return BotTask.Status.RUNNING;
			}
			if (bot.getAttackStrengthScale(0.5f) >= 0.95f) {
				bot.holdWeapon();
				bot.attack(target);
				bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
			}
			return BotTask.Status.RUNNING;
		}
		// The prey keeps moving: follow it, re-aiming (without stopping) when it has wandered off.
		// The spot must be in reach AND in sight: "close" isn't enough with a block in between.
		Mob prey = target;
		com.vale.helperbot.path.PathGoal inReach = com.vale.helperbot.bot.Sight.attackSpot(bot, prey);
		BlockPos at = prey.blockPosition();
		// Only what its own search for this one found: before it has set off, what the movement
		// remembers is about the last target (a drop it couldn't get to), and every mob it picked
		// after that was "out of reach" without a search, one after another, the lot.
		if (aimedAt != null && bot.movement().shortOfBlocks() != null) {
			int blocks = com.vale.helperbot.path.BuildingBlocks.count(bot.getInventory());
			bot.log(target.getType().getDescription().getString() + " 要垫方块才过得去，身上的不够（" + blocks + " 个），有了更多方块再打它，先换一只");
			com.vale.helperbot.trace.Trace.remember(bot, "attempt.shortOfBlocksMobs", target, target.blockPosition(), "needs more blocks than " + blocks);
			shortOfBlocks.put(target.getUUID(), blocks);
			target = null;
			bot.movement().stop();
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		if (aimedAt != null && bot.movement().provenFrom() != null) {
			double far = bot.distanceTo(target);
			bot.log(target.getType().getDescription().getString() + " 到不了（" + (int) far + " 格外），除非离它近一半而且近 8 格以上，这一单不再打它，换一只");
			com.vale.helperbot.trace.Trace.remember(bot, "attempt.unreachableMobs", target, target.blockPosition(), "whole search proved it out of reach from " + bot.movement().provenFrom() + ", " + (int) far + " blocks off");
			memory.rejected.add(target.getUUID());
			unreachable.put(target.getUUID(), far);
			target = null;
			bot.movement().stop();
			setPhase(Phase.FIND);
			return BotTask.Status.RUNNING;
		}
		// Far off it keeps to the whole way it made sure of; close by it keeps up with the small windows.
		boolean near = bot.distanceTo(prey) <= Budgets.Movement.FOLLOW_RANGE;
		if (bot.movement().status() != MovementController.Status.MOVING) {
			if (aimedAt == null || !near || bot.movement().status() == MovementController.Status.FAILED) {
				bot.movement().goTo(inReach, at, mode);
			} else {
				bot.movement().follow(inReach, at, mode);
			}
			bot.movement().workAtGoal(Estimates.Hunt.FIGHT_UNDERWATER_TICKS);
			aimedAt = at;
		} else if (near && (aimedAt == null || aimedAt.distSqr(at) > 4) && !bot.movement().deciding()) {
			bot.movement().retarget(inReach, at);
			aimedAt = at;
		}
		return BotTask.Status.RUNNING;
	}

	// ---- bookkeeping --------------------------------------------------------------------

	private BotTask.Status fail(BotPlayer bot, String reason) {
		failure = reason;
		bot.movement().stop();
		return count(bot.getInventory()) - startCount > 0 ? BotTask.Status.DONE : BotTask.Status.FAILED;
	}

	private Component names() {
		var text = Component.empty();
		int i = 0;
		for (EntityType<?> type : sources.keySet()) {
			if (i > 0) {
				text.append("、");
			}
			if (i++ == 3) {
				text.append("等");
				break;
			}
			text.append(type.getDescription());
		}
		return text;
	}

	private static String biomeName(Holder<Biome> biome) {
		return biome == null ? "?" : biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
	}

	private int count(Inventory inv) {
		int n = 0;
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).is(item)) {
				n += inv.getItem(i).getCount();
			}
		}
		return n;
	}

	String describe() {
		String what = new ItemStack(item).getHoverName().getString();
		return switch (phase) {
			case FIND -> "打猎（" + what + "）：找猎物";
			case LOCATE -> "打猎（" + what + "）：看哪里有它们";
			case STRUCTURE -> "打猎（" + what + "）：去结构";
			case EXPLORE -> "打猎（" + what + "）：去 " + (waypoint == null ? "?" : waypoint.getX() + ", " + waypoint.getZ())
					+ " 找（已探索 " + (explorer == null ? 0 : explorer.seconds()) + " 秒）";
			case WAIT -> "打猎（" + what + "）：等刷新（已等 " + waited / 20 + " 秒）";
			case WAY -> "打猎（" + what + "）：算能不能到";
			case CHASE -> "打猎（" + what + "）：追击 " + (target == null ? "?" : target.getType().getDescription().getString());
			case FETCH -> "打猎（" + what + "）：捡地上的";
		};
	}

	void onEnd(BotPlayer bot) {
		if (locating != null) {
			locating.cancel();
		}
	}
}
