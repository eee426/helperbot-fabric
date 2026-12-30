package com.vale.helperbot.bot;

import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * The body steered a tick at a time, by a fight that has borrowed the movement or looks in on it between two ticks of its way (see Fight,
 * Footwork): how it can go here and now, where going on as it was would have it each tick, how far it still has to go, and a tick of a step.
 * It has nothing of its own to remember: what it's at and whom it was taken from are the movement's.
 */
final class Steering {
	private final MovementController m;
	private final BotPlayer bot;
	private final Body body;

	Steering(MovementController m) {
		this.m = m;
		this.bot = m.bot;
		this.body = m.body;
	}

	/** On its feet on dry ground, or in a jump of the fight's own over it (one of the way's is left to finish). */
	boolean onFoot(Threats threats) {
		return (body.isGrounded() || m.holder() == BotPlayer.Layer.COMBAT && !m.inHand.underWay()) && !body.isInWater() && !body.inLava() && bot.getPose() == net.minecraft.world.entity.Pose.STANDING
				&& threats.ground().known();
	}

	/** How it can be steered here and now (see {@link #step}); null: not at all, falling, or in lava. */
	Footwork.Legs legs(Threats threats) {
		return body.isInWater() && !body.inLava() ? Footwork.swimming(bot, m.go.mode.runs(bot)) : onFoot(threats) ? Footwork.walking(bot, threats.ground(), fullSpeed(), rising()) : null;
	}

	/** Its speed up, in the air. */
	double rising() {
		return body.verticalVelocity;
	}

	boolean falling() {
		return !body.isSupported();
	}

	/** Blocks a tick, going as fast as it may. */
	double fullSpeed() {
		return m.go.mode.runs(bot) ? GameFacts.SPRINT_SPEED : GameFacts.WALK_SPEED;
	}

	/** Nothing in its hands that would be spoilt by a blow in between: no digging, no meal, no jump with a block to lay. */
	boolean handsFree() {
		return m.hands.breaking() == null && !bot.isUsingItem() && !(m.inHand.underWay() && m.inHand.doing() != null && m.inHand.doing().kind() == Doing.Kind.PILLAR);
	}

	/** Where it will be after each of the next ticks, as things are: along its way as far as that's only going, up to the next thing to dig, lay or wait for; or right here. */
	Footwork.Way ahead() {
		return ahead(m.go, null);
	}

	/** The same if it went on now with what it was taken from (see {@link MovementController#borrow}): back to where that can be gone on with, and on. */
	Footwork.Way back() {
		return ahead(m.lent().was(), m.lent().at());
	}

	/** Blocks it still has to go: along its way as far as that's only going, from wherever it is now, the way back onto it with it; or back to where it stood. */
	double toGo() {
		return (m.holder() == BotPlayer.Layer.COMBAT ? onto(m.lent().was(), m.lent().at()) : onto(m.go, null)).blocks();
	}

	/** Where it goes on with a way soonest, from which step, up to which, and how far that is from here to the end of it; or just back {@code to} where it stood (null: it's to stay here). */
	private record Onto(Route route, BlockPos to, int step, int last, double blocks) {
	}

	private Onto onto(Going of, BlockPos home) {
		double x = bot.getX(), y = bot.getY(), z = bot.getZ(), speed = goes(), up = rises();
		boolean wet = body.isInWater();
		Route route = of.status == MovementController.Status.MOVING && of.search == null && of.question == null && !of.wantsBlocks && !of.replanRequested ? of.route : null;
		if (route == null) {
			return new Onto(null, home, 0, 0, home == null ? 0 : Vec3.atBottomCenterOf(home).distanceTo(bot.position()));
		}
		java.util.Map<BlockPos, Integer> joins = route.joins(bot.level());
		int last = joins.values().stream().mapToInt(i -> i).max().orElse(0), step = last;
		BlockPos to = null;
		double soonest = Double.MAX_VALUE;
		for (java.util.Map.Entry<BlockPos, Integer> join : joins.entrySet()) {
			double off = Math.hypot(join.getKey().getX() + 0.5 - x, join.getKey().getZ() + 0.5 - z) / speed, high = Math.abs(join.getKey().getY() - y);
			if (!wet && high > GameFacts.JUMP_HEIGHT) {
				continue; // (further down the shaft it's in, say: not to be walked to)
			}
			double ticks = Math.max(off, wet ? high / up : 0) + route.ticks(join.getValue(), last);
			if (ticks < soonest) {
				soonest = ticks;
				to = join.getKey();
				step = join.getValue();
			}
		}
		return new Onto(route, to, step, last, soonest * speed);
	}

	/** Blocks a tick, as it goes now. */
	private double goes() {
		return body.isInWater() ? swimsFast() ? GameFacts.SPRINT_SWIM_SPEED : GameFacts.SWIM_SPEED : bot.isUsingItem() ? fullSpeed() * GameFacts.USING_SLOWS : fullSpeed();
	}

	/** Blocks a tick up or down, in water. */
	private double rises() {
		return swimsFast() ? GameFacts.SPRINT_SWIM_UP_SPEED : GameFacts.SWIM_UP_SPEED;
	}

	private boolean swimsFast() {
		return body.isInWater() && m.go.mode.runs(bot) && Air.submerged(bot.level(), m.feet());
	}

	private Footwork.Way ahead(Going of, BlockPos home) {
		Footwork.Way way = new Footwork.Way();
		double x = bot.getX(), y = bot.getY(), z = bot.getZ(), speed = goes(), up = rises();
		boolean wet = body.isInWater();
		Onto onto = onto(of, home);
		BlockPos to = onto.to();
		int step = onto.step();
		for (int t = 0; t < way.x.length; t++) {
			for (double left = 1; to != null && left > Body.EPS; ) {
				double dx = to.getX() + 0.5 - x, dz = to.getZ() + 0.5 - z, dy = wet ? Foothold.swimHeight(bot.level(), to) - y : 0;
				double takes = Math.max(Math.hypot(dx, dz) / speed, Math.abs(dy) / up), part = takes <= left ? 1 : left / takes;
				x += dx * part;
				z += dz * part;
				y = wet ? y + dy * part : Math.hypot(dx, dz) * (1 - part) < 0.5 ? to.getY() : y;
				left -= takes;
				if (part == 1) {
					to = step < onto.last() ? onto.route().steps.get(step++).to() : null;
				}
			}
			way.x[t] = x;
			way.y[t] = y;
			way.z[t] = z;
		}
		return way;
	}

	/** Where what it was taken from can be gone on with (see {@link MovementController#giveBack}): on its route, or where it stood. */
	boolean isBack() {
		Going was = m.lent().was();
		if (was.status == MovementController.Status.MOVING && was.search == null) {
			return was.route == null || was.replanRequested || was.route.joins(bot.level()).containsKey(m.feet());
		}
		return was.status == MovementController.Status.FAILED || m.feet().equals(m.lent().at()) && !body.offCentre(m.feet());
	}

	/** A tick by that step, on foot or swimming, whatever it was at. False: something's in the way. */
	boolean step(Footwork.Step step) {
		if (bot.isUsingItem()) {
			bot.stopUsingItem();
		}
		boolean went = body.isInWater() ? body.swim(step.dx(), step.dy(), step.dz(), m.go.mode.runs(bot) && Air.submerged(bot.level(), m.feet()))
				: body.walk(step, m.go.mode.runs(bot));
		body.trackFallDamage();
		bot.setOnGround(body.isGrounded());
		return went;
	}
}
