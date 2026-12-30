package com.vale.helperbot.bot;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;

/**
 * Jump and put a block under ourselves, like a player towering up: a full vanilla jump (peak
 * about 1.25 blocks), the block placed once the feet are clearly above the cell, then land on
 * it. Placing at exactly one block up could leave the hitbox overlapping the cell by a rounding
 * error, which vanilla rejects; that used to loop forever (jump, fail, fall, re-plan, jump...).
 */
final class PillarStep implements Doer {
	static final PillarStep INSTANCE = new PillarStep();

	private PillarStep() {
	}

	@Override
	public boolean needsHands(MovementController m) {
		return !m.inHand.placed;
	}

	@Override
	public boolean tick(MovementController m, PathStep step, Doing d) {
		if (!m.inHand.placed && m.body.isGrounded() && m.inHand.recentre(step)) {
			return false;
		}
		double ty = d.at().getY() + 1;
		BotPlayer bot = m.bot;
		if (!m.inHand.placed) {
			if (m.body.verticalVelocity <= 0 && m.body.isSupported()) {
				if (++m.inHand.pillarJumps > Budgets.Movement.MAX_PILLAR_JUMPS) {
					m.replan("垫柱子连跳 3 次都没放上");
					return false;
				}
				m.body.verticalVelocity = GameFacts.JUMP_VELOCITY;
				bot.causeFoodExhaustion(GameFacts.JUMP_EXHAUSTION);
			}
			if (m.body.verticalVelocity > 0) {
				if (!m.body.tryMove(0, m.body.verticalVelocity, 0)) {
					// Bumped our head on something the plan thought was open: remember it.
					m.headway.learnObstacle(bot.getBoundingBox().move(0, m.body.verticalVelocity, 0));
					m.replan("垫柱子时头顶被挡住");
					return false;
				} else {
					m.body.verticalVelocity = GameFacts.inAir(m.body.verticalVelocity);
				}
			} else {
				m.fall();
			}
			if (bot.getY() >= d.at().getY() + 1 + StepInHand.PILLAR_CLEARANCE) {
				com.vale.helperbot.guard.Placement.Refusal refused = m.hands.placeBlock(d.at());
				if (refused != null) {
					m.replan("垫柱子放方块失败：" + refused.why);
					return false;
				}
				m.inHand.placed = true;
			}
			return false;
		}
		// Block is in: finish the jump arc and land on it.
		if (m.body.verticalVelocity > 0) {
			m.body.tryMove(0, m.body.verticalVelocity, 0);
			m.body.verticalVelocity = GameFacts.inAir(m.body.verticalVelocity);
		} else if (bot.getY() > ty + Body.EPS) {
			m.body.verticalVelocity = GameFacts.inAir(m.body.verticalVelocity);
			if (!m.body.moveDown(Math.max(m.body.verticalVelocity, ty - bot.getY()))) {
				m.body.verticalVelocity = 0;
			}
		}
		if (Math.abs(bot.getY() - ty) < 1e-3 && m.body.isGrounded()) {
			m.inHand.pillarJumps = 0;
			return true;
		}
		return false;
	}
}
