package com.vale.helperbot.bot;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.guard.Placement;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.entity.item.FallingBlockEntity;

import java.util.List;

/**
 * The step in hand, from its first tick to its last: the things it has in it one after another (see path/Doing), each by who does that kind
 * (see Doer), and how much of a tick is left for the next. Once it's done, what it took is held against the plan, for the record, and the
 * route is on its next step. Which route, and whether to go on with it, is the movement's; whether a step takes too long or goes wrong
 * again and again, Headway's.
 */
public final class StepInHand {
	/** For the test scenes: told of every step as it's done, the ticks planned and taken, and what each thing in it took (see PathStep#doings). */
	public static StepTap stepTap;

	public interface StepTap {
		void done(PathStep step, double planned, int took, int[] each);
	}

	/** Place the pillar block only once the feet are this far above the cell (see PillarStep). */
	static final double PILLAR_CLEARANCE = 0.05;

	private final MovementController m;
	private final BotPlayer bot;
	private final Body body;

	/** What the step in hand has in it, in order (see path/Doing); null: not looked at yet. */
	private List<Doing> doings;
	/** Which of them it's at. */
	private int now;
	/** How long each took so far, and when the one it's at began. */
	private int[] took;
	private int nowBegan;
	/** It's going there: the body is its (see Doer#moves), till it's done. */
	private boolean underWay;
	/** Of the one it's at: the feet's height where it ends (NaN: not set off yet), whether it must rise from the middle of its cell and is there, whether its block is laid (a pillar's, mid-jump). */
	double stepFloor = Double.NaN;
	boolean fromMiddle;
	private boolean centered;
	boolean placed;
	int pillarJumps;
	int blockedTicks;
	/**
	 * How much of this tick is left to go in, 1 at its start. A step ends in the middle of a block, mostly part of
	 * a tick short, and what's left goes into the next one if that's only going on across. It was lost: a block
	 * at a run is 3.56 ticks and took 4, and it slowed down in the middle of every one.
	 */
	double tickLeft;
	/** When the current step began (for planAirNote). */
	private int stepBegan;

	StepInHand(MovementController m) {
		this.m = m;
		this.bot = m.bot;
		this.body = m.body;
	}

	/** It's going there: the body is its. */
	boolean underWay() {
		return underWay;
	}

	/** Nothing of it begun yet: between two steps. */
	boolean between() {
		return !underWay && now == 0;
	}

	/** The first tick of it is this one. */
	void begins() {
		stepBegan = bot.tickCount;
	}

	/** Another route: its first step, not looked at yet. */
	void anotherRoute() {
		begins();
		doings = null;
		now = 0;
	}

	/** For the log: which of the things in it it's at, if there are several. */
	String atWhich() {
		return doing() != null && doings.size() > 1 ? "，做到第 " + (now + 1) + '/' + doings.size() + " 件：" + doing().kind() + ' ' + doing().at().toShortString() : "";
	}

	/** What it's at in the step in hand, or null: no step. */
	Doing doing() {
		if (m.go.route == null || m.go.route.over()) {
			return null;
		}
		if (doings == null) {
			doings = m.go.route.step().doings();
			took = new int[doings.size()];
			nowBegan = stepBegan;
		}
		return now < doings.size() ? doings.get(now) : null;
	}

	/** The floor is dug out, and falling is what the step says comes next: no accident, and its own to do. */
	boolean fallsNext() {
		if (doing() == null || m.go.wantsBlocks || m.go.wayTargets != null || m.go.question != null || m.go.search != null) {
			return false;
		}
		int next = now;
		while (next < doings.size() - 1 && doer(doings.get(next)).already(m, doings.get(next))) {
			next++;
		}
		return doings.get(next).kind() == Doing.Kind.FALL;
	}

	void executeStep(PathStep step) {
		// Dropped below both ends of this step (the floor was dug out from under us): on
		// from where we are instead of jumping at a ledge that's no longer within reach.
		if (bot.getY() < Math.min(step.from().getY(), step.to().getY()) - 0.6 && !body.isInWater()) {
			m.hands.abortBreaking();
			resetStep(); // (then it's off the route: see MovementController#goOn)
			return;
		}
		Doing d = doing();
		if (!underWay) {
			// Sand came down into one it had dug: that too (the plan has the time for it, see LocalPathfinder.Doings).
			for (int i = now - 1; i >= 0 && doings.get(i).kind() != Doing.Kind.LAY; i--) {
				if (!doer(doings.get(i)).already(m, doings.get(i))) {
					now = i;
				}
			}
			while ((d = doing()) != null && doer(d).already(m, d)) {
				done(Math.max(nowBegan, bot.tickCount - 1)); // (the tick before: this one goes to what's next)
			}
		}
		Doer who = doer(d);
		// Taking out a tool or a block ends a meal, and it starts over: it ate one apple nine times
		// through a tunnel. Walking goes on while it eats, the hands wait.
		if (bot.isUsingItem() && who.needsHands(m)) {
			return;
		}
		if (tickLeft < 1 && !who.sharesTick()) {
			return;
		}
		if (!underWay && who.moves() && d.kind() != Doing.Kind.FALL && step.toBreak().stream().anyMatch(pos -> comingDown(bot.level(), pos))) {
			return;
		}
		underWay = who.moves();
		if (!who.sharesTick()) {
			tickLeft = 0; // (it takes this one, all of it)
		}
		if (who.tick(m, step, d)) {
			done(bot.tickCount);
			if (now == doings.size()) {
				nextStep();
			}
		}
	}

	/** What it was at is done, as of {@code tick}. */
	private void done(int tick) {
		took[now++] += tick - nowBegan;
		nowBegan = tick;
		m.hands.abortBreaking(); // (a block that went some other way than by its hand)
		resetDoing();
		body.verticalVelocity = 0; // (where that leaves it is where it stops: what's next starts from rest)
	}

	/**
	 * Before a tick of going there: on the first, where it ends, as the world is now. Rising by more than a
	 * step, from the middle of its cell (else the head hits the next column's ceiling). False: not yet (the
	 * water it's to swim in is still coming, looked at again each tick), or nowhere to be there any more, and a
	 * new plan asked for.
	 */
	boolean setOff(PathStep step) {
		if (Double.isNaN(stepFloor)) {
			double floor = Foothold.footing(bot.level(), step.to());
			if (floor == Foothold.WATER_COMING) {
				return false;
			}
			if (Double.isNaN(floor)) {
				m.replan("这一步的落脚点没了");
				return false;
			}
			stepFloor = floor;
			fromMiddle = stepFloor - bot.getY() > GameFacts.STEP_HEIGHT;
		}
		return !fromMiddle || body.isInWater() || !recentre(step);
	}

	/**
	 * What goes straight up or down was planned for the middle of the cell. Off it (after shuffling for an item,
	 * being pushed...) half the body is under the next column, whose ceiling may be lower: jumping there just
	 * bumps the head. A tick of stepping back to the middle; false once it's there.
	 */
	boolean recentre(PathStep step) {
		if (!centered && body.recentre(step.from())) {
			return true;
		}
		centered = true;
		return false;
	}

	/** Water to water: a straight 3D line at swimming speed (rising and sinking a bit slower). A tick of it; true once it's there. */
	boolean swimTowards(double tx, double ty, double tz, boolean sprints) {
		double dx = tx - bot.getX(), dy = ty - bot.getY(), dz = tz - bot.getZ();
		double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
		// Sprint-swim (vanilla's swimming pose, which the game takes on itself for a sprinting player
		// under water) where the plan did: fully under water at both ends, sprinting allowed.
		BlockPos here = m.feet();
		BlockPos there = BlockPos.containing(tx, ty + 0.01, tz);
		boolean sprint = sprints && canSprintSwim() && Air.submerged(bot.level(), here) && Air.submerged(bot.level(), there);
		bot.setSprinting(sprint);
		if (len > Body.EPS) {
			// Sprinting, where it looks, one speed along the line; else the forward key across, the jump up (or
			// sneaking down), each at its own speed (see Air#swimTicks).
			double across = Math.sqrt(dx * dx + dz * dz), left = tickLeft;
			double speed = sprint ? GameFacts.SPRINT_SWIM_SPEED : GameFacts.SWIM_SPEED, up = sprint ? GameFacts.SPRINT_SWIM_UP_SPEED : GameFacts.SWIM_UP_SPEED;
			double s = Math.min(1, speed * left / Math.max(sprint ? len : across, Body.EPS)), rise = sprint ? dy * s : dy;
			double mx = dx * s, my = Math.max(-up * left, Math.min(up * left, rise)), mz = dz * s;
			tickLeft = Math.max(0, left - Math.max((sprint ? len : across) / speed, Math.abs(dy) / up));
			if (Math.abs(dx) > Body.EPS || Math.abs(dz) > Body.EPS) {
				body.face(dx, dz);
			}
			// Same safety net as walking: slide along whatever is free, and if nothing moves at all
			// for a while, remember the obstacle and plan around it.
			if (body.swam(mx, my, mz)) {
				blockedTicks = 0;
			} else if (++blockedTicks >= Budgets.Movement.BLOCKED_LEARN_TICKS) {
				m.headway.learnObstacle(bot.getBoundingBox().move(mx, my, mz));
				m.replan("游泳时被挡住");
				return false;
			}
		}
		return Math.abs(bot.getX() - tx) < 1e-3 && Math.abs(bot.getZ() - tz) < 1e-3 && Math.abs(bot.getY() - ty) < 1e-3;
	}

	/** It may sprint now (see Mode#runs). */
	private boolean canSprintSwim() {
		return m.go.mode.runs(bot);
	}

	private void nextStep() {
		String off = checkStep();
		Route route = m.go.route;
		PathStep st = route == null ? null : route.step();
		int i = route == null ? 0 : route.index;
		if (stepTap != null && st != null) {
			stepTap.done(st, route.ticks.get(i), bot.tickCount - stepBegan, took);
		}
		if (com.vale.helperbot.trace.Trace.on() && st != null) {
			List<Object> each = new java.util.ArrayList<>();
			for (int k = 0; k < doings.size(); k++) {
				each.add(List.of(doings.get(k).kind(), doings.get(k).ticks(), took[k]));
			}
			com.vale.helperbot.trace.Trace.event(bot, "move.step", "i", i, "step", st.name(), "to", st.to(), "took", bot.tickCount - stepBegan,
					"planned", route.ticks.get(i), "broke", st.toBreak().size(), "placed", st.place(), "doings", each,
					"air", Air.budget(bot), "airPlanned", route.air.get(i), "off", off);
		}
		stepBegan = bot.tickCount;
		if (st != null) {
			m.go.toWalk.remove(st.from().asLong());
			route.index++;
		}
		resetStep();
	}

	/**
	 * The step just done, held against what the plan took the world to be after it: the head out of the water
	 * where it said so, the blocks it dug dry where it said so. Says how they differ, for the record (the log and
	 * the trace), or null; does nothing about it (the breathing layer and the next steps see to the bot).
	 */
	private String checkStep() {
		if (m.go.route == null || m.go.route.over()) {
			return null;
		}
		LocalPathfinder.Expect expect = m.go.route.expect.get(m.go.route.index);
		PathStep st = m.go.route.step();
		ServerLevel level = bot.level();
		StringBuilder off = new StringBuilder();
		if (expect.headOut() && !Air.breathable(level, st.to())) {
			off.append("计划说头在水外，实际在水里");
		}
		for (BlockPos b : expect.dry()) {
			if (BlockTable.water(level, b)) {
				off.append(off.isEmpty() ? "" : "；").append("计划说 ").append(b.toShortString()).append(" 挖开是干的，实际进了水");
			}
		}
		if (off.isEmpty()) {
			return null;
		}
		bot.log("和计划不一样（第 " + (m.go.route.index + 1) + "/" + m.go.route.steps.size() + " 步 " + st.name() + "）：" + off);
		return off.toString();
	}

	/**
	 * For the log: where it is in the plan, as the plan saw it (the step, the breath it expected at
	 * its start and end, its ticks planned and spent so far), or null if it's not following one.
	 * Where the real breath falls well short, the plan's picture of what moving costs is off.
	 */
	String planAirNote() {
		if (m.go.route == null || m.go.route.over()) {
			return null;
		}
		Route route = m.go.route;
		PathStep s = route.step();
		int before = route.index > 0 ? route.air.get(route.index - 1) : -1;
		return "第 " + (route.index + 1) + "/" + route.steps.size() + " 步（" + s.name() + (!s.digs() ? "" : "，要挖 " + s.toBreak().size() + " 块")
				+ "）计划开始时 " + (before >= 0 ? before + " 刻" : "?") + "、结束时 " + route.air.get(route.index) + " 刻，计划用 "
				+ String.format(java.util.Locale.ROOT, "%.0f", route.ticks.get(route.index)) + " 刻、已用 " + (bot.tickCount - stepBegan) + " 刻";
	}

	void resetStep() {
		m.headway.newStep();
		doings = null;
		now = 0;
		pillarJumps = 0;
		resetDoing();
	}

	private void resetDoing() {
		m.hands.resetAttempts();
		underWay = false;
		stepFloor = Double.NaN;
		fromMiddle = false;
		centered = false;
		placed = false;
		if (body.isGrounded()) { // (in the air it goes on falling as fast as it was, whatever is taken off its hands)
			body.verticalVelocity = 0;
		}
		blockedTicks = 0;
	}

	private static boolean open(ServerLevel level, BlockPos pos) {
		return Foothold.canBeIn(level, pos);
	}

	/**
	 * Sand or gravel is about to come down into {@code dug}: right over it, not falling yet (vanilla has it
	 * hang two ticks), or on its way. The cell looked open, the bot walked in, and it landed on its head:
	 * 56 ticks in the gravel of a tunnel 8 long, 4 health, not a word in the log.
	 */
	private static boolean comingDown(ServerLevel level, BlockPos dug) {
		return level.getBlockState(dug.above()).getBlock() instanceof FallingBlock
				|| !level.getEntitiesOfClass(FallingBlockEntity.class, new AABB(dug).expandTowards(0, 2, 0)).isEmpty();
	}

	/** Mines a block. */
	private static final Doer DIG = new Doer() {
		/**
		 * Open is open, water too: ice broken over the ground turns into water, and the water
		 * beside it comes into a block dug out. Taken for a block still there, it hit the water,
		 * which never breaks, till the step timed out, then tried the next patch of ice, over and
		 * over (player's report: it stood on the shore "mining", not a crack in the dirt).
		 */
		@Override
		public boolean already(MovementController m, Doing d) {
			return open(m.bot.level(), d.at());
		}

		@Override
		public boolean tick(MovementController m, PathStep step, Doing d) {
			BlockState state = m.bot.level().getBlockState(d.at());
			if (!Guard.canBreak(m.bot.level(), d.at(), state)) {
				m.replan("要挖的方块不允许挖：" + state.getBlock().getName().getString());
			} else if (m.hands.mine(d.at(), state, Hands.AUTO_TOOL) == Hands.MineResult.FAILED) {
				if (++m.go.trip.refusedDigs >= Budgets.Movement.MAX_REFUSED_DIGS) {
					m.fail(MovementController.Why.MISHAP, "路上要挖的格子 " + m.go.trip.refusedDigs + " 次都挖不了（最后是 " + d.at().toShortString() + "）");
				} else {
					m.replan("挖不动 " + d.at().toShortString());
				}
			}
			return false; // (out: seen the next tick, that's then for what's next)
		}

		@Override
		public boolean moves() {
			return false;
		}

		@Override
		public boolean needsHands(MovementController m) {
			return true;
		}
	};

	/** Lays a block, standing where the step sets off (a bridge). */
	private static final Doer LAY = new Doer() {
		@Override
		public boolean tick(MovementController m, PathStep step, Doing d) {
			Placement.Refusal refused = m.hands.placeBlock(d.at());
			if (refused != null) {
				m.replan("搭桥放方块失败：" + refused.why);
			}
			return refused == null;
		}

		@Override
		public boolean moves() {
			return false;
		}

		@Override
		public boolean needsHands(MovementController m) {
			return true;
		}
	};

	/**
	 * Up through a roof into the water (see moves/DigMove): the way on is the water that's coming down. Going on
	 * before it's here, the step has nowhere to land, and it would set about another bit of the roof.
	 */
	private static final Doer AWAIT_WATER = new Doer() {
		@Override
		public boolean already(MovementController m, Doing d) {
			return m.body.isInWater();
		}

		@Override
		public boolean tick(MovementController m, PathStep step, Doing d) {
			if (!BlockTable.water(m.bot.level(), step.to().above())) {
				m.replan("等着从上面下来的水没了");
			}
			return false;
		}

		@Override
		public boolean moves() {
			return false;
		}
	};

	/** Who does each kind of thing (see Doer). */
	private static final java.util.Map<Doing.Kind, Doer> DOERS = new java.util.EnumMap<>(java.util.Map.of(
			Doing.Kind.DIG, DIG,
			Doing.Kind.LAY, LAY,
			Doing.Kind.AWAIT_WATER, AWAIT_WATER,
			Doing.Kind.WALK, WalkStep.INSTANCE,
			Doing.Kind.SWIM, WalkStep.INSTANCE,
			Doing.Kind.FALL, FallStep.INSTANCE,
			Doing.Kind.PILLAR, PillarStep.INSTANCE,
			Doing.Kind.BREATHE, BreatheStep.INSTANCE));

	/**
	 * Every kind of thing a step can have in it has someone to do it: checked as the mod starts (see
	 * HelperBot), so a new kind with none can't slip through (see path/moves/Recipe).
	 */
	public static void checkDoers() {
		for (Doing.Kind kind : Doing.Kind.values()) {
			if (!DOERS.containsKey(kind)) {
				throw new IllegalStateException("步子里的 " + kind + " 没有人做（StepInHand.DOERS）");
			}
		}
	}

	private static Doer doer(Doing d) {
		return DOERS.get(d.kind());
	}
}
