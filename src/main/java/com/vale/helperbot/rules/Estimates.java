package com.vale.helperbot.rules;


/**
 * Numbers in the cost and time estimates that the game doesn't give us, gathered so they can be
 * seen together. Each one that is still a guess is a candidate for game data (see
 * docs/core/DEV_GUIDELINES.md, "game data, not tuned factors").
 */
public final class Estimates {
	private Estimates() {
	}

	/** From knowledge/CraftPlanner.java. */
	public static final class Planner {
		private Planner() {
		}

		// All costs are real game ticks: what walking, mining, cooking and fighting take is worked out
		// from the game (see Given#ticks, ByMining#breakTicks, ByHunting#killTicks, ByMaking#stationUse). What can't be known before
		// going is said in blocks, and turned into ticks at the bot's real speed.
		/** With nothing in the loaded chunks: about how far off the next place that has it is. */
		public static final int TRIP_BLOCKS = 500;

		/** From one source to the next, where they are, when it doesn't know them yet. */
		public static final int BETWEEN_SOURCES_BLOCKS = 8;

		/** Filling one container, once there (see ScoopStep). */
		public static final double FILL_PER_ITEM = 5;

		/** One craft: CraftStep waits out its interval, then crafts on the tick after. */
		public static final double CRAFT_PER_OP = Budgets.Steps.CRAFT_INTERVAL + 1;

		/**
		 * Putting a station down, or using something on a block (stripping, pouring): the bot does it
		 * in the tick it decides to, nothing waits (see Station, UseStep). Not a guess.
		 */
		public static final double PLACE_TICKS = 1;

		/** Running after what it hit, per kill. */
		public static final int CHASE_BLOCKS = 12;

		/** From one place it fills a container at to the next. */
		public static final int NEXT_FILL_BLOCKS = 4;

		/** To the next herd, once the animals around are used up. */
		public static final int NEXT_HERD_BLOCKS = 100;

		/**
		 * A monster turning up, once the ones around are used up: not known in advance, the game spawns
		 * them by chance, a few at a time, in the dark. A rare drop takes many kills, and those go at
		 * this rate: 3 iron ingots from zombies is ~120 zombies, nights of it, not 120 quick kills.
		 */
		public static final double SPAWN_WAIT_PER_KILL = 900;
	}

	/** From game/StructureIndex.java. */
	public static final class Structures {
		private Structures() {
		}

		/** With no regular spacing to go by (strongholds, placed in rings). */
		public static final int UNKNOWN_DISTANCE = 1500;
	}

	/** From path/Air.java. */
	public static final class Diving {
		private Diving() {
		}

		/**
		 * Time to keep for collecting what the work drops, on the same dive: it lands within a block or
		 * two (in the hole just dug, say). Without it the bot mined the block, found too little air to
		 * swim the one block down to the drop, went up for air and came back for it.
		 */
		public static final int PICKUP_TICKS = 40;
	}

	/**
	 * From bot/Footwork.java: what a way of the next moments is worth, in points of health it would cost. From simulated fights
	 * (docs/data/dodge-2026-12-28.txt).
	 */
	public static final class Fight {
		private Fight() {
		}

		/** For each block off where it means to be at the end of it; the same for each block out of reach of one it's after. */
		public static final double OFF_ITS_WAY = 0.05, OFF_ITS_FOE = 0.04;

		/** A blow got in at one it's after is worth this much, and this more for each point of damage it does. */
		public static final double BLOW = 0.25, BLOW_PER_POINT = 0.15;

		/** What's a tick later counts for this much less, a blow it takes and one it gets in alike: by then it may be otherwise. */
		public static final double LATER = 0.025;

		/** Leaving what it's at has to save this much, or it isn't worth it. */
		public static final double WORTH_IT = 0.02;
	}

	/** From task/HuntTask.java. */
	public static final class Hunt {
		private Hunt() {
		}

		/** Animals in a group, worldgen: a share of continuously spawning kinds (fish, squid, bats...) are about. */
		public static final double CONTINUOUS_SPAWN_GUESS = 0.3;

		/**
		 * Ticks a kill takes besides getting there (a few hits, the mob running), for weighing a mob
		 * against an item on the ground on one scale (see DropFetch#cost).
		 */
		public static final double KILL_TICKS = 100;

		/** Ticks of fighting under water, besides getting there: a few hits on a swimming mob. */
		public static final double FIGHT_UNDERWATER_TICKS = 80;
	}

	/** From path/moves/MoveRules.java. */
	public static final class Moves {
		private Moves() {
		}

		/**
		 * What using up a building block is worth, in ticks of going another way: a preference, never time (the
		 * time is MoveTimes'). A guess, standing in for the time it takes to get another (about 30 ticks a block,
		 * restocking 40; see BUGS.md 2026-12-19): chosen so a bridge costs what it did before its time was right.
		 */
		public static final double BLOCK_USED = 5;

		/** What a point of health lost landing is worth, in ticks of going another way: a preference, like {@link #BLOCK_USED}. */
		public static final double HEALTH_POINT = 10;
	}

	/** From path/BreakTimes.java, guard/Guard.java. */
	public static final class Breaking {
		private Breaking() {
		}

		/**
		 * What a tool is worth, in ticks of work to replace it, spread over its uses: each block it
		 * mines costs this over its durability. Small on purpose (tools aren't dear in survival, and the
		 * player gave them): about 2 ticks a block with an iron pickaxe, under half one with diamond.
		 * Enough that a long tunnel isn't free next to walking, not enough to steer short digs.
		 */
		public static final double REPLACE_TICKS = 600;

		/** Extra planning cost of a break with a gravity block over it, that will come down (Guard#breakRiskCost). A guess. */
		public static final double FALLING_RISK = 40;

		/** Extra planning cost of a break next to a liquid, that may flood in (Guard#breakRiskCost). A guess. */
		public static final double FLOOD_RISK = 30;
	}

	/** From task/GatherTask.java. */
	public static final class Gather {
		private Gather() {
		}

		/** Blocks that (almost) always drop the item: for these, simulating the drop is a sure answer. */
		public static final double SURE_DROP_RATE = 0.95;
	}
}
