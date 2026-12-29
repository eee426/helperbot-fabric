package com.vale.helperbot.rules;

import java.util.Set;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * What the bot should and shouldn't do: rules we chose, which decide its behaviour and seldom change.
 */
public final class Conduct {
	private Conduct() {
	}

	/** From bot/BotPlayer.java. */
	public static final class Bot {
		private Bot() {
		}

		/** Ranged attackers (skeletons, witches, pillagers...) this close are chased down. */
		public static final double RANGED_ENGAGE_RANGE = 10;

		/** Tidy the bag when this few free slots are left. */
		public static final int LOW_FREE_SLOTS = 2;
	}
	/** From bot/Threats.java, bot/Fight.java. */
	public static final class Fight {
		private Fight() {
		}

		/** How far off it feels what's after it, blocks: a skeleton shoots from 15. */
		public static final double FEELS = 16;

		/** It goes after none further than this from what it was at, but one in its way back there. At 16, a skeleton stepping back would be let go again and again (FT4b). */
		public static final double LED_OFF = 32;

		/** Getting less far than this with what it's at in Budgets.Fight#STILL_TICKS, it's standing still (up and down count too). */
		public static final double MOVES = 1;
	}

	/** From path/Mode.java. */
	public static final class Drops {
		private Drops() {
		}

		/** Health it keeps, whatever it jumps down on a way (3 hearts). Diving keeps more: {@link Diving#KEEP_HEALTH}. */
		public static final int KEEP_HEALTH = 6;
	}

	/** From guard/Guard.java. */
	public static final class Footing {
		private Footing() {
		}

		/** Blocks never stepped on or walked into: they trigger machines and traps or are farmland. */
		public static final Set<Block> NO_STEP = Set.of(
				Blocks.FARMLAND, Blocks.TRIPWIRE, Blocks.TRIPWIRE_HOOK,
				Blocks.SCULK_SENSOR, Blocks.CALIBRATED_SCULK_SENSOR, Blocks.SCULK_SHRIEKER,
				Blocks.REDSTONE_WIRE, Blocks.REPEATER, Blocks.COMPARATOR, Blocks.LEVER, Blocks.OBSERVER,
				Blocks.TURTLE_EGG, Blocks.SNIFFER_EGG, Blocks.NETHER_PORTAL, Blocks.END_PORTAL, Blocks.END_GATEWAY,
				Blocks.SCAFFOLDING, Blocks.TNT);

		/** Blocks that hurt or trap whoever stands in or on them. */
		public static final Set<Block> DANGEROUS = Set.of(
				Blocks.LAVA, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.MAGMA_BLOCK, Blocks.CACTUS,
				Blocks.SWEET_BERRY_BUSH, Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.WITHER_ROSE,
				Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, Blocks.POINTED_DRIPSTONE, Blocks.BUBBLE_COLUMN);
	}

	/** From game/MobDrops.java. */
	public static final class Mobs {
		private Mobs() {
		}

		/** Never hunted, whatever they drop: villagers and other mobs players care about, bosses. */
		public static final Set<EntityType<?>> PROTECTED = Set.of(
				EntityType.VILLAGER, EntityType.WANDERING_TRADER, EntityType.IRON_GOLEM, EntityType.SNOW_GOLEM,
				EntityType.ALLAY, EntityType.ENDER_DRAGON, EntityType.WITHER, EntityType.WARDEN,
				EntityType.ELDER_GUARDIAN, EntityType.PLAYER);
	}

	/** From path/BuildingBlocks.java. */
	public static final class Building {
		private Building() {
		}

		/** Picked up as they come, up to this many; never more. */
		public static final int MOST = 120;

		/** Fewer than this: the restock reflex tops up when there's ground to dig around (see BotPlayer#restock). */
		public static final int LOW = 32;

		/** What a restock tops up to. */
		public static final int TOP_UP = 64;
	}

	/** From path/Air.java. */
	public static final class Diving {
		private Diving() {
		}

		/**
		 * Health it may spend drowning to finish a dive (vanilla: 2 damage per second with no air
		 * left), never going below this. A player does the same: "one more block, then up".
		 */
		public static final float KEEP_HEALTH = 12;

		/** Kept in hand at a spot, of the way up from it: that and a quarter more (it's an estimate), and two seconds (see Air#reserve). */
		public static final double RESERVE_FACTOR = 1.25, RESERVE_TICKS = 40;

		/**
		 * Breath kept on top of that (see Air#reserve) when planning: room for moving a little slower than
		 * planned, so the bot doesn't reach the breathing layer's limit on a route it was given.
		 */
		public static final int PLAN_SLACK = 20;
	}

	/** From task/ComeTask.java. */
	public static final class Come {
		private Come() {
		}

		public static final double ARRIVE_DISTANCE = 3.0;
	}
}
