package com.vale.helperbot.bot;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

/**
 * Going there, on foot or swimming: where it's in water and so is where it goes, it swims, whichever it was
 * told (how fast is what the two differ in: only told to swim does it sprint). A pocket of air under the water
 * is left on foot, by a jump up into it.
 *
 * <p>Walk, step up, jump up, drop: one tick in three parts. Get up to the target floor (vanilla
 * step-up, half steps on stairs, or a jump arc), move across at walking/sprinting/swimming speed,
 * then come down onto the target floor under gravity.
 *
 * <p>What a step ends short of a tick goes into the next (see StepInHand#tickLeft), as far as it's only
 * going across: up by a jump and down by gravity are by whole ticks.
 */
final class WalkStep implements Doer {
	static final WalkStep INSTANCE = new WalkStep();

	private WalkStep() {
	}

	@Override
	public boolean sharesTick() {
		return true;
	}

	@Override
	public boolean tick(MovementController m, PathStep step, Doing d) {
		BotPlayer bot = m.bot;
		if (!m.inHand.setOff(step)) {
			return false;
		}
		double ty = m.inHand.stepFloor;
		double EPS = Body.EPS;
		BlockPos to = step.to();
		double tx = to.getX() + 0.5;
		double tz = to.getZ() + 0.5;
		if (m.body.isInWater() && BlockTable.water(bot.level(), to)) {
			return m.inHand.swimTowards(tx, ty, tz, d.kind() == Doing.Kind.SWIM);
		}
		boolean whole = m.inHand.tickLeft >= 1;
		if (!whole && m.inHand.fromMiddle) {
			return false; // (to jump, the next tick)
		}
		double yAtStart = bot.getY();
		boolean flies = false; // (rising or falling: that's by whole ticks, none of this one is left after it)

		// 1. Up: vanilla step-up for small rises, a real jump arc for bigger ones.
		double rise = ty - bot.getY();
		BlockPos from = step.from();
		boolean stair = com.vale.helperbot.path.moves.MoveRules.stairStep(bot.level(), to, to.getX() - from.getX(), to.getZ() - from.getZ());
		if (rise > EPS) {
			boolean grounded = m.body.isSupported();
			if (rise <= GameFacts.STEP_HEIGHT + EPS && grounded) {
				m.body.tryMove(0, rise, 0);
			} else if (stair && rise <= 1 + EPS && (grounded || m.body.verticalVelocity == 0)) {
				// Up a stair: half a block at a time, like a player walking up it (no jump: under
				// a low ceiling a jump bumps the head).
				m.body.tryMove(0, Math.min(rise, 0.5), 0);
			} else if (grounded || m.body.verticalVelocity > 0) {
				flies = true;
				if (grounded) {
					m.body.verticalVelocity = GameFacts.JUMP_VELOCITY;
					bot.causeFoodExhaustion(bot.isSprinting() ? GameFacts.SPRINT_JUMP_EXHAUSTION : GameFacts.JUMP_EXHAUSTION);
				}
				m.body.tryMove(0, Math.min(m.body.verticalVelocity, rise), 0);
				m.body.verticalVelocity = GameFacts.inAir(m.body.verticalVelocity);
			} else {
				// Jump peaked below the ledge: fall back down and jump again.
				flies = true;
				m.fall();
			}
		}

		// 2. Across, at vanilla walking/sprinting/swimming speed.
		double hx = tx - bot.getX(), hz = tz - bot.getZ();
		double horizontal = Math.sqrt(hx * hx + hz * hz);
		if (horizontal > EPS) {
			boolean swimming = m.body.isInWater();
			// Vanilla: no sprinting with 3 drumsticks (6 food) or less.
			// Vanilla: no sprinting while eating either, and eating slows you to a fifth.
			boolean eating = bot.isUsingItem();
			boolean sprint = !swimming && m.go.mode.runs(bot);
			bot.setSprinting(sprint);
			double speed = swimming ? GameFacts.SWIM_SPEED : sprint ? GameFacts.SPRINT_SPEED : GameFacts.WALK_SPEED;
			if (eating) {
				speed *= GameFacts.USING_SLOWS;
			}
			double s = Math.min(speed * m.inHand.tickLeft, horizontal);
			m.body.face(hx, hz);
			double mx = hx / horizontal * s, mz = hz / horizontal * s;
			// Like vanilla collision: if the full move is blocked, slide along whichever axis is free
			// (e.g. a block at head height brushing the side of the body when off-centre).
			if (m.body.slide(mx, mz)) {
				bot.causeFoodExhaustion((float) (s * (swimming ? GameFacts.SWIM_EXHAUSTION_PER_BLOCK : sprint ? GameFacts.SPRINT_EXHAUSTION_PER_BLOCK : 0)));
				m.inHand.blockedTicks = 0;
				m.inHand.tickLeft = s < horizontal ? 0 : m.inHand.tickLeft - s / speed;
			} else if (m.body.offCentre(step.from()) && m.body.recentre(step.from())) {
				// Still stuck while off the middle of the cell: the body pokes into the next column.
				// Step back to the middle, where the plan assumed it would be.
				m.inHand.blockedTicks = 0;
			} else if (Math.abs(bot.getY() - yAtStart) < EPS && ++m.inHand.blockedTicks >= Budgets.Movement.BLOCKED_LEARN_TICKS) {
				// Can't go sideways and not going up either: something the plan thought was open
				// is in the way. Remember what, and route around it.
				m.headway.learnObstacle(bot.getBoundingBox().move(mx, 0, mz));
				m.replan("前进方向被挡住");
				return false;
			}
		} else {
			bot.setSprinting(false);
		}

		// 3. Down: gravity (or sinking to the surface level in water), landing exactly on the floor.
		if (whole && bot.getY() > ty + EPS && rise <= EPS) {
			flies = true;
			m.body.verticalVelocity = Math.min(m.body.verticalVelocity, 0);
			m.body.verticalVelocity = GameFacts.inAir(m.body.verticalVelocity);
			double dy = Math.max(m.body.verticalVelocity, ty - bot.getY());
			if (!m.body.moveDown(dy)) {
				m.body.verticalVelocity = 0;
			}
		}

		if (flies) {
			m.inHand.tickLeft = 0;
		}
		return Math.abs(bot.getX() - tx) < 1e-3 && Math.abs(bot.getZ() - tz) < 1e-3 && Math.abs(bot.getY() - ty) < 1e-3;
	}
}
