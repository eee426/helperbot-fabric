package com.vale.helperbot.bot;

import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;
import com.vale.helperbot.rules.GameFacts;

/**
 * Straight down into the cell the step ends in, the floor gone: by gravity, or through water at the speed it
 * swims (ice turns to water when broken), till it's down on that cell's floor, or in the water there if it's
 * too deep to stand in (standing it digs five times as fast as afloat). Nobody did
 * this: gravity took the bot down between one step and the next, and being where the step ended was taken for
 * having done it; with water on the way, short of that, it was off its route and planned the whole way again.
 */
final class FallStep implements Doer {
	static final FallStep INSTANCE = new FallStep();

	private FallStep() {
	}

	@Override
	public boolean tick(MovementController m, PathStep step, Doing d) {
		BotPlayer bot = m.bot;
		bot.setSprinting(false);
		if (m.body.isGrounded() && m.inHand.recentre(step)) {
			return false; // (off the middle, it's on the next column's edge yet)
		}
		if (m.body.isInWater()) {
			m.body.verticalVelocity = 0;
			m.body.moveDown(-GameFacts.SWIM_UP_SPEED);
		} else if (!m.body.isGrounded()) {
			m.body.drop();
		}
		boolean grounded = m.body.isGrounded();
		if (m.feet().equals(step.to()) && (grounded || m.body.isInWater() && !Air.standsIn(bot.level(), step.to()))) {
			return true;
		}
		if (grounded) {
			m.replan("该往下落，下面被挡住了");
		}
		return false;
	}
}
