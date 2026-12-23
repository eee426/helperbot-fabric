package com.vale.helperbot.bot;

import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;

/**
 * Does one kind of thing a step has in it (see path/Doing), a tick at a time: one for each kind, registered
 * in the movement controller (checked as the server starts: a kind with none stops it), which goes through a
 * step's doings in order. It does what it's told and no more: what comes before or after it isn't its to know,
 * nor to guess from the look of the step.
 */
interface Doer {
	/** It's done already, or needn't be: found at the start of a tick, which is then left for what's next. */
	default boolean already(MovementController m, Doing d) {
		return false;
	}

	/** One tick of it. True: that was the last. False too if it can't be done and a new plan is asked for. */
	boolean tick(MovementController m, PathStep step, Doing d);

	/** It has the body from its first tick to its last: no gravity but its own, and nothing else decided meanwhile. */
	default boolean moves() {
		return true;
	}

	/**
	 * It can begin with what the thing before it left of the tick (see MovementController#tickLeft): going on
	 * across, on foot or swimming. The rest take whole ticks: a jump, a fall, whatever the hands do.
	 */
	default boolean sharesTick() {
		return false;
	}

	/** It takes something in hand, which would end a meal: it waits till that's eaten. */
	default boolean needsHands(MovementController m) {
		return false;
	}
}
