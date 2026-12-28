package com.vale.helperbot.path;

import com.vale.helperbot.rules.GameFacts;

/**
 * How much the bot will spend (health, terrain) to get there faster. All path costs are real
 * ticks, so the cheapest path is the fastest one; a mode only adds penalties on top and changes
 * which moves are allowed. It never makes anything look faster than it really is.
 */
public enum Mode {
	SAFE(3, false, 2.5, 2),
	NORMAL(5, true, 1.5, 1),
	AGGRESSIVE(12, true, 1.0, 1);

	/** Highest drop the bot will consider. Further limited by current health. */
	public final int maxDrop;
	public final boolean sprint;
	/**
	 * Multiplier on real mining time: 1.0 = pure time; above 1 adds reluctance to dig up terrain.
	 * Never below 1, or slow digging routes would look faster than they are.
	 */
	public final double digCostFactor;
	/** Blocks of clearance to keep from lava. */
	public final int lavaMargin;

	Mode(int maxDrop, boolean sprint, double digCostFactor, int lavaMargin) {
		this.maxDrop = maxDrop;
		this.sprint = sprint;
		this.digCostFactor = digCostFactor;
		this.lavaMargin = lavaMargin;
	}

	public static final Mode DEFAULT = AGGRESSIVE;


	/**
	 * The most it goes on the ground in this mode: for estimates, which may say less than a way takes, never
	 * more (hungry, it walks: see {@link #speed(double)}).
	 */
	public double speed() {
		return sprint ? GameFacts.SPRINT_SPEED : GameFacts.WALK_SPEED;
	}

	/**
	 * Ticks for {@code blocks} in a straight line at that: the way to a block, an item or a mob, where a task
	 * weighs them against each other (see task/MineCost, DropFetch, HuntTask). One reckoning for all three: with
	 * two, the one reckoned slower would lose to what's further off (HU8).
	 */
	public double ticks(double blocks) {
		return blocks / speed();
	}

	/** On the ground, with {@code sprintBlocks} of sprinting on its food (see Air#sprintBlocks, and {@link #runs}): as fast as it really goes. */
	public double speed(double sprintBlocks) {
		return sprint && sprintBlocks > 0 ? GameFacts.SPRINT_SPEED : GameFacts.WALK_SPEED;
	}

	/**
	 * May it sprint now: this mode sprints, more than {@link GameFacts#SPRINT_FOOD} food, not eating (vanilla).
	 * The one place the three are put together: walking, swimming and the plans all ask it (each used to put
	 * them together itself, some leaving one out).
	 */
	public boolean runs(net.minecraft.world.entity.player.Player p) {
		return sprint && p.getFoodData().getFoodLevel() > GameFacts.SPRINT_FOOD && !p.isUsingItem();
	}

	/**
	 * Drop limit for the current health: falls over {@link GameFacts#SAFE_FALL} blocks deal a point a block
	 * more, and the bot always keeps at least 6 health (3 hearts) after landing.
	 */
	public int maxDropFor(float health) {
		int safeExtra = Math.max(0, (int) Math.floor(health) - 6);
		return Math.min(maxDrop, GameFacts.SAFE_FALL + (this == SAFE ? 0 : safeExtra));
	}
}
