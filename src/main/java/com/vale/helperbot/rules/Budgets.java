package com.vale.helperbot.rules;


/**
 * How far, how long, how many times: search sizes, time slices, scan radii, retries and timeouts.
 * Performance and patience; the numbers tuned most often.
 */
public final class Budgets {
	private Budgets() {
	}

	/** From bot/BotPlayer.java. */
	public static final class Bot {
		private Bot() {
		}

		/** Ticks between looks around for ground to dig, while low and there was none. */
		public static final int RESTOCK_LOOK_TICKS = 100;

		/** In lava, ticks between looks for a way out from the same cell (it crosses one in 25). */
		public static final int LAVA_LOOK_TICKS = 40;

		/** Shut in under water with no way to dig out either, ticks between looks: what's round it may change. */
		public static final int DIG_OUT_LOOK_TICKS = 100;

		/** Something that hit us this recently counts as a threat even if it isn't "targeting" us. */
		public static final int RECENT_HIT_TICKS = 60;

		/** Give up going after a mob after this long (it's up a pillar, flying...)... */
		public static final int CHASE_GIVE_UP = 200;

		/** ...and leave it alone (unless it comes within reach) for this long. */
		public static final int IGNORE_TICKS = 300;
	}

	/** From bot/Threats.java, bot/Footwork.java. */
	public static final class Fight {
		private Fight() {
		}

		/** Ticks looked ahead at what may hit it: an arrow from ten blocks off takes 7. */
		public static final int AHEAD = 14;

		/** Each way tried is one direction for the first few of them, then another for the rest: how many the first is held for. */
		public static final int TURNS_AT = 4;

		/** Standing still so long, it goes for what's after it (see Conduct.Fight#MOVES). Going round five zombies side by side takes more than a second, most of it to the side (FT17b). */
		public static final int STILL_TICKS = 40;

		/** Hardly getting anywhere for this long, straight back to what it was at, it looks for a way. */
		public static final int BACK_TICKS = 10;

		/** The longest it stays at one mob at a time; then back to its job, for {@link #STILL_TICKS} at the least. */
		public static final int AT_IT = 300;

		/** Directions tried, all round. */
		public static final int DIRECTIONS = 16;

		/** Taken to reach a mob from this far, blocks: a little short of what it does (Player's entity reach, 3), it may move. */
		public static final double REACH = 2.9;
	}

	/** From knowledge/CraftPlanner.java. */
	public static final class Planner {
		private Planner() {
		}

		/** Loaded chunks around the bot looked through for sources. */
		public static final int NEARBY_CHUNKS = 4;

		/** Sources looked at when estimating a trip (the nearest ones). */
		public static final int MAX_SITES = 64;

		/** Deep enough for e.g. diamond pickaxe <- diamond <- iron pickaxe <- iron <- stone pickaxe <- cobblestone <- wooden pickaxe <- planks <- log. */
		public static final int MAX_DEPTH = 16;

		/** Cap on explored (item, need) nodes per plan, so planning stays a few milliseconds. */
		public static final int SEARCH_BUDGET = 40_000;

		/**
		 * Safety net only: planning runs on the server thread, so it never takes longer than this.
		 * Normally a plan takes tens of milliseconds (a diamond pickaxe from an empty bag: ~70 ms, the
		 * very first plan after start a few hundred while caches fill). If this is ever hit, the best
		 * plan found so far is used and it's logged: that's a bug to look into, not a normal case.
		 */
		public static final long TIME_LIMIT_NANOS = 2_000_000_000L;

		/** How many different recipes, and ingredient alternatives, to try per item. */
		public static final int MAX_RECIPES = 4;

		public static final int MAX_ALTERNATIVES = 3;
	}

	/** From game/StructureIndex.java, game/StructureOdds.java. */
	public static final class Structures {
		private Structures() {
		}

		/** Most chunks searched around a point for the nearest structure. */
		public static final int SEARCH_CHUNKS = 200;

		/** Times each structure is put together. Enough to tell one in four from nine in ten. */
		public static final int SAMPLES = 100;

		/** A structure that takes longer than this stops at what it has (at least {@link #MIN_SAMPLES}). */
		public static final long STRUCTURE_BUDGET_NANOS = 5_000_000_000L;

		public static final int MIN_SAMPLES = 20;

		/** Where the samples are taken: random chunks this far off the centre, either way. */
		public static final int SPREAD_CHUNKS = 625;
	}

	/** From game/MobDrops.java. */
	public static final class Mobs {
		private Mobs() {
		}

		public static final int TRIALS = 400;
	}

	/** From task/ComeTask.java, task/CraftStep.java, task/DropFetch.java, task/WhichOne.java, task/SmeltStep.java, task/Station.java. */
	public static final class Steps {
		private Steps() {
		}

		/** How often to look again for a way to a player it can't get to. */
		public static final int RETRY_TICKS = 600;

		/** Re-plan once the item has moved this far from where the plan was made for. */
		public static final double REAIM_DISTANCE = 0.25;

		/** Of blocks (to mine, or to fill a container at), or mobs, the nearest so many at most are given to one search to say which it has soonest (see WhichOne#soonest). */
		public static final int SOONEST_OF = 64;

		/** But not more often than this (a plan needs a tick or two to come back from the background). */
		public static final int REAIM_TICKS = 5;

		/** In pickup range this long with nothing picked up: something the plan didn't foresee (logged). */
		public static final int IN_RANGE_TICKS = 40;

		/** Give up if the furnace makes no progress for this long. */
		public static final int STALL_TICKS = 600;

		public static final int MAX_WALKS = 3;

		/** Under a roof: dry ground this far above or below its own height counts (see task/Station). */
		public static final int DRY_GROUND_HEIGHT = 8;

		/** Ticks between crafts, so it doesn't look instant. */
		public static final int CRAFT_INTERVAL = 4;
	}

	/** From task/HuntTask.java. */
	public static final class Hunt {
		private Hunt() {
		}

		public static final int SCAN_RADIUS = 64;

		/** Give up on one mob after chasing it this long (it may be unreachable, e.g. flying). */
		public static final int CHASE_TIMEOUT = 1200;

		/** Waiting for spawns: this long while they can actually spawn (dark, for monsters). */
		public static final int SPAWN_WAIT = 6000;

		/** ...and at most this long for the night to come. */
		public static final int NIGHT_WAIT = 12_000;

		public static final int RESCAN_INTERVAL = 100;

		public static final int MAX_STRUCTURES = 3;
	}

	/** From task/GatherTask.java, task/WhichOne.java. */
	public static final class Gather {
		private Gather() {
		}

		public static final int SCAN_CHUNKS = 6;

		public static final int TRAVEL_SCAN_CHUNKS = 3;

		public static final int TRAVEL_SCAN_INTERVAL = 100;

		/** Items lying within this are sources: the same range it looks for blocks in. */
		public static final double DROP_RANGE = SCAN_CHUNKS * 16;

		public static final int MAX_ANOMALIES = 6;

		/** Ticks after a break to look at what it dropped (the drop tracker's window, plus a little). */
		public static final int DROP_CHECK_TICKS = 7;

		/** How many of the nearest targets are compared each time it picks the next one. */
		public static final int TARGETS_COMPARED = 12;

		/** Most structures tried for one item in an order. */
		public static final int MAX_STRUCTURES = 3;

		public static final int MAX_REACH_BOUNCES = 3;
	}

	/** From bot/MovementController.java. */
	public static final class Movement {
		private Movement() {
		}

		/** Jumps allowed for one pillar step before giving up on it (e.g. something blocks the jump). */
		public static final int MAX_PILLAR_JUMPS = 3;

		/** Start planning the next stretch when this few steps of the current path are left. */
		public static final int LOOKAHEAD_STEPS = 5;

		public static final int MAX_EMPTY_PLANS = 2;

		/** Moved less than this on a trip that failed: it never got going (see MovementController#failedWhereItSetOff). */
		public static final int STUCK_BLOCKS = 4;
		/** Trips in a row that never got going, from one spot: then it's stuck there (see task/Stuck). Three fortresses tried from one (NE4). */
		public static final int STUCK_TRIPS = 3;

		/** Digs on the way it may find it can't do, on one trip, before the trip is given up (see memory/Memory.Trip#refusedDigs). */
		public static final int MAX_REFUSED_DIGS = 3;

		/** Past this it goes by the windows (LocalPathfinder#LEVELS), like anywhere it can't see. */
		public static final int LOCK_RANGE = 128;

		/** About 15 seconds in the background: no way found by then counts as none. */
		public static final int LOCK_NODES = 1_000_000;

		/** Within this it follows what moves by the small windows; further off it keeps to the whole way. */
		public static final double FOLLOW_RANGE = 16;

		/** On the way up for air, plan again this often. */
		public static final int WATER_REPLAN_TICKS = 20;

		/** Ticks of being blocked (not moving at all) before the obstacle is learned and avoided. */
		public static final int BLOCKED_LEARN_TICKS = 6;

		/** How long a learned obstacle is avoided, in ticks (the world may change, e.g. it gets mined). */
		public static final int AVOID_TICKS = 600;

		/** How many steps ahead are checked against the world as it is now. */
		public static final int VERIFY_AHEAD = 5;

		public static final int VERIFY_INTERVAL = 5;
	}

	/** From bot/Headway.java. */
	public static final class Watchdog {
		private Watchdog() {
		}

		/**
		 * Search bigger (then give up) when for this long, and what the stretch in hand is planned to take, it has neither got
		 * nearer the target nor come anywhere it hadn't been on this trip (see Headway#checkProgress).
		 */
		public static final int NO_PROGRESS_TICKS = 400;

		/**
		 * Coming somewhere new only counts while the way round, since it was last at its nearest, has taken no more than this many
		 * times what running straight there from the start would: where there's no way, and no end to the land,
		 * there's always somewhere new (LP13). Estimated: the longest way round of the scenes takes 3.6 (LP12).
		 */
		public static final int ROUNDABOUT = 5;

		/** Treat the bot as stuck when it hasn't moved at all for this long. */
		public static final int FROZEN_TICKS = 40;

		public static final int MAX_RECOVERIES = 4;

		/** A step may take this much longer than its estimate before it's given up on. */
		public static final int STEP_TIMEOUT_EXTRA = 100;

		public static final int SAME_STEP_FAILURES = 3;

		/** Failures of the same step further apart than this don't count as "in a row". */
		public static final int SAME_STEP_WINDOW = 600;
	}

	/** From bot/RouteSearch.java. */
	public static final class Route {
		private Route() {
		}

		/**
		 * How long the server thread waits for a search it just started, so a short one (most of
		 * them) is taken in the same tick; a longer one is picked up in a later tick.
		 */
		public static final long PLAN_WAIT_NANOS = 1_000_000;

		/** A partial path must get at least this many blocks closer, or a bigger window is tried. */
		public static final double MIN_USEFUL_PROGRESS = 3.0;

		/**
		 * A partial path that ends this near (each way) a place this trip was told there's no way on from
		 * (memory/Memory.Trip#deadEnds) leads nowhere, like one that gets too little closer: a
		 * pocket's ends lie about so far from where it was asked.
		 */
		public static final int DEAD_END_BLOCKS = 4;

		/** Where it has been on a trip is kept by cubes this big (memory/Memory.Trip#been). */
		public static final int BEEN_BLOCKS = 4;

		/** Around the bot and where it's going (see RouteSearch#box): the way may lead a little off the straight line. */
		public static final int LOCK_MARGIN = 32;

		/** The same to the sides, the second time, when there was no way inside but one on past a side (see RouteSearch#lookWider). */
		public static final int LOCK_WIDER = 64;

		/** And most cells it takes for that: of 80 ways the whole search found in the soak worlds, 78 came up within this many; no way takes all there is. */
		public static final int LOCK_WIDER_NODES = 100_000;

		/** Most cells of a search through everything: it's what a window of a hundred blocks of deep sea comes to. */
		public static final int WAY_NODES = 2_000_000;

		/** Around the targets: where they're reached from, and the way up from there. */
		public static final int WAY_MARGIN = 8;

		/** Most nodes of a search through a protected area: its window is many times the usual ones. */
		public static final int ZONE_NODES = 400_000;
	}

	/** From path/LocalPathfinder.java, path/PathJob.java. */
	public static final class Search {
		private Search() {
		}

		/**
		 * Good enough is good enough: what's left is reckoned this much higher (weighted A*), so with a
		 * way in hand it no longer goes through all that could be a little better. A way costs at most
		 * this factor more than the best one; over 55 slow searches it was under 1% on the whole, for a
		 * quarter of the cells. At 2 the ways cost 8.5% more, and thinking and walking together take
		 * longer than at 1.3 (docs/data/stand-and-think-2026-12-22.txt).
		 * The estimate itself still may never be over what it takes: this factor holds only as it isn't.
		 */
		public static final double HEURISTIC_WEIGHT = 1.3;

		/** The same for a partial search: its way is planned again before its end anyway. */
		public static final double PARTIAL_HEURISTIC_WEIGHT = 1.4;

		/** Most cells looked at for a way out of lava, each time (see path/LavaExit): about 50 blocks each way over a lake. */
		public static final int LAVA_CELLS = 8_000;

		/** The windows round the bot, the smallest first, tried in turn when one finds nothing useful: blocks to the sides, up, down, and most nodes (see LocalPathfinder.Limits). */
		public static final int[][] WINDOWS = {{16, 8, 16, 40_000}, {32, 16, 24, 100_000}, {64, 24, 32, 200_000}};

		/**
		 * Under water the first is a cube of 16 each way: about as far as one breath goes (sprint-
		 * swimming), and tall enough to take in the surface from most depths, so the plan can route up for
		 * a breath itself (see breathe). It was 8: from 10 down the surface was outside, and only the
		 * breathing layer could take it up. Each node also carries the air left, which multiplies the
		 * nodes; searches run in the background, so the main thread pays only for copying the blocks.
		 */
		public static final int[] WATER_WINDOW = {16, 16, 16, 40_000};

		/** Expand at least this many nodes before a partial search may stop at the window edge. */
		public static final int EARLY_STOP_MIN_NODES = 1_500;

		/** Cost maps kept for the next search of the same (see path/KeptMaps), per bot. */
		public static final int KEPT_MAPS = 2;

		/** And their blocks together at most, the one in use among them (each block a few dozen bytes): past it, only the newest. */
		public static final long KEPT_MAP_CELLS = 6_000_000;

		/**
		 * Cost factor for the cells left to walk of the previous path, when planning again towards the same
		 * goal: the new plan sticks to the old one unless something else is clearly better, instead of
		 * swinging to a different route at every re-plan (borrowed from Baritone).
		 */
		public static final double FAVOR_PREVIOUS = 0.5;

		/**
		 * A partial path is picked by trading progress against cost at several weights (lowest first),
		 * taking the first that gets at least {@link #MIN_PARTIAL_BLOCKS} away from the start: not
		 * just "closest to the target", which could be an expensive dead end (borrowed from Baritone).
		 */
		public static final double[] PARTIAL_WEIGHTS = {1.5, 2, 2.5, 3, 4, 5, 10};

		public static final double MIN_PARTIAL_BLOCKS = 5;

		/** A partial path gets it at least this much nearer, in blocks of running, or it's none (see LocalPathfinder#step). */
		public static final double MIN_PARTIAL_GAIN = 1;

		/** Long partial paths lose their last tenth: the far end, at the edge of what was searched, is the least sure part. */
		public static final int CUTOFF_MIN_STEPS = 30;

		public static final double CUTOFF_KEEP = 0.9;

		/** Slice of search between checks for cancellation. */
		public static final long SLICE_NANOS = 5_000_000;
	}

	/** From path/TravelEstimate.java. */
	public static final class Travel {
		private Travel() {
		}

		/** Columns this far off count for where the open air is (see TravelEstimate#top). */
		public static final int AROUND = 2;

		/** Along the way, a column looked at every this many blocks, and at most so many, for sea or land. */
		public static final int SAMPLE_EVERY = 16, MAX_SAMPLES = 16;
	}

	/** From path/Escape.java. */
	public static final class Escape {
		private Escape() {
		}

		/** Sections of blocks kept as read, 4 KB each, and of a field, up to 20 (see path/AirField): some times what a breath reaches; past this it starts afresh. */
		public static final int SECTIONS = 2048;

		/** A pool of no more cells than this is gone through whole, to say there's no air to it (see path/AirField#shut). */
		public static final int POOL = 4096;

		/** Routes whose own way out one search keeps (see path/EscapeAfter): past this it starts afresh. */
		public static final int ROUTES = 4096;

		/** Give up looking straight up through a lid after this many blocks (deeper than any ocean). */
		public static final int MAX_UP = 64;
	}

	/** From path/Worlds.java. */
	public static final class Worlds {
		private Worlds() {
		}

		public static final int KEEP_COLUMNS = 1 << 20;
	}

	/** From path/MineSpot.java, path/MineCost.java. */
	public static final class Mining {
		private Mining() {
		}

		/** Kept short of the bot's full reach, blocks: to be safe of rounding and of standing a bit off the middle. */
		public static final double REACH_MARGIN = 0.3;

		/** Solid blocks counted at the most on the way to something buried, straight there or down to it: past that it's dear enough. */
		public static final int MAX_TUNNEL = 96;
	}

	/** From bot/Loot.java. */
	public static final class Loot {
		private Loot() {
		}

		/** Forget a break after this long. */
		public static final int MEMORY_TICKS = 2400;

		public static final int MAX_EVENTS = 96;

		/** How far drops end up from where they came out: scattered, rolled, floated up in water. */
		public static final double SPREAD_XZ = 8, SPREAD_DOWN = 4, SPREAD_UP = 32;

		/** Items that appear this soon after a break are what it dropped. */
		public static final int SPAWN_WINDOW = 5;

		public static final double MAX_DISTANCE = 48;
	}

	/** From game/DropAnalysis.java. */
	public static final class Drops {
		private Drops() {
		}

		/** Random drops (e.g. flint from gravel) get a few tries before we decide a block doesn't drop it. */
		public static final int TRIALS = 4;

		/** Cap on sampled states per block. */
		public static final int MAX_VARIANTS = 64;

		/** Rolls per probe tool when looking for a rare drop. */
		public static final int RARE_TRIALS = 400;

		public static final int SURE_MAX_TRIALS = 2_000;
	}

	/** From task/AcquireTask.java. */
	public static final class Acquire {
		private Acquire() {
		}

		public static final int MAX_STEPS = 80;

		/** The same action failing to change anything this many times in a row means we're stuck. */
		public static final int MAX_REPEATS = 3;

		public static final int MAX_TIMEOUT_RETRIES = 3;

		/** A source of an item is given up on for this task only after this many failures in a row. */
		public static final int MAX_STEP_FAILURES = 3;

		/** Times one order may walk out of a protected area to try again. */
		public static final int MAX_ZONE_EXITS = 2;
	}

	/** From task/OutOfReach.java, task/HuntTask.java. */
	public static final class OutOfReach {
		private OutOfReach() {
		}

		/**
		 * What a thorough finding rules out around what was found out of reach, this far each way (5 x 5 x 5
		 * with it in the middle): the rest of that pocket, or it dives once for each. For blocks (see OutOfReach#tripFailed),
		 * and for mobs under water (see HuntTask#way): one number, so the two can't drift apart. It was 4 each
		 * way, 9 x 9 x 9: more than a pocket, and a lot to lose when the finding was wrong.
		 */
		public static final int POCKET = 2;

		/** Past this from where it found out, it may come at it some way it never saw; and that's past what it scans for targets. */
		public static final int SEARCHED = 100;

		/** A mob or an item there was no way to: this much closer at least before it looks again (see OutOfReach#tooFar). */
		public static final double CLOSER = 8;

		/** Trips to one thing that may have a mishap on the way (stuck, digs that wouldn't go), before it's left alone. */
		public static final int TRIES = 3;
	}

	/** From task/RestockStep.java. */
	public static final class Restock {
		private Restock() {
		}

		/** Chunks round it looked through for ground: no more than the gathering that then digs it looks through (Gather#SCAN_CHUNKS). */
		public static final int SCAN_CHUNKS = 4;
	}

	/** From task/ScoopStep.java. */
	public static final class Scoop {
		private Scoop() {
		}

		public static final int SCAN_CHUNKS = 4;

		public static final int TRAVEL_SCAN_INTERVAL = 100;

		public static final int MAX_TRIES = 8;
	}

	/** From task/Explorer.java, task/FarBiome.java. */
	public static final class Explore {
		private Explore() {
		}

		/** How far from where it started it may go looking. */
		public static final int RADIUS = 2000;

		/** When the biome it wants is nowhere inside {@link #RADIUS}: the one trip to the nearest, up to this far. */
		public static final int FAR = 10_000;

		/** Blocks between the points that search looks at, as the game's own /locate biome. */
		public static final int FAR_STEP = 32;

		public static final int GRID = 48;

		/** This near, across, to where it was heading far off (a place on the map, a biome, a structure): it's there (see Habitat#arrived). */
		public static final int ARRIVED = 16;

		public static final int MAX_TICKS = 12_000;

		/** Found closer than this (horizontally): it's the biome it stands in, not a trip. */
		public static final int HERE = 48;

		/** Already in it: how far round to look through what's loaded, chunks (about the usual view distance). */
		public static final int WIDE_SCAN_CHUNKS = 10;

		/** On the way to a far biome or a structure, blocked this many times it goes on from where it got to; once more, it gives that one up. */
		public static final int TRIP_RETRIES = 3;
	}

	/** From bot/ZoneReminder.java, command/BotCommands.java, guard/ZoneExit.java. */
	public static final class Zones {
		private Zones() {
		}

		/** A gap in the chunks with more than this many chunks of its own is open country. */
		public static final int MAX_HOLE = 1024;

		/** Most chunks of one area looked at. */
		public static final int MAX_AREA = 40_000;

		/** Most chunks one /bot protect chunks may protect. */
		public static final int MAX_CHUNKS_AT_ONCE = 64;

		public static final int EVERY_TICKS = 20 * 60 * 5;
	}
}
