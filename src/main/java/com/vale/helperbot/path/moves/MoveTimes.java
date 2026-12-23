package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.GameFacts;

/**
 * How long the body takes over what isn't only going across: up a block, off an edge, straight down, a block
 * laid. In whole ticks, as it's carried out (see bot/WalkStep, FallStep, PillarStep), worked out once as the game starts
 * from the one rule of a jump and a fall (GameFacts#inAir), and in one place: planned and estimated from here.
 * They were guesses, 4 ticks for a jump on top of the way across and 6 for a block laid, and what it digs or
 * builds went for up to twice what it takes (docs/data/rework-step0-2026-12-21.txt). What's here is the body's
 * doings told again, not the doing itself: change that and a scene says so (MT1, each step against its plan).
 *
 * <p>Going across is 1 / speed: what a step ends short of a tick goes into the next (see bot/WalkStep). What's
 * here starts and ends with a tick.
 */
public final class MoveTimes {
	private MoveTimes() {
	}

	/** Off a column's middle this far, the body (0.6 wide) is past its edge. */
	private static final double PAST_EDGE = 0.8;
	/** Further than anything falls. */
	private static final int DEEPEST = 512;

	/** How high a jump has got after so many ticks, till it stops rising. */
	private static final double[] RISEN = heights(GameFacts.JUMP_VELOCITY, false);
	/** How deep a fall has got after so many ticks. */
	private static final double[] FALLEN = heights(GameFacts.inAir(0), true);

	/** A block laid before setting off: the tick it's laid in. */
	public static final double LAY = 1;

	/** Up a block on one laid under it: the jump, and down onto it. */
	public static final double PILLAR = RISEN.length - 1 + landing(RISEN[RISEN.length - 1] - 1);

	private static double[] heights(double speed, boolean down) {
		it.unimi.dsi.fastutil.doubles.DoubleArrayList at = new it.unimi.dsi.fastutil.doubles.DoubleArrayList();
		double h = 0;
		at.add(h);
		while (down ? h < DEEPEST : speed > 0) {
			h += Math.abs(speed);
			at.add(h);
			speed = GameFacts.inAir(speed);
		}
		return at.toDoubleArray();
	}

	/** Ticks down {@code blocks} from the top of a jump: its last speed up is what's left of it (see PillarStep). */
	private static int landing(double blocks) {
		double speed = GameFacts.JUMP_VELOCITY;
		while (speed > 0) {
			speed = GameFacts.inAir(speed);
		}
		int ticks = 0;
		for (double h = 0; h < blocks - 1e-9; ticks++) {
			speed = GameFacts.inAir(speed);
			h -= speed;
		}
		return ticks;
	}

	private static int first(double[] heights, double blocks) {
		int t = 0;
		while (t < heights.length - 1 && heights[t] < blocks - 1e-9) {
			t++;
		}
		return t;
	}

	/** Jumping onto a ledge {@code height} up, on top of going across to it ({@code across} ticks): it's at the ledge's side till its feet are up. */
	public static double up(double height, double across) {
		return first(RISEN, height) - 1 + Math.ceil(across) - across;
	}

	/** Walking off an edge and down {@code blocks}, on top of going across ({@code across} ticks): it falls once it's past the edge. */
	public static double off(double blocks, double across) {
		return Math.max(Math.ceil(across), Math.ceil(PAST_EDGE * across) - 1 + first(FALLEN, blocks)) - across;
	}

	/** What a height {@code up} (down below 0) adds to going {@code across}: a jump, a fall off the edge; nothing for a half step. */
	public static double rise(double up, double across) {
		return up > GameFacts.STEP_HEIGHT ? up(up, across) : up < -GameFacts.STEP_HEIGHT ? off(-up, across) : 0;
	}

	/** Straight down {@code blocks} (its floor dug out): the fall. */
	public static double down(double blocks) {
		return first(FALLEN, blocks);
	}
}
