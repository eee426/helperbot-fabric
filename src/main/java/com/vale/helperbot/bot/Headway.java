package com.vale.helperbot.bot;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;
import com.vale.helperbot.path.TravelEstimate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Is it getting there? Looked at every tick on its way: no nearer to the target for long, standing still, a step that takes too long or
 * goes wrong again and again, the next few steps not as they were; and what it bumps into that the plan didn't know of. It says so
 * and has the way planned again, wider, or round what was in the way, or ends the trip. How the search looks is RouteSearch's.
 */
final class Headway {
	private final MovementController m;
	private final BotPlayer bot;
	private final Body body;

	private Vec3 lastPosition = Vec3.ZERO;
	private int frozenTicks;
	/** Ticks spent on the current step. */
	private int stepTicks;

	Headway(MovementController m) {
		this.m = m;
		this.bot = m.bot;
		this.body = m.body;
	}

	/** Off on another trip. */
	void newTrip() {
		frozenTicks = 0;
	}

	/** At another step, or at this one from its start. */
	void newStep() {
		stepTicks = 0;
	}

	void checkProgress() {
		// (A way that's known may lead off from the target for a while: to the shore, say.)
		if (m.go.target == null || m.go.status != MovementController.Status.MOVING || m.hands.breaking() != null || m.go.route != null && m.go.route.zone || m.go.locked) {
			return;
		}
		BlockPos here = bot.blockPosition();
		double distance = remaining(here);
		boolean nearest = distance < m.go.trip.bestDistance - 0.5;
		// Somewhere it hasn't been, it isn't going round and round: the way may lead off from the target for long
		// (LP10, ended half way along the only one there was). Of six trips this ended in the soaks, four were on their way.
		if (!m.onErrand() && m.go.trip.comeSomewhereNew(here, nearest)) {
			m.go.trip.ticksWithoutProgress = 0;
		}
		if (nearest) {
			m.go.trip.bestDistance = distance;
			m.go.trip.ticksWithoutProgress = 0;
			m.go.trip.recoveries = 0;
			if (m.go.trip.minLevel > 0 && distance < m.go.trip.escalatedAtDistance - 16) {
				m.go.trip.minLevel = 0; // well past the obstacle: back to cheap small searches
			}
		} else if (++m.go.trip.ticksWithoutProgress > Budgets.Watchdog.NO_PROGRESS_TICKS + (m.go.route == null ? 0 : m.go.route.planned)) {
			if (m.go.trip.minLevel < m.go.levels.length - 1) {
				// Probably circling in a dead end the small window can't see out of: think bigger.
				m.go.trip.minLevel++;
				m.go.trip.escalatedAtDistance = distance;
				m.go.trip.ticksWithoutProgress = 0;
				m.replan("太久没靠近目标，扩大搜索范围");
			} else {
				m.fail(MovementController.Why.MISHAP, "用最大搜索范围也没能靠近目标，可能在原地绕圈");
			}
		}
	}

	private TravelEstimate travel;
	private BlockPos travelTarget;
	private boolean travelHorizontal;

	/**
	 * How far it still is, in blocks of running, by the estimate the searches start from at their
	 * window's edge (see {@link TravelEstimate}): climbing out of a mine on a long trip counts as
	 * getting closer. By straight-line distance it didn't, and a long climb looked like being stuck.
	 * One per target; it reads the blocks over the bot (loaded, cheap), and world generation only
	 * for columns far off that aren't loaded, kept for everyone (see Worlds#generated).
	 */
	double remaining(BlockPos here) {
		if (travel == null || !m.go.target.equals(travelTarget) || m.go.horizontalOnly != travelHorizontal) {
			travel = new TravelEstimate(bot.level(), bot.getInventory(), m.go.mode, m.go.target, m.go.horizontalOnly);
			travelTarget = m.go.target;
			travelHorizontal = m.go.horizontalOnly;
		}
		return travel.ticks(here) * m.go.mode.speed();
	}

	/** If the bot hasn't moved at all (and isn't mining), drop to the ground and plan again. */
	void watchdog() {
		Vec3 now = bot.position();
		// Waiting at the end of a stretch for the next, planned while it walked: that's thinking, as
		// for any other search (which never gets here). Taken for stuck, the half-done next stretch
		// was thrown away after 2 seconds and planned again from nothing, and it stood there longer:
		// in a real world, at the end of every stretch of a long trip (each search costs seconds there).
		// Same for a breath the plan stops for (Doing.Kind.BREATHE): still on purpose, till the air is
		// full, up to 75 ticks from empty; a wait that never ends is still caught by its own time
		// (stepTimedOut). Taken for stuck, it planned again half way through the breath.
		boolean breathing = m.doing() != null && m.doing().kind() == Doing.Kind.BREATHE;
		if (m.hands.breaking() != null || now.distanceToSqr(lastPosition) > 1e-6 || m.routes.waitingForLookahead() || breathing) {
			lastPosition = now;
			frozenTicks = 0;
			return;
		}
		if (++frozenTicks < Budgets.Watchdog.FROZEN_TICKS) {
			return;
		}
		frozenTicks = 0;
		if (++m.go.trip.recoveries > Budgets.Watchdog.MAX_RECOVERIES) {
			m.fail(MovementController.Why.MISHAP, "在 " + m.feet().toShortString() + " 卡住，动不了");
			return;
		}
		m.replan("原地 2 秒没动，自我恢复（" + frozenAt(now) + "）");
		body.settleToGround();
	}

	/** What it was at when it stood still (for the log: which step, where, on what). */
	private String frozenAt(Vec3 now) {
		StringBuilder s = new StringBuilder();
		if (m.go.route != null && !m.go.route.over()) {
			PathStep st = m.go.route.step();
			s.append("第 ").append(m.go.route.index + 1).append('/').append(m.go.route.steps.size()).append(" 步 ").append(st.name())
					.append(' ').append(st.from().toShortString()).append(" → ").append(st.to().toShortString());
			if (m.doing() != null && m.doings.size() > 1) {
				s.append("，做到第 ").append(m.now + 1).append('/').append(m.doings.size()).append(" 件：").append(m.doing().kind()).append(' ').append(m.doing().at().toShortString());
			}
		} else {
			s.append("没有路线");
		}
		BlockPos feet = BlockPos.containing(now);
		s.append(String.format(java.util.Locale.ROOT, "；在 %.2f, %.2f, %.2f", now.x, now.y, now.z))
				.append("，脚 ").append(bot.level().getBlockState(feet).getBlock().getName().getString())
				.append("，脚下 ").append(bot.level().getBlockState(feet.below()).getBlock().getName().getString())
				.append(body.isGrounded() ? "，着地" : "，没着地").append(body.isInWater() ? "，在水里" : "")
				.append(bot.isUsingItem() ? "，在用手里的东西" : "").append(m.go.status == MovementController.Status.MOVING ? "" : "，状态 " + m.go.status);
		return s.toString();
	}

	/**
	 * Whatever the reason a step is stuck (and there are endless ones), it shows as taking far
	 * longer than planned: give up on it, keep away from where it was going for a while, plan
	 * again. A catch-all next to the specific checks (blocked, frozen, fell off the path).
	 */
	boolean stepTimedOut(PathStep step) {
		if (bot.isUsingItem()) {
			return false; // waiting for the hands (see MovementController#executeStep), not stuck
		}
		double expected = m.go.route.ticks.get(m.go.route.index);
		if (++stepTicks <= expected + Budgets.Watchdog.STEP_TIMEOUT_EXTRA) {
			return false;
		}
		giveUpOn(step);
		m.replan("这一步比预计慢太多（预计 " + (int) expected + " 刻，已用 " + stepTicks + " 刻），换条路");
		return true;
	}

	/**
	 * Check the next few steps against the world as it is now: sand fell in, water flowed in,
	 * someone built or dug there. Plan again right away instead of walking up to it first. Only up
	 * to the first step that changes the world itself: the ones after it count on that change.
	 */
	boolean aheadChanged() {
		Route route = m.go.route;
		if (bot.tickCount % Budgets.Movement.VERIFY_INTERVAL != 0) {
			return false;
		}
		ServerLevel level = bot.level();
		if (route.step().changesWorld()) {
			return false;
		}
		for (int i = route.index + 1; i < Math.min(route.steps.size(), route.index + 1 + Budgets.Movement.VERIFY_AHEAD); i++) {
			PathStep s = route.steps.get(i);
			if (s.changesWorld()) {
				for (BlockPos b : s.toBreak()) {
					BlockState state = level.getBlockState(b);
					if (!Foothold.isPassable(level, b) && !Foothold.isOpenWater(level, b)
							&& !Guard.canBreak(level, b, state)) {
						m.replan("前方第 " + (i - route.index) + " 步要挖的方块现在不能挖了");
						return true;
					}
				}
				return false;
			}
			if (Double.isNaN(Foothold.footing(level, s.to()))) {
				m.replan("前方第 " + (i - route.index) + " 步走不通了（那里变了）");
				return true;
			}
		}
		return false;
	}

	/**
	 * This step went wrong. Whatever the reason, the same step from the same place going wrong again and again
	 * (e.g. in a waterfall: plan one step up, it fails, plan the same step...) means the plan's
	 * picture of it is wrong: keep out of where it leads for a while, so the next plan
	 * finds another way. True: that's now. (Null, past the last one: nothing to go wrong.)
	 */
	boolean wentWrong(PathStep step) {
		if (step == null) {
			return false;
		}
		Memory.Timed timed = bot.memory().timed;
		if (step.sameAs(timed.failedStep) && bot.tickCount - timed.failedStepTick <= Budgets.Watchdog.SAME_STEP_WINDOW) {
			timed.failedStepCount++;
		} else {
			timed.failedStep = step;
			timed.failedStepCount = 1;
		}
		timed.failedStepTick = bot.tickCount;
		if (timed.failedStepCount < Budgets.Watchdog.SAME_STEP_FAILURES) {
			return false;
		}
		giveUpOn(step);
		bot.log("同一步（" + step.from().toShortString() + " → " + step.to().toShortString() + "）连续失败 "
				+ timed.failedStepCount + " 次，暂时当它走不通");
		timed.failedStep = null;
		timed.failedStepCount = 0;
		return true;
	}

	/** Where this step was going is kept out of for a while, by every kind of move. */
	private void giveUpOn(PathStep step) {
		int until = bot.tickCount + Budgets.Movement.AVOID_TICKS;
		com.vale.helperbot.trace.Trace.remember(bot, "timed.givenUpUntil", step.name(), step.to(), "the same step failed again and again, until tick " + until);
		bot.memory().timed.avoidUntil.put(step.to().asLong(), until);
		bot.memory().timed.givenUpUntil.put(step.to().asLong(), until);
	}

	/**
	 * Whatever blocked {@code attempted} (a fence sticking up from below, an odd-shaped block, a
	 * minecart...): mark the cells it occupies inside the attempted box as walls for a while. This
	 * covers any mismatch between the planner's model and real collisions, without special cases.
	 */
	void learnObstacle(AABB attempted) {
		int until = bot.tickCount + Budgets.Movement.AVOID_TICKS;
		java.util.Set<BlockPos> cells = new java.util.HashSet<>();
		for (net.minecraft.world.phys.shapes.VoxelShape shape : bot.level().getCollisions(bot, attempted)) {
			for (AABB part : shape.toAabbs()) {
				if (!part.intersects(attempted)) {
					continue;
				}
				AABB overlap = part.intersect(attempted);
				for (BlockPos p : BlockPos.betweenClosed(
						(int) Math.floor(overlap.minX), (int) Math.floor(overlap.minY), (int) Math.floor(overlap.minZ),
						(int) Math.floor(overlap.maxX - 1e-7), (int) Math.floor(overlap.maxY - 1e-7), (int) Math.floor(overlap.maxZ - 1e-7))) {
					cells.add(p.immutable());
				}
			}
		}
		for (BlockPos p : cells) {
			com.vale.helperbot.trace.Trace.remember(bot, "timed.avoidUntil", "obstacle", p, "blocked the body, until tick " + until);
			bot.memory().timed.avoidUntil.put(p.asLong(), until);
		}
		bot.log("被挡住，记下 " + cells.size() + " 格暂时绕开：" + cells.stream().map(BlockPos::toShortString).limit(4).toList());
	}
}
