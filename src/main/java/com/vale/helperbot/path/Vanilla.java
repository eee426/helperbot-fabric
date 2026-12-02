package com.vale.helperbot.path;

/**
 * The game's own numbers for how a player moves, falls, swims, breathes and tires, in one place: what
 * the moves plan with (path/moves), what the body does (bot/Body), what the estimates and the breath
 * rule charge (BlockMap, TravelEstimate, Air). Each says where in vanilla it comes from. What the bot
 * chooses for itself (how much it may fall at what health, what a block laid is worth, margins) is
 * not here but with what chooses it (Mode, LocalPathfinder, Air).
 */
public final class Vanilla {
	private Vanilla() {
	}

	// ---- On land

	/** Vanilla auto step-up height. */
	public static final double STEP_HEIGHT = 0.6;

	/** Highest ledge a standing jump clears. */
	public static final double JUMP_HEIGHT = 1.25;

	/** A player's height standing: the head's cell is the one over the feet's. */
	public static final double PLAYER_HEIGHT = 1.8;

	/** Ground speeds in blocks per tick, walking and sprinting. */
	public static final double WALK_SPEED = 0.2158;

	public static final double SPRINT_SPEED = 0.2806;

	/** Falling: this much speed gained a tick (blocks/tick²), then {@link #DRAG} of it kept (LivingEntity#travel). */
	public static final double GRAVITY = 0.08;

	public static final double DRAG = 0.98;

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

	// ---- Breath

	/** Vanilla air supply. */
	public static final int MAX_AIR = 300;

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

	/** Falls up to this many blocks onto something hard do no damage; each block more takes a point of health. */
	public static final int SAFE_FALL = 3;

	/** Right-clicking (laying a block, using an item) can be repeated every this many ticks. */
	public static final int USE_INTERVAL = 4;

	/** Ticks to fall {@code blocks} under {@link #GRAVITY} (air drag left out: it only makes a fall slower). */
	public static double fallTicks(double blocks) {
		return Math.sqrt(2 * blocks / GRAVITY);
	}
}
