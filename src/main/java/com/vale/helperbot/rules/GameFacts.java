package com.vale.helperbot.rules;

import java.util.List;

import java.util.Map;

import java.util.Set;


import net.minecraft.world.item.Item;

import net.minecraft.world.item.Items;

import net.minecraft.world.level.block.Block;

import net.minecraft.world.level.block.Blocks;

/**
 * The game's own numbers for how a player moves, falls, swims, breathes and tires, in one place: what
 * the moves plan with (path/moves), what the body does (bot/Body), what the estimates and the breath
 * rule charge (BlockMap, TravelEstimate, Air). Each says where in vanilla it comes from. What the bot
 * chooses for itself (how much it may fall at what health, what a block laid is worth, margins) is
 * not here but with what chooses it (Mode, LocalPathfinder, Air).
 */
public final class GameFacts {
	private GameFacts() {
	}

	// ---- On land

	/** Vanilla auto step-up height. */
	public static final double STEP_HEIGHT = 0.6;

	/** Highest ledge a standing jump clears. */
	public static final double JUMP_HEIGHT = 1.25;

	/** A player's height standing: the head's cell is the one over the feet's. */
	public static final double PLAYER_HEIGHT = 1.8;
	/** Its eyes, standing: a blow reaches so far from there. */
	public static final double EYE_HEIGHT = 1.62;
	/** And how far across, either way. */
	public static final double PLAYER_WIDTH = 0.6;

	/** Ground speeds in blocks per tick, walking and sprinting. */
	public static final double WALK_SPEED = 0.2158;

	public static final double SPRINT_SPEED = 0.2806;

	/** Using what it holds (eating), it goes at this much of its speed (LocalPlayer#modifyInput). */
	public static final double USING_SLOWS = 0.2;

	/** Falling: this much speed gained a tick (blocks/tick²), then {@link #DRAG} of it kept (LivingEntity#travel). */
	public static final double GRAVITY = 0.08;

	public static final double DRAG = 0.98;

	/** The speed up (down: below 0) a tick after {@code speed}, in the air: the one rule of a jump and a fall, for the body and the plans' times alike (see MoveTimes). */
	public static double inAir(double speed) {
		return (speed - GRAVITY) * DRAG;
	}

	/** Upward speed a jump starts with, blocks/tick (LivingEntity#getJumpPower). */
	public static final double JUMP_VELOCITY = 0.42;

	// ---- In water

	/**
	 * Swimming speeds, blocks/tick: what the bot really moves at (the movement controller) and what
	 * planning and the way-up estimate charge, from this one place. Across and up or down are two
	 * speeds; the planner once charged vertical swimming at the across speed, and a dive took half as
	 * long again as planned, and the bot turned back for air half way along a planned route.
	 * Across, not sprinting, as vanilla has it (LivingEntity#travelInWater): 0.02 x 0.98 a tick and
	 * 0.8 of the speed kept, 0.0196 / (1 - 0.8). It was 0.12, "roughly 0.1-0.15": faster than a player.
	 */
	public static final double SWIM_SPEED = 0.098;

	/**
	 * Up or down, not sprinting: swimming straight up for air, and the vertical part of any swim. As
	 * vanilla has it with the jump held (LivingEntity#jumpInLiquid, travelInWater,
	 * getFluidFallingAdjustedMovement): 0.04 up a tick, then 0.8 of the speed kept and gravity / 16
	 * (0.005) taken off, so (0.032 - 0.005) / (1 - 0.8) = 0.135 kept, 0.175 a tick moved. Faster than
	 * across without sprinting: the jump and the forward key push on their own, so up and across are
	 * timed apart (see swimTicks). It was 0.08, under half of it, and every way up looked long.
	 */
	public static final double SWIM_UP_SPEED = 0.175;

	/**
	 * Sprint-swimming (vanilla's swimming pose: sprinting with the head under water), blocks/tick
	 * across, as vanilla has it (LivingEntity#travelInWater): a push of 0.02 times the forward input
	 * (0.98, LocalPlayer#modifyInput) a tick, and 0.9 of the speed kept (sprinting; 0.8 without), so
	 * 0.0196 / (1 - 0.9) once it's up to speed. It was 0.17, "a touch under, to be safe": a player
	 * swims an eighth faster, and a squid it chased kept just out of reach for long.
	 */
	public static final double SPRINT_SWIM_SPEED = 0.196;

	/**
	 * Sprint-swimming up or down, blocks/tick: the swimming pose turns the speed up and down towards
	 * where it looks, 0.06 of the way a tick, and keeps 0.8 of it (Player#travel, then travelInWater):
	 * 0.8 * 0.06 / (1 - 0.8 * 0.94), looking straight up. A little slower than across.
	 */
	public static final double SPRINT_SWIM_UP_SPEED = 0.19;

	/**
	 * The fastest anything goes under water, blocks a tick, any way: sprint-swimming across is the fastest
	 * of the swims (walking on the bottom and sinking go at the swimming speeds, see MoveRules, WalkMove,
	 * DigDownMove). A time under water is at least so many blocks of way: what the way up to air (Escape)
	 * and the breath to the goal (BlockMap#offer) count by, so they can't say more than a route takes.
	 */
	public static final double UNDER_WATER_TOP_SPEED = Math.max(SPRINT_SWIM_SPEED, Math.max(SPRINT_SWIM_UP_SPEED, SWIM_UP_SPEED));

	/** Ticks water takes to run on a block, down or along (WaterFluid#getTickDelay). */
	public static final int WATER_FLOWS = 5;

	// ---- In lava

	/**
	 * In lava, blocks/tick across (LivingEntity#travelInLava): the same push as in water, 0.02 x 0.98 a tick, and {@link #LAVA_KEEPS}
	 * of the speed kept, 0.0196 / (1 - 0.5). A block takes 25 ticks: it hurts every ten.
	 */
	public static final double LAVA_SPEED = 0.0392;

	/** Up, the jump held (jumpInLiquid): 0.04 a tick, and what's kept of it goes with {@link #LAVA_PULL}, so no more than that. */
	public static final double LAVA_UP_SPEED = 0.04;

	/** Of its speed, what lava leaves a tick; then this much is taken off, up and down: gravity / 4. */
	public static final double LAVA_KEEPS = 0.5, LAVA_PULL = GRAVITY / 4;

	/** Against a shore it could stand on if it were {@link #OUT_REACH} higher, it's thrown up at this speed (LivingEntity#jumpOutOfFluid). */
	public static final double OUT_SPEED = 0.3, OUT_REACH = 0.6;

	/** Digging not standing on anything goes this much slower (Player#getDestroySpeed). */
	public static final double DIGS_SLOWER_AFLOAT = 5;

	// ---- Breath

	/** Vanilla air supply. */
	public static final int MAX_AIR = 300;

	/** A player's full health (Attributes.MAX_HEALTH as players have it). */
	public static final int MAX_HEALTH = 20;

	/** Vanilla: air comes back 4 points a tick with the head out of the water. */
	public static final int AIR_REFILL = 4;

	public static final int DROWN_TICKS_PER_HIT = 20;

	public static final float DROWN_DAMAGE_PER_HIT = 2;

	// ---- Food

	/** Vanilla: no sprinting at this much food or less. */
	public static final int SPRINT_FOOD = 6;

	/** Swimming costs this much exhaustion a block, and {@link #EXHAUSTION_PER_POINT} cost a point of saturation, then of food. */
	public static final double SWIM_EXHAUSTION_PER_BLOCK = 0.01;

	public static final double EXHAUSTION_PER_POINT = 4;

	/** Exhaustion of a block sprinted on land (walking costs none). */
	public static final double SPRINT_EXHAUSTION_PER_BLOCK = 0.1;

	/** Exhaustion of a jump, and of one sprinting. */
	public static final float JUMP_EXHAUSTION = 0.05f, SPRINT_JUMP_EXHAUSTION = 0.2f;

	/** Falls up to this many blocks onto something hard do no damage; each block more takes a point of health. */
	public static final int SAFE_FALL = 3;

	/** Ticks a dropped item lies before it can be picked up, from a block or a mob (ItemEntity#setDefaultPickUpDelay). */
	public static final int PICKUP_DELAY = 10;

	/** No fall of {@code blocks} takes less than about this ({@link #GRAVITY} alone, the drag and the whole ticks left out): for estimates. What one takes is MoveTimes'. */
	public static double fallTicks(double blocks) {
		return Math.sqrt(2 * blocks / GRAVITY);
	}

	// ---- Fighting

	/** Charged over this much, a blow has all its strength, and its extras (Player#attack). */
	public static final float FULL_CHARGE = 0.9f;

	/** Hurt, a mob (or a player) is safe for 20 ticks (Entity#invulnerableTime), and with more than this many left shrugs off anything no stronger than what hurt it (LivingEntity#hurtServer). */
	public static final int SHRUGS_OFF_OVER = 10;

	// ---- Lists and values read off the game

	/** Badlands bands: the terracotta colours the game's banded rule lays down (a rule made in code, not data). */
	public static final List<Block> BADLANDS_BANDS = List.of(Blocks.TERRACOTTA, Blocks.WHITE_TERRACOTTA, Blocks.ORANGE_TERRACOTTA,
			Blocks.YELLOW_TERRACOTTA, Blocks.BROWN_TERRACOTTA, Blocks.RED_TERRACOTTA, Blocks.LIGHT_GRAY_TERRACOTTA);

	/** Foods with nasty side effects the bot won't eat. */
	public static final Set<Item> BAD_FOOD = Set.of(Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.POISONOUS_POTATO,
			Items.PUFFERFISH, Items.CHORUS_FRUIT, Items.SUSPICIOUS_STEW, Items.CHICKEN);

	/** A day and a night, ticks. */
	public static final long DAY_TICKS = 24_000;

	/** Monsters spawn in the open from about this time of day to about the next. */
	public static final int DARK_FROM = 13_000, DARK_TO = 23_000;

	/** Fuels to make if there's none: burn time is read from the game, these are just the candidates. */
	public static final List<Item> FUEL_CANDIDATES = List.of(Items.COAL, Items.CHARCOAL, Items.OAK_LOG,
			Items.SPRUCE_LOG, Items.BIRCH_LOG, Items.OAK_PLANKS);

	/** Water freezes, and snow settles, below this temperature (vanilla). */
	public static final float FREEZING = 0.15f;

	/**
	 * Keys whose blocks are conditions, not what's put down. ("blocks" isn't one: as a condition it
	 * only names blocks, never states, so it adds nothing; and it's where a geode keeps its layers.)
	 */
	public static final Set<String> CONDITIONS = Set.of("target", "predicate", "valid_blocks", "can_place_on", "can_be_placed_on",
			"replaceable", "match", "can_place_below", "cannot_replace", "allowed_blocks", "placed_on", "rule_test",
			"location_predicate", "input_predicate", "position_predicate", "target_state");

	/** Creative / operator-only items, and blocks that only exist via commands or world-gen-free sources. */
	public static final Set<Item> CREATIVE_ONLY = Set.of(
			Items.COMMAND_BLOCK, Items.CHAIN_COMMAND_BLOCK, Items.REPEATING_COMMAND_BLOCK, Items.COMMAND_BLOCK_MINECART,
			Items.STRUCTURE_BLOCK, Items.STRUCTURE_VOID, Items.JIGSAW, Items.BARRIER, Items.LIGHT,
			Items.DEBUG_STICK, Items.KNOWLEDGE_BOOK, Items.TEST_BLOCK, Items.TEST_INSTANCE_BLOCK,
			Items.PETRIFIED_OAK_SLAB, Items.PLAYER_HEAD,
			Items.BEDROCK, Items.END_PORTAL_FRAME, Items.REINFORCED_DEEPSLATE, Items.BUDDING_AMETHYST,
			Items.FROGSPAWN, Items.SPAWNER, Items.TRIAL_SPAWNER, Items.VAULT);

	/**
	 * What the Nether fortress is built of. It's put together by code (NetherFortressPieces), with
	 * no template to read, so this is written out: every block its pieces place, as read from the
	 * 1.21.11 code (javap: nether bricks, fences and stairs everywhere; soul sand and nether wart in
	 * the stalk room; lava in the entrance's well; a spawner, which can't be had). Chests come from
	 * the shared piece code and aren't counted. The one structure written out by hand: it's where
	 * nether wart comes from, and with nothing known of it the bastion (one layout in four) was all
	 * there was.
	 */
	public static final Set<Block> FORTRESS_BLOCKS = Set.of(
			net.minecraft.world.level.block.Blocks.NETHER_BRICKS, net.minecraft.world.level.block.Blocks.NETHER_BRICK_FENCE,
			net.minecraft.world.level.block.Blocks.NETHER_BRICK_STAIRS, net.minecraft.world.level.block.Blocks.SOUL_SAND,
			net.minecraft.world.level.block.Blocks.NETHER_WART, net.minecraft.world.level.block.Blocks.LAVA);

	/**
	 * The same, piece by piece (the pieces' classes, as read from the code): every piece is nether
	 * bricks and fences, and these add the rest. For the odds (see StructureOdds): which pieces a
	 * fortress gets is the game's to draw.
	 */
	public static final Map<String, Set<Block>> FORTRESS_PIECES = Map.of(
			"CastleCorridorStairsPiece", Set.of(net.minecraft.world.level.block.Blocks.NETHER_BRICK_STAIRS),
			"CastleEntrance", Set.of(net.minecraft.world.level.block.Blocks.LAVA),
			"CastleStalkRoom", Set.of(net.minecraft.world.level.block.Blocks.NETHER_BRICK_STAIRS,
					net.minecraft.world.level.block.Blocks.SOUL_SAND, net.minecraft.world.level.block.Blocks.NETHER_WART));
}
