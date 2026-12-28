package com.vale.helperbot.memory;

import com.vale.helperbot.bot.Loot;
import com.vale.helperbot.path.Asked;
import com.vale.helperbot.path.PathStep;
import com.vale.helperbot.path.Seen;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.task.Explorer;
import com.vale.helperbot.task.OutOfReach;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything the bot remembers while it works, in one place, from what lasts longest to what lasts
 * shortest. Each level says what it holds, who adds to it, and when it starts over; a level that
 * ends takes everything under it along. The code that uses a list keeps the logic; the list itself
 * lives here.
 *
 * <pre>
 * World      lasts with the world, saved with it          (not here: see below)
 * Bot        from summoned to removed                     Memory.Bot, in BotPlayer
 *   Timed    each entry until its own time is up          Memory.Timed, in Memory.Bot
 * Order      one /bot get, from the order to done         Memory.Order, in AcquireTask
 *   Attempt  the order since it last started afresh       Memory.Attempt, in Memory.Order
 * Step       one step of the order (gather, hunt...)      Memory.Gathering, Hunting, Scooping, Restocking, Fetching
 *   Target   one block it is going for                    Memory.Target, in GatherTask
 * Trip       one way somewhere, from goTo to arriving     Memory.Trip, in MovementController
 * Search     one search for a way, one route              (not here: see below)
 * </pre>
 *
 * Not here, and why:
 * <ul>
 * <li>World: the protected chunks (guard/ProtectionZones) and the server's restrictions
 * (guard/Restrictions). Saved in the world folder and read back at start, each with its own file
 * handling; kept with that code.</li>
 * <li>Search: the cells a route has dug and let water into (path/Changes). They
 * hang on each node of the search, hundreds of thousands of them, and go with it.</li>
 * <li>Caches: what's worked out from the game's data and kept to save time (the knowledge tables,
 * Escape.Kept, Worlds#generated, path/BlockChanges). They decide nothing; throwing one away only
 * costs time.</li>
 * </ul>
 */
public final class Memory {
	private Memory() {
	}

	// ==== Bot ===============================================================================

	/** One per bot (BotPlayer#memory), from summoned to removed. Nothing in it starts over before that. */
	public static final class Bot {
		/**
		 * What it picked up itself, by item, less what it threw away again: tidying the bag only ever
		 * throws away these, never what a player gave it (BotPlayer#notePickedUp, #tidyInventory).
		 */
		public final Map<Item, Integer> pickedUp = new HashMap<>();
		/** The last things it did, for /bot log (BotPlayer#log); the oldest drop off past BotPlayer's LOG_SIZE. */
		public final ArrayDeque<String> log = new ArrayDeque<>();
		/** What it keeps for a while only. */
		public final Timed timed = new Timed();
	}

	/** Entries each kept until their own time is up (ticks of the bot's life), dropped when looked at after that. */
	public static final class Timed {
		/**
		 * Cells the next plans steer round: pos -> the tick it ends. Those that turned out to block
		 * movement although the plan thought them open (MovementController#learnObstacle), and those
		 * a step was going to that took far too long or kept failing (#giveUpOn); Budgets.Movement
		 * AVOID_TICKS each. See path/Avoided for what each means to a search.
		 */
		public final Long2IntOpenHashMap avoidUntil = new Long2IntOpenHashMap();
		/** Of {@link #avoidUntil}, the cells a step was given up on: no plan digs its way into these either. */
		public final Long2IntOpenHashMap givenUpUntil = new Long2IntOpenHashMap();
		/**
		 * The step that last ended in a replan, how often in a row, and when: the same step going
		 * wrong Budgets.Watchdog SAME_STEP_FAILURES times within SAME_STEP_WINDOW ticks is given up
		 * on (MovementController#replan).
		 */
		public PathStep failedStep;
		public int failedStepCount;
		public int failedStepTick;
		/** Mobs it won't turn on for a while, by UUID -> the tick it ends (BotPlayer: a threat it couldn't get at). */
		public final Map<UUID, Integer> ignoredUntil = new HashMap<>();
		/** Where things died or broke lately, and what dropped there (bot/Loot): Budgets.Loot MEMORY_TICKS each. */
		public final ArrayDeque<Loot.Event> lootEvents = new ArrayDeque<>();
		/** When it last picked up each item (bot/Loot). */
		public final Map<Item, Integer> lastPickup = new HashMap<>();
	}

	// ==== Order =============================================================================

	/**
	 * One order (/bot get, task/AcquireTask), from given to done or given up. The steps it plans are
	 * handed the lists they share from here; a restock in the middle of it borrows {@link #outOfReach}.
	 */
	public static final class Order {
		/** Blocks a whole search proved out of reach, and from where (task/OutOfReach): every step of the order. */
		public final OutOfReach outOfReach = new OutOfReach();
		/** Per item looked for, the map of where it has looked (task/Explorer), so a new step doesn't look there again. */
		public final Map<Item, Explorer> explorers = new HashMap<>();
		/** What the plan makes or uses: picked up as the order's own (AcquireTask#wantsPickup). */
		public final Set<Item> planItems = new HashSet<>();
		/** Plans in a row that ran out of time before finding one (AcquireTask#plan); back to 0 once one is found. */
		public int timeoutRetries;
		/** Times it walked out of a protected area to start over (AcquireTask#tryLeavingZone): at most Budgets.Acquire MAX_ZONE_EXITS. */
		public int zoneExits;
		/**
		 * Trips that failed where they set off (see MovementController#failedWhereItSetOff), in a row from
		 * one spot, and the spot (task/Stuck): stuck is where it stands, whichever step of the order sent it.
		 */
		public BlockPos stuckAt;
		public int stuckTimes;
		/** What it has found out since it last started afresh. */
		public final Attempt attempt = new Attempt();
	}

	/**
	 * The order since it last started afresh: all of it is forgotten when it walks out of a protected
	 * area to try again (what failed in there may have failed for being in there).
	 */
	public static final class Attempt {
		/** Failed gathering or hunting steps in a row, per item; Budgets.Acquire MAX_STEP_FAILURES rules the source out. */
		public final Map<Item, Integer> failures = new HashMap<>();
		/** Items not to gather any more this order (the planner leaves that way out). */
		public final Set<Item> noGather = new HashSet<>();
		/** Items not to hunt any more this order: spiders it couldn't get to are no reason to leave the cobwebs alone. */
		public final Set<Item> noHunt = new HashSet<>();
		/** Mobs a search proved out of reach, and how far off they were then (task/HuntTask#unreachable). */
		public final Map<UUID, Double> unreachableMobs = new HashMap<>();
		/** Mobs it could only get to by building, with how many blocks it had then (task/HuntTask#shortOfBlocks). */
		public final Map<UUID, Integer> shortOfBlocksMobs = new HashMap<>();
		/** Structures a hunt has gone to (task/HuntTask). */
		public final List<BlockPos> structuresTried = new ArrayList<>();
		/** Per item gathered, the structures done with (task/GatherTask#structuresDone). */
		public final Map<Item, List<BlockPos>> structuresDone = new HashMap<>();
		/** The step last planned, and how many times running it has got nothing: Budgets.Acquire MAX_REPEATS gives up. */
		public String lastAction;
		public int repeats;

		/** Forgets it all: walked out of a protected area, it tries again as if new. */
		public void clear() {
			failures.clear();
			noGather.clear();
			noHunt.clear();
			unreachableMobs.clear();
			shortOfBlocksMobs.clear();
			structuresTried.clear();
			structuresDone.clear();
			lastAction = null;
			repeats = 0;
		}
	}

	// ==== Step ==============================================================================
	// One step of an order, from planned to done or failed: each kind keeps its own. A new step is a
	// new one, with nothing in it.

	/** Gathering (task/GatherTask). */
	public static final class Gathering {
		/** It has looked for the item's biome past the explorer's range (once a step). */
		public boolean triedBiome;
		/** Trips to a far source blocked on the way: past Budgets.Gather MAX_TRAVEL_FAILURES the step fails. */
		public int travelFailures;
		/** Checks of what's in hand that failed in a row while mining (GatherTask#mine); back to 0 when one passes. */
		public int handFixes;
	}

	/** Hunting, or using something on a mob (task/HuntTask). */
	public static final class Hunting {
		/** Mobs given up on this step (out of reach, a fight that went nowhere). */
		public final Set<UUID> rejected = new HashSet<>();
		/** It has looked past the explorer's range (once a step). */
		public boolean triedFar;
		/** On the way to a biome past the explorer's range: there, a new one takes over. */
		public boolean farTrip;
		/** Times the far trip was blocked on the way: past Budgets.Explore TRIP_RETRIES it stops trying. */
		public int farTripFailures;
	}

	/** Filling a bucket or a bottle (task/ScoopStep). */
	public static final class Scooping {
		/** Places it couldn't fill from: at Budgets.Scoop MAX_TRIES the step fails. */
		public final Set<BlockPos> rejected = new HashSet<>();
		/** It has looked past the explorer's range (once a step). */
		public boolean triedFar;
		/** Times the far trip was blocked on the way: past Budgets.Explore TRIP_RETRIES it stops trying. */
		public int farTripFailures;
	}

	/** Getting building blocks back up (task/RestockStep). */
	public static final class Restocking {
		/** Kinds of ground it already tried to dig for them. */
		public final Set<Item> tried = new HashSet<>();
	}

	/** Going for items on the ground, inside a gathering or hunting step (task/DropFetch). */
	public static final class Fetching {
		/** Items (by UUID) it found no way to, or arrived by and couldn't take: not gone for again this step. */
		public final Set<UUID> unreachable = new HashSet<>();
		/**
		 * Items it has had a route to: the ticks the planner last gave for the way there, with where the
		 * item was. They're weighed by that while the item stays put (DropFetch#cost), not given up for good.
		 */
		public final Map<UUID, Known> known = new HashMap<>();
		/** Times the plan said "there, in reach of it" and it wasn't, the item not having moved; starts over with each item. */
		public int falseArrivals;

		public record Known(double ticks, Vec3 itemAt) {
		}
	}

	/** One block a gathering step is going for (task/GatherTask): a new block, a new one. */
	public static final class Target {
		/** Times in a row it was sent back to walk to the block it had just arrived at (GatherTask#mine). */
		public int reachBounces;
	}

	// ==== Trip ==============================================================================

	/**
	 * One way somewhere (bot/MovementController), from goTo to arriving or failing: a new goal, a new
	 * one. Lent out for a breath or a fight, the task's own is put by as it was (a copy, in
	 * MovementController.TaskState) and taken back after.
	 */
	public static final class Trip {
		/** Nearest it has been to the target so far (MovementController#checkProgress). */
		public double bestDistance = Double.MAX_VALUE;
		/** Ticks since it last got nearer, or somewhere new: past Budgets.Watchdog NO_PROGRESS_TICKS the search goes up a level. */
		public int ticksWithoutProgress;
		/** Times it got itself unstuck without getting nearer; back to 0 when it gets nearer. */
		public int recoveries;
		/** Searches in a row that found nothing (the no-path strike): back to 0 for any bit of the way taken. */
		public int emptyPlans;
		/** What the last of them was asked: asked the very same again it'd find nothing again (see bot/RouteSearch#sameAgain). Null: none. */
		public Asked nothing;
		/**
		 * Digs on the way the hand couldn't do (water come in that the plan couldn't know of, say): at
		 * Budgets.Movement MAX_REFUSED_DIGS the trip fails, and the task gives up on what it was going to.
		 */
		public int refusedDigs;
		/** Smallest search level to start from; raised when it stops getting nearer, back to 0 well past the obstacle. */
		public int minLevel;
		/** How far off it was when {@link #minLevel} was raised. */
		public double escalatedAtDistance;
		/** Most nodes for the next whole search, for both its looks if it takes two (MovementController#limitSearch, RouteSearch#lookWider). */
		public int lockNodes = Budgets.Movement.LOCK_NODES;
		/** Where it was when a whole search with the head out proved there's no way: "no" is only believed so. */
		public BlockPos provenFrom;
		/** Where it was when it found the way needed blocks it hadn't got. */
		public BlockPos shortOfBlocksAt;
		/** Where it stood when it set off (MovementController#goTo): a trip that fails close by never got going. */
		public BlockPos from;
		/**
		 * Places it was told there's no way on from, under water, on a full breath, in the widest window
		 * (bot/RouteSearch: the answer to "would a breath help?" was no, or the widest search from there,
		 * put by for a breath, found nothing and not for air). A bit of the way that ends at one leads
		 * nowhere and isn't taken (see Budgets.Route DEAD_END_BLOCKS): after a breath, the partial search
		 * from the air hole sent it straight back there, round and round (WB9).
		 */
		public final List<BlockPos> deadEnds = new ArrayList<>();
		/**
		 * What its searches have got to, going part of the way at a time (see {@link Seen}). Like {@link #been} it's kept to the trip's end,
		 * whatever comes between: forgotten after a fight, say, a fight every time round had it go round for good
		 * (LP7). Shared with what's put by, not copied: it only ever grows.
		 */
		public Seen seen = new Seen();
		/** Where it has been, by cubes of Budgets.Route BEEN_BLOCKS: a stretch that ends there didn't look far enough (see bot/RouteSearch). */
		private LongOpenHashSet been = new LongOpenHashSet();
		/** What running straight to the target from where it set off would take, ticks. */
		private double straight;
		/** Ticks under way since it was last at its nearest. */
		private int roundabout;

		/** Off to somewhere from {@code from}, at {@code speed} blocks a tick: what was found out on the way to somewhere else is no use. */
		public void setOff(BlockPos from, BlockPos to, double speed) {
			straight = Math.sqrt(from.distSqr(to)) / speed;
			roundabout = 0;
			seen = new Seen();
			been = new LongOpenHashSet();
			deadEnds.clear();
		}

		/** A tick under way, here; whether that's somewhere new, on a way round that isn't too long yet (see Budgets.Watchdog ROUNDABOUT). */
		public boolean comeSomewhereNew(BlockPos here, boolean nearest) {
			roundabout = nearest ? 0 : roundabout + 1;
			return been.add(cube(here, 0, 0, 0)) && roundabout <= Budgets.Watchdog.ROUNDABOUT * straight;
		}

		/** Has it been here, or next to it? */
		public boolean beenBy(BlockPos pos) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						if (been.contains(cube(pos, dx, dy, dz))) {
							return true;
						}
					}
				}
			}
			return false;
		}

		private static long cube(BlockPos p, int dx, int dy, int dz) {
			int size = Budgets.Route.BEEN_BLOCKS;
			return BlockPos.asLong(Math.floorDiv(p.getX(), size) + dx, Math.floorDiv(p.getY(), size) + dy, Math.floorDiv(p.getZ(), size) + dz);
		}

		/** A fight starts from here: how near it has got, and the strikes, start over; the rest goes on. */
		public void chaseStart() {
			bestDistance = Double.MAX_VALUE;
			ticksWithoutProgress = 0;
			emptyPlans = 0;
			refusedDigs = 0;
		}

		/** As it is now, to put by (see Trip). */
		public Trip copy() {
			Trip t = new Trip();
			t.bestDistance = bestDistance;
			t.ticksWithoutProgress = ticksWithoutProgress;
			t.recoveries = recoveries;
			t.emptyPlans = emptyPlans;
			t.nothing = nothing;
			t.refusedDigs = refusedDigs;
			t.minLevel = minLevel;
			t.escalatedAtDistance = escalatedAtDistance;
			t.lockNodes = lockNodes;
			t.provenFrom = provenFrom;
			t.shortOfBlocksAt = shortOfBlocksAt;
			t.from = from;
			t.deadEnds.addAll(deadEnds);
			t.seen = seen;
			t.been = been;
			t.straight = straight;
			t.roundabout = roundabout;
			return t;
		}
	}
}
