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


	/** Ground speed used for planning (the bot drops to walking when it's too hungry to sprint). */
	public double speed() {
		return sprint ? GameFacts.SPRINT_SPEED : GameFacts.WALK_SPEED;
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
