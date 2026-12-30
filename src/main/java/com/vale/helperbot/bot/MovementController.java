package com.vale.helperbot.bot;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.guard.Placement;
import com.vale.helperbot.guard.ZoneExit;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Escape;
import com.vale.helperbot.path.BuildingBlocks;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;
import com.vale.helperbot.path.TravelEstimate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Set;

/**
 * Follows paths from {@link LocalPathfinder} by setting the bot's exact position every tick.
 * Speeds, step-up, jump arcs and gravity are capped at vanilla values; mining and placing go
 * through the normal survival flows, so the bot can never move, dig or build faster than a
 * real player.
 */
public final class MovementController {
	public enum Status {
		IDLE, MOVING, ARRIVED, FAILED
	}

	/** Why a trip failed: all there is to go by for what to do about where it was going (see task/OutOfReach, that says what). */
	public enum Why {
		/** A whole search found no way there, or none before its limit: the same again would take as long. Never said on what breath is left, only with the head out. */
		NO_WAY,
		/** A whole search found no way there on the blocks it has, too few: with more it may. */
		SHORT_OF_BLOCKS,
		/** Something on the way, or no luck looking: going round in circles, stuck, digs that wouldn't go. It says nothing of the place. */
		MISHAP
	}

	/** Place the pillar block only once the feet are this far above the cell (see PillarStep). */
	static final double PILLAR_CLEARANCE = 0.05;
	int pillarJumps;

	final BotPlayer bot;
	/** Which search to run, and what to make of it (see RouteSearch). */
	final RouteSearch routes;
	/** Moving the body by vanilla's rules (see Body). */
	final Body body;
	/** Mining and placing, the hands of the bot (see Hands). */
	final Hands hands;
	/** What it's at, all of it (see Going): the task's, or that of whoever has borrowed it (see {@link #borrow}). */
	Going go = new Going(Mode.DEFAULT);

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
	/**
	 * How much of this tick is left to go in, 1 at its start. A step ends in the middle of a block, mostly part of
	 * a tick short, and what's left goes into the next one if that's only going on across. It was lost: a block
	 * at a run is 3.56 ticks and took 4, and it slowed down in the middle of every one.
	 */
	double tickLeft;
	/** Someone waits for it to stand between two steps (see {@link #mayLend}): it stops at the end of this one. */
	private boolean stopAfterStep;

	private Vec3 lastPosition = Vec3.ZERO;
	private int frozenTicks;

	MovementController(BotPlayer bot) {
		this.bot = bot;
		this.routes = new RouteSearch(this);
		this.body = new Body(bot);
		this.hands = new Hands(bot);
	}

	public void goTo(PathGoal goal, BlockPos target, Mode mode) {
		goTo(goal, target, mode, false);
	}

	/**
	 * To something it knows the place of, and can see all the way to (a block, an item, an animal, a player nearby), it
	 * doesn't set off without the whole way (see RouteSearch#startLocked): yes or no, before the first step. Heading off a bit at
	 * a time towards a place it could not see took it to the sea bed, nearest the target by the crow, and nothing to dig there.
	 *
	 * @param horizontalOnly the target's Y is unknown (a far-away biome): steer and measure
	 *                       progress by horizontal distance, so the bot doesn't climb or dig
	 *                       towards a made-up height
	 */
	public void goTo(PathGoal goal, BlockPos target, Mode mode, boolean horizontalOnly) {
		stop();
		go = new Going(mode);
		go.goal = goal;
		go.target = target;
		go.locked = !horizontalOnly && inSight(target);
		// Where it can't see yet it goes by the map, not towards a depth that may lie under the sea.
		go.horizontalOnly = !go.locked;
		go.status = Status.MOVING;
		go.trip.from = bot.blockPosition();
		go.trip.setOff(go.trip.from, target, mode.speed());
		frozenTicks = 0;
		com.vale.helperbot.trace.Trace.event(bot, "move.goto", "target", target, "mode", mode, "locked", go.locked, "horizontalOnly", go.horizontalOnly, "from", feet());
	}

	/** What it will do on arrival, in ticks: set right after going there (see Air.Profile#workTicks). */
	public void workAtGoal(double ticks) {
		go.goalWork = ticks;
	}

	/**
	 * Hold the search of the {@link #goTo} just called to what's left of what the caller has to spend
	 * here: one budget for all it tries in one place, so a place with nothing to be had costs the same
	 * however many targets there are.
	 */
	public void limitSearch(int nodes) {
		go.trip.lockNodes = Math.max(1, nodes);
	}

	/** Nodes the last whole search went through, both times if it looked twice (see RouteSearch#lookWider). */
	public int searchedNodes() {
		return go.searchedNodes;
	}

	boolean inSight(BlockPos at) {
		BlockPos from = feet();
		return Math.abs(at.getX() - from.getX()) <= Budgets.Movement.LOCK_RANGE && Math.abs(at.getZ() - from.getZ()) <= Budgets.Movement.LOCK_RANGE
				&& bot.level().getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null;
	}

	/**
	 * Keep up with something that moves, close by, once it knows it can get there (see {@link #goTo}):
	 * the small window first, again and again, as it drifts or runs, as fast as it gets, but only for a way
	 * that gets there. When the small window has none, the whole search, not the wider windows: a bit of the way
	 * in the hope of the rest would have it dive on a breath for a squid that has gone deeper, come up for air and dive again, and
	 * the small windows never prove it out of reach. A whole search each time would have it stand and think while the thing got away.
	 */
	public void follow(PathGoal goal, BlockPos target, Mode mode) {
		goTo(goal, target, mode);
		go.locked = false;
		go.horizontalOnly = false;
		go.tracking = true;
	}

	/**
	 * The trip failed less than Budgets.Movement STUCK_BLOCKS from where it set off: it never got going.
	 * Whatever the reason, it's where it stands that says no, as likely as where it was going (see task/Stuck).
	 */
	public boolean failedWhereItSetOff() {
		return go.status == Status.FAILED && go.trip.from != null && bot.blockPosition().distManhattan(go.trip.from) < Budgets.Movement.STUCK_BLOCKS;
	}

	/** Why the trip failed; null: it hasn't. (Stopped by someone, it's no trip any more: see {@link Status#IDLE}.) */
	public Why whyFailed() {
		return go.status == Status.FAILED ? go.trip.why : null;
	}


	/**
	 * Is there a way to any of these, with the way as it is? One search through all of it, from the
	 * bot's chunk to the targets' and everything between, top to bottom, breaths included, with
	 * nothing dug on the way (see LocalPathfinder#reachOnly). It takes the first it comes to; if it
	 * comes to none, that's known at once, for all of them: it's what diving to find out, a target
	 * at a time, took minutes and most of its air to learn. Started with the head out of the water,
	 * where thinking costs nothing. Its route is then the way, and is walked without thinking again
	 * unless the world or its breath turn out otherwise; {@link #wayEnd} says where it comes out, and
	 * with none the trip fails, {@link Why#NO_WAY}.
	 *
	 * @param anyOf where each target can be got at from
	 */
	public void findWay(List<BlockPos> targets, PathGoal anyOf, Mode mode) {
		BlockPos from = feet();
		goTo(anyOf, targets.stream().min(java.util.Comparator.comparingDouble(from::distSqr)).orElse(from), mode);
		go.wayTargets = targets;
		com.vale.helperbot.trace.Trace.event(bot, "move.findway", "targets", targets);
	}

	/**
	 * Still finding out, by the whole search, whether it can get there at all (no route yet). Re-aimed
	 * in the meantime it drops to the small windows, which never prove anything: a spider shuffling
	 * about a sealed cave was never out of reach, only chased till the time ran out, hunt after hunt.
	 */
	public boolean deciding() {
		return go.locked && go.route == null && go.status == Status.MOVING;
	}

	public boolean findingWay() {
		return go.wayTargets != null;
	}

	/** Where the route {@link #findWay} found comes out. */
	public BlockPos wayEnd() {
		return go.wayEnd;
	}

	/** That route is the whole search's, the quickest there is; not the flood's, the first it came to (see RouteSearch#endWay). */
	public boolean wayQuickest() {
		return go.wayDug;
	}

	/**
	 * Which of {@code targets} that route gets to: one whose goal holds where it comes out, and of several the one whose
	 * place is nearest to there; null if none. Asked of the world as the route leaves it (see LocalPathfinder.Result#end).
	 */
	public <T> T wayReaches(java.util.Collection<T> targets, java.util.function.Function<T, PathGoal> goal, java.util.function.Function<T, BlockPos> place) {
		BlockPos end = wayEnd();
		if (end == null) {
			return null;
		}
		net.minecraft.world.level.BlockGetter world = go.wayWorld != null ? go.wayWorld : bot.level();
		return targets.stream().filter(t -> goal.apply(t).test(world, end))
				.min(java.util.Comparator.comparingDouble(t -> place.apply(t).distSqr(end))).orElse(null);
	}

	/** Of what {@link #findWay} looked for, the one the route leads to: the rest is no longer the goal. */
	public void settle(PathGoal goal, BlockPos target) {
		if (go.route != null && go.route.goal == go.goal) {
			go.route.goal = goal; // (planned for what it looked for, it leads to this one)
		}
		go.goal = goal;
		go.target = target;
	}

	/** Walk out of the protected area it's in, by the nearest way that leads out. */
	public void leaveZone(ZoneExit exit, Mode mode) {
		// Anywhere out (see PathGoal#anywhereFrom), the flood's blocks off at the least: priced to the
		// nearest chunk out alone, out a few blocks to the side of it was priced as the way to it (Z6, 35
		// ticks where it was out already).
		goTo(PathGoal.anywhereFrom((w, p, floor) -> exit.outside(w, p), exit::blocksOut), exit.nearestOutside(feet()), mode);
		go.locked = false;
		go.horizontalOnly = false;
		go.leaving = exit;
		com.vale.helperbot.trace.Trace.event(bot, "move.leavezone", "target", go.target);
	}

	/** Changes the destination; the current step finishes, then a new plan is made. */
	public void retarget(PathGoal goal, BlockPos target) {
		go.goal = goal;
		go.target = target;
		go.locked = false;
		go.horizontalOnly = false;
		go.tracking = true;
		go.replanRequested = true;
		routes.cancelSearches();
		routes.cancelQuestion();
		go.trip.bestDistance = Double.MAX_VALUE;
	}

	/** Same, for somewhere new it hasn't made sure of yet (a player who moved on): see {@link #goTo}. */
	public void redirect(PathGoal goal, BlockPos target) {
		retarget(goal, target);
		go.trip.setOff(bot.blockPosition(), target, go.mode.speed());
		go.locked = inSight(target);
		go.horizontalOnly = !go.locked;
	}

	/** Going nowhere, as far as whoever has it now is concerned: what it was borrowed from stays put by (see {@link #borrow}). */
	public void stop() {
		hands.abortBreaking();
		routes.cancelSearches();
		routes.cancelQuestion();
		go = go.stopped();
		resetStep();
	}

	public boolean isMining() {
		return hands.breaking() != null;
	}

	/** Mining and placing. */
	public Hands hands() {
		return hands;
	}

	/**
	 * Where it is with the destination. Arrived means there as the plan has it: standing (see
	 * MineSpot#standing), if standing fits there by vanilla's own rule (it stands up the tick after it
	 * stops sprinting); till then, still on its way. Taken as arrived while it still lay as it had swum
	 * up, every judgment there by its real body (in reach of the item, of the block) went by the
	 * swimmer's: a kelp drop over it was "not in reach", three times, and given up (W31). Where standing
	 * doesn't fit (a trapdoor over it, a hole stopped to one high), vanilla keeps it prone, and it has
	 * arrived as it is.
	 */
	public Status status() {
		return go.status == Status.ARRIVED && bot.getPose() == net.minecraft.world.entity.Pose.SWIMMING && bot.fitsStanding()
				? Status.MOVING : go.status;
	}

	/**
	 * What the plan left to mine from where it arrived, in that order, for the goal to hold (see
	 * PathGoal#toClear): checked by the search like every dig on the way, mined by the task (what with,
	 * and what comes out of it, is the task's to say). Null if nothing, or not arrived.
	 */
	public List<BlockPos> work() {
		return go.status == Status.ARRIVED ? go.work : null;
	}

	/** Where it's going, or went last (null if nowhere yet): for the soak runs' captures. */
	public BlockPos target() {
		return go.target;
	}

	public String failReason() {
		return go.failReason;
	}

	public String describe() {
		return switch (go.status) {
			case IDLE -> "待命";
			case ARRIVED -> "已到达";
			case FAILED -> "失败：" + go.failReason;
			case MOVING -> go.search != null ? "思考中（搜索范围 ±" + go.search.limits().radiusXZ() + " 格）"
					: go.wantsBlocks ? "方块不够，等补方块（现有 " + BuildingBlocks.count(bot.getInventory()) + "）"
					: hands.breaking() != null ? "正在挖 " + hands.breaking().toShortString()
					: go.route == null ? "规划路线中" : "移动中（第 " + (go.route.index + 1) + "/" + go.route.steps.size() + " 步）";
		};
	}

	/**
	 * Off the middle of its cell: a step back towards it, true while it's on its way. For putting
	 * something down beside it: shuffled off the middle, its own body was in the cell it put it in
	 * ("someone or something in the way": itself, U2).
	 */
	public boolean recentre() {
		return go.status != Status.MOVING && body.recentre();
	}

	/**
	 * It can start a meal: on its feet or afloat, its hands free, standing or going on its way (it eats as it goes,
	 * slower). It had to be standing between two steps, and walking on without a stop it never is.
	 */
	public boolean mayEat() {
		Doing d = underWay ? doing() : null;
		return hands.breaking() == null && body.isSupported() && (!underWay || d != null && (d.kind() == Doing.Kind.WALK || d.kind() == Doing.Kind.SWIM));
	}

	/** The cell it's in, as plans and goals have it (see Foothold#spot): not always the one its feet are right over. */
	public BlockPos feet() {
		return body.feet();
	}

	/** How high its feet are in the middle of that cell: what a plan from here sets off with. */
	double floor() {
		return body.spot().feet();
	}

	// ---- borrowed for something more urgent, and given back ------------------------------

	/** What it was at as {@code by} took it, and where the body was then. */
	private record Borrowed(BotPlayer.Layer by, Going was, BlockPos at) {
	}

	/** The last taken first. Whoever is more urgent takes it from whoever has it, and has given it back before they get their turn again. */
	private final java.util.ArrayDeque<Borrowed> borrowed = new java.util.ArrayDeque<>();

	/** Whose it is now: the task's, if nobody has borrowed it. */
	public BotPlayer.Layer holder() {
		return borrowed.isEmpty() ? BotPlayer.Layer.TASK : borrowed.peek().by();
	}

	/** It's a reflex's own errand, after a mob or up for a breath: not a trip it means to remember anything of. */
	boolean onErrand() {
		return holder() == BotPlayer.Layer.COMBAT || holder() == BotPlayer.Layer.BREATH;
	}

	/**
	 * For {@code by}, something more urgent, till it calls {@link #giveBack}: what it was at is put by, all of it, the way in hand and
	 * the search under way too. Going nowhere now, the hands empty. Nothing if they have it already.
	 */
	public void borrow(BotPlayer.Layer by) {
		if (holder() == by) {
			return;
		}
		com.vale.helperbot.trace.Trace.event(bot, "move.borrow", "by", by, "at", feet(), "status", go.status, "target", go.target);
		hands.abortBreaking();
		hands.forgetTarget();
		if (by == BotPlayer.Layer.BREATH) {
			// (The way back from a breath is another: what it had is no use, but for a question about the place it's leaving.)
			routes.keepQuestionOnly();
			dropRoute();
		}
		borrowed.push(new Borrowed(by, go, feet()));
		go = new Going(go.mode);
		resetStep();
	}

	/**
	 * Back to what it was at when {@code by} took it, saying why (null: not worth a line). Nothing if they no longer have it (a new task started: see {@link #reset}).
	 */
	public void giveBack(BotPlayer.Layer by, String why) {
		if (holder() != by) {
			return;
		}
		stop();
		go = borrowed.pop().was();
		com.vale.helperbot.trace.Trace.event(bot, "move.giveBack", "by", by, "at", feet(), "status", go.status, "target", go.target);
		if (go.status != Status.MOVING) {
			return;
		}
		if (by == BotPlayer.Layer.BREATH) {
			replan(why); // (with other breath than it had, it's another question)
			return;
		}
		if (why != null) {
			bot.log(why);
		}
		if (go.route != null && !go.replanRequested && !feet().equals(go.route.at())) {
			offRoute();
		}
	}

	/** Where the body was at its own thing: here, or where it was as {@code by} took it from that. */
	Vec3 home(BotPlayer.Layer by) {
		return holder() == by ? Vec3.atBottomCenterOf(borrowed.peek().at()) : bot.position();
	}

	/**
	 * Before {@link #giveBack}, what it was taken from being at something where it stood (mining from there, by its furnace, standing
	 * about): back there first. True: it's on its way.
	 */
	public boolean headBack() {
		Borrowed from = borrowed.peek();
		if (from == null || from.was().status == Status.MOVING || from.was().status == Status.FAILED || go.status == Status.FAILED || feet().equals(from.at())) {
			return false;
		}
		if (go.status != Status.MOVING || !from.at().equals(go.target)) {
			stop();
			errand((w, p, floor) -> p.equals(from.at()), from.at(), "回到原来站的地方");
			go.trip.minLevel = go.levels.length - 1; // (it may be led off further than the smaller windows see)
		}
		return true;
	}

	/** Whatever it's at, whoever has it: over. A new task, or none. */
	public void reset() {
		stop();
		while (!borrowed.isEmpty()) {
			go = borrowed.pop().was();
			stop();
		}
	}

	/** A reflex's own errand, on the movement it has borrowed: off there, or on there now. */
	public void errand(PathGoal goal, BlockPos target, String why) {
		if (go.status == Status.MOVING) {
			retarget(goal, target);
			return;
		}
		follow(goal, target, go.mode);
		com.vale.helperbot.trace.Trace.event(bot, "move.errand", "why", why, "by", holder(), "target", target, "from", feet());
	}

	// ---- steered a tick at a time, for a fight (see Fight, Footwork) ---------------------

	/** On its feet on dry ground, or in a jump of the fight's own over it (one of the way's is left to finish). */
	boolean onFoot(Threats threats) {
		return (body.isGrounded() || holder() == BotPlayer.Layer.COMBAT && !underWay) && !body.isInWater() && !body.inLava() && bot.getPose() == net.minecraft.world.entity.Pose.STANDING
				&& threats.ground().known();
	}

	/** How it can be steered here and now (see {@link #step}); null: not at all, falling, or in lava. */
	Footwork.Legs legs(Threats threats) {
		return body.isInWater() && !body.inLava() ? Footwork.swimming(bot, go.mode.runs(bot)) : onFoot(threats) ? Footwork.walking(bot, threats.ground(), fullSpeed(), rising()) : null;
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
		return go.mode.runs(bot) ? GameFacts.SPRINT_SPEED : GameFacts.WALK_SPEED;
	}

	/** Nothing in its hands that would be spoilt by a blow in between: no digging, no meal, no jump with a block to lay. */
	boolean handsFree() {
		return hands.breaking() == null && !bot.isUsingItem() && !(underWay && doing() != null && doing().kind() == Doing.Kind.PILLAR);
	}

	/** Where it will be after each of the next ticks, as things are: along its way as far as that's only going, up to the next thing to dig, lay or wait for; or right here. */
	Footwork.Way ahead() {
		return ahead(go, null);
	}

	/** The same if it went on now with what it was taken from (see {@link #borrow}): back to where that can be gone on with, and on. */
	Footwork.Way back() {
		return ahead(borrowed.peek().was(), borrowed.peek().at());
	}

	/** Blocks it still has to go: along its way as far as that's only going, from wherever it is now, the way back onto it with it; or back to where it stood. */
	double toGo() {
		return (holder() == BotPlayer.Layer.COMBAT ? onto(borrowed.peek().was(), borrowed.peek().at()) : onto(go, null)).blocks();
	}

	/** Where it goes on with a way soonest, from which step, up to which, and how far that is from here to the end of it; or just back {@code to} where it stood (null: it's to stay here). */
	private record Onto(Route route, BlockPos to, int step, int last, double blocks) {
	}

	private Onto onto(Going of, BlockPos home) {
		double x = bot.getX(), y = bot.getY(), z = bot.getZ(), speed = goes(), up = rises();
		boolean wet = body.isInWater();
		Route route = of.status == Status.MOVING && of.search == null && of.question == null && !of.wantsBlocks && !of.replanRequested ? of.route : null;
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
		return body.isInWater() && go.mode.runs(bot) && Air.submerged(bot.level(), feet());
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

	/** Where what it was taken from can be gone on with (see {@link #giveBack}): on its route, or where it stood. */
	boolean isBack() {
		Going was = borrowed.peek().was();
		if (was.status == Status.MOVING && was.search == null) {
			return was.route == null || was.replanRequested || was.route.joins(bot.level()).containsKey(feet());
		}
		return was.status == Status.FAILED || feet().equals(borrowed.peek().at()) && !body.offCentre(feet());
	}

	/** A tick by that step, on foot or swimming, whatever it was at. False: something's in the way. */
	boolean step(Footwork.Step step) {
		if (bot.isUsingItem()) {
			bot.stopUsingItem();
		}
		boolean went = body.isInWater() ? body.swim(step.dx(), step.dy(), step.dz(), go.mode.runs(bot) && Air.submerged(bot.level(), feet()))
				: body.walk(step, go.mode.runs(bot));
		body.trackFallDamage();
		bot.setOnGround(body.isGrounded());
		return went;
	}

	// ---- breath -------------------------------------------------------------------------

	/**
	 * Ticks the route in hand still takes, from the step it's on to its end, if that end is the goal;
	 * NaN if there's no such route. The plan's own word on how far it is (see BotPlayer#breathe).
	 */
	public double ticksLeftOnRoute() {
		return routeReachesGoal() ? go.route.ticks(go.route.index, go.route.steps.size()) : Double.NaN;
	}

	/**
	 * The route in hand goes to the goal as it is now: it reaches the goal it was planned for, and
	 * that's the goal now. Kept on after a new goal till a new route comes (see {@link #retarget}),
	 * the old one goes on being walked but says nothing of the new goal: what it had left was read as
	 * the way to air, a way up getting nearer was never as near, and was dropped (WB10).
	 */
	boolean routeReachesGoal() {
		return go.route != null && go.route.reachesGoal && go.route.goal == go.goal;
	}

	/**
	 * The route in hand, as something to tell one from the next by (it's replaced, never changed, by a
	 * new plan): for whoever wants to look again at what each new one costs (see task/DropFetch).
	 */
	public Object route() {
		return go.route;
	}

	/** Ticks from here until the head is out of the water (see {@link Escape}). */
	public double escapeTicks() {
		return newEscape().ticks(feet());
	}

	/** The boxes of the way up asked about last, its own asks and its searches', kept while no block in them changes (see Escape.Kept). */
	private final Escape.Kept keptEscape = new Escape.Kept();

	/** (For the searches, see RouteSearch: the same boxes.) */
	Escape.Kept keptEscape() {
		return keptEscape;
	}

	/** Cost maps kept from one search to the next of the same (see path/KeptMaps). */
	private final com.vale.helperbot.path.KeptMaps keptMaps = new com.vale.helperbot.path.KeptMaps();

	com.vale.helperbot.path.KeptMaps keptMaps() {
		return keptMaps;
	}

	public Escape newEscape() {
		Escape escape = new Escape(bot.level(), bot.getInventory(), airProfile(), keptEscape);
		return headUnderwater() ? escape : escape.fromAbove();
	}

	public boolean takeAirRequest() {
		boolean r = go.airRequested;
		go.airRequested = false;
		return r;
	}

	/**
	 * Head for the nearest place to breathe, by the normal planner (so it can go around an overhang, and dig its way out if the
	 * breathing layer lets it: see Hands#digOut). The breathing layer has borrowed it for that (see {@link #borrow}).
	 */
	public void headForAir() {
		BlockPos f = feet();
		boolean again = go.forAir;
		double life = again ? go.life : 0;
		go.forAir = true;
		go.life = life;
		if (Double.isInfinite(escapeTicks())) {
			life = Air.life(bot);
		}
		// A cell whose head space is still a block to dig only counts if it won't be water once dug
		// (the goal sees the world as it is now, not as the path will leave it).
		// Anywhere to breathe (see PathGoal#anywhere): the place it heads for is only straight up, and
		// priced to there the estimate was "no way" by the air hole beside it, under bedrock (WB3).
		errand(PathGoal.anywhere((w, p, floor) -> Air.breathable(w, p)
				&& (Foothold.isPassable(w, p.above()) || !Air.floodsWhenDug(w, p.above()))),
				f.above(Math.max(2, body.waterAbove())), "去换气");
		go.forAir = true; // read when it plans, next tick
		go.life = life;
		// Anywhere to breathe, not a place: up the windows, whatever gets nearer (see BotPlayer#breathe).
		go.tracking = false;
	}

	void tick() {
		if (go.status == Status.MOVING) {
			double x = bot.getX(), y = bot.getY(), z = bot.getZ();
			tickMoving();
			// Not going anywhere (thinking, mining, placing): not sprinting either, as a player who stops,
			// and under water it stands up the next tick, as vanilla has it. (It once waited a second tick
			// still, so the one tick of planning again between stretches didn't stand it up and down: a
			// rule of its own, and arriving under water it lay there and was judged by a swimmer's reach,
			// W31; see #status.)
			boolean still = bot.getX() == x && bot.getY() == y && bot.getZ() == z;
			if (still) {
				bot.setSprinting(false);
			}
		} else {
			bot.setSprinting(false);
			body.fall(go.status == Status.ARRIVED);
		}
		body.trackFallDamage();
		// Vanilla mines 5x slower when not on the ground, so this flag must be right even while
		// standing still (it used to only update on movement and could stay stale).
		bot.setOnGround(body.isGrounded());
	}

	private void tickMoving() {
		// Gravity first, whatever it's busy with (mining, waiting, thinking): only going somewhere
		// moves it vertically itself, or falling where the step says so. If the floor went (e.g. a player dug it out
		// mid-mining), drop what it was doing, and on from wherever it lands (see #offRoute).
		boolean falls = !underWay && !body.isSupported();
		if (falls && !fallsNext()) {
			hands.abortBreaking();
			resetStep();
			body.fall(go.status == Status.ARRIVED);
			return;
		}
		if (go.wantsBlocks) {
			return; // the restock reflex is on it (see BotPlayer#restock)
		}
		if (go.wayTargets != null && go.search == null) {
			if (headUnderwater() && Air.budget(bot) < Air.UNLIMITED) {
				go.airRequested = true; // up first (see findWay)
			} else {
				routes.startWay();
			}
			return;
		}
		if (go.question != null) {
			// A search asked from a place (whether a breath would help, or its own from before a breath):
			// thinking too, till it says (see RouteSearch#question).
			routes.pollQuestion();
			return;
		}
		if (go.search != null) {
			// Thinking: standing still while a (possibly large) search runs over several ticks.
			routes.continuePlanning();
			return;
		}
		tickLeft = 1;
		if (!goOn(falls)) {
			return;
		}
		watchdog();
		checkProgress();
		if (bot.isDebugPath() && bot.tickCount % 10 == 0) {
			showPath();
		}
	}

	/**
	 * On with the route: between two steps, whether it's there by now and which way it goes on; then a tick of the
	 * step, and what that leaves of the tick on again (see {@link #tickLeft}). False: it didn't come to a step,
	 * being there, or thinking.
	 */
	private boolean goOn(boolean falls) {
		boolean atStepBoundary = !underWay && !falls && now == 0 && hands.breaking() == null;
		if (atStepBoundary) {
			// Where the plan leaves work to do (see work()) the goal holds once it's done: the route's end is the arrival.
			// Where that work goes slower than elsewhere (see PathGoal#extraWork) it's only there if the route ends there.
			boolean atEnd = go.route != null && go.route.over();
			Foothold.Spot at = body.spot();
			if (go.goal.test(bot.level(), at.cell(), at.feet()) && (atEnd && routeReachesGoal() || go.goal.extraWork(bot.level(), at.cell(), at.feet()) <= 0)
					|| atEnd && go.route.work != null && at.cell().equals(go.route.end())) {
				// Arrived means at the middle of the cell, which is where plans and goals take it to
				// stand (what it sees and reaches from there). Pushed or shuffled off it (after picking
				// something up, say), it saw a block from the middle that was hidden from where it was.
				if (body.recentre()) {
					return false;
				}
				arrived(go.route == null ? null : go.route.work);
				return false;
			}
			// Not where the next step sets off from: fell into a hole someone dug, got pushed.
			if (go.route != null && !go.replanRequested && !at.cell().equals(go.route.at())) {
				if (onErrand()) {
					go.replanRequested = true; // (stepped aside of something, most likely: it's a short way, and what it's after may have moved too)
				} else if (wentWrong(go.route.step())) {
					replan("不在这一步的起点（被推开或掉下去了）：在 " + at.cell().toShortString() + "，应该在 " + go.route.at().toShortString());
				} else {
					offRoute();
					if (go.search != null) {
						routes.continuePlanning();
					}
				}
				if (go.search != null || go.route != null && !go.replanRequested && !at.cell().equals(go.route.at())) {
					return false;
				}
			}
			// Hurt since the plan was made (an arrow, hunger), it may not have the health for this landing any more.
			if (go.route != null && !go.route.over() && go.route.hurt.get(go.route.index) > Mode.spareHealth(bot.getHealth())) {
				replan("血不够往下跳了（剩 " + (int) bot.getHealth() + " 点，这一跳要掉 " + go.route.hurt.get(go.route.index) + " 点）");
			}
			// Under water a route that gets there is walked to the end: thinking again every second
			// cost nearly half the breath, standing still. Even with less breath than the plan has for
			// here: whether what's left still does is the breathing layer's to say, every tick, from
			// where it really is (see BotPlayer#breathe). Planning again for it stood still once more,
			// on top of the standing still that had cost the breath (the plan starts from the breath
			// when it began thinking): a step, think, a step, think, chasing a fish far off. (What's
			// ahead is still checked by aheadChanged.) The way up is different: the world there
			// changes fast (sand, flowing water, kelp) and nothing matters more, so again and again
			// from what's there now, quietly, it's routine.
			if (go.route != null && headUnderwater() && go.forAir && bot.tickCount - go.searchedAt > Budgets.Movement.WATER_REPLAN_TICKS) {
				hands.abortBreaking();
				go.route = null;
				routes.cancelLookahead();
			}
			// (Taking a breath before going under is a step of the plan now: see Doing.Kind.BREATHE.)
			if (go.route == null || go.route.over() || go.replanRequested) {
				if (!routes.switchToLookahead()) {
					go.replanRequested = false;
					routes.startPlanning(go.trip.minLevel);
					routes.continuePlanning();
					// Planned within the tick (as most are): on with its first step now, as a player who
					// changes their mind doesn't stop to think. Stopping that tick, under water it stood up
					// (vanilla: no sprint, no swimming pose), and chasing something that moved, a jerk at
					// every new plan (SW2).
					if (go.search != null || go.status != Status.MOVING || go.route == null || go.route.over()) {
						return false;
					}
				}
			}
		}
		if (go.route != null && !go.route.over()) {
			PathStep step = go.route.step();
			if (stepTimedOut(step) || aheadChanged()) {
				return false;
			}
			Route route = go.route;
			executeStep(step);
			routes.advanceLookahead();
			if (go.route == route && route.step() != step && tickLeft > 1e-3) {
				if (!stopAfterStep) {
					return goOn(false);
				}
				stopAfterStep = false;
			}
		}
		return true;
	}

	public Air.Profile airProfile() {
		double sprint = go.mode.runs(bot) ? Air.sprintBlocks(bot) : 0;
		return go.forAir && go.life > 0 ? Air.lastProfile(go.life, sprint) : Air.profile(bot, !go.forAir, go.goalWork, sprint);
	}

	/** It may sprint now (see Mode#runs). */
	private boolean canSprintSwim() {
		return go.mode.runs(bot);
	}

	public boolean headUnderwater() {
		return Air.eyesUnder(bot);
	}

	/**
	 * Nowhere to go on the air left: would a full breath help? (a player diving to dig deeper goes down, digs, comes
	 * up, goes down again; but not into a pocket with no way out.) The search says, then up for air or not (see
	 * RouteSearch#startAirCheck). Only when air was the reason: it used to be assumed whenever it was under water with
	 * less than a full breath, and a drop it couldn't reach for another reason sent it up for air.
	 */
	boolean asksForBreath() {
		return !go.forAir && headUnderwater() && go.noPathForAir && Air.budget(bot) < Air.fullBudget(bot) && routes.startAirCheck();
	}

	void onNoPath() {
		go.route = null;
		if (asksForBreath()) {
			return;
		}
		if (askForBlocks()) {
			// Maybe a bridge or pillar would work: get some blocks first (see wantsBlocks). After the
			// small windows, which prove nothing.
			go.wholeForBlocks = false;
			return;
		}
		if (lookedEnough()) {
			int r = go.levels[go.levels.length - 1].radiusXZ();
			// Under water the usual reason is air: nowhere it could go and still get back up in time.
			fail(Why.MISHAP, headUnderwater() && !go.forAir
					? "在水下，一口气能去又能回来换气的地方里找不到路（离换气的出口太远，或者头顶要挖的太慢）"
					: "方圆 " + r + " 格内都找不到能走的路（被保护区、岩浆、太高的墙挡住，或者没有方块可以搭路）");
		}
	}

	/**
	 * One more look that came to nothing: is that it? After a second, for the first may have had bad luck (a chunk not in yet, a
	 * cell to steer round for a while); after the first, if a second would be asked the very same (see RouteSearch#sameAgain).
	 */
	private boolean lookedEnough() {
		if (++go.trip.emptyPlans >= Budgets.Movement.MAX_EMPTY_PLANS) {
			return true;
		}
		if (!routes.sameAgain()) {
			return false;
		}
		bot.log("站的地方、周围的方块、身上的东西都没变，再搜一遍也一样，不搜了");
		return true;
	}

	private void checkProgress() {
		// (A way that's known may lead off from the target for a while: to the shore, say.)
		if (go.target == null || go.status != Status.MOVING || hands.breaking() != null || go.route != null && go.route.zone || go.locked) {
			return;
		}
		BlockPos here = bot.blockPosition();
		double distance = remaining(here);
		boolean nearest = distance < go.trip.bestDistance - 0.5;
		// Somewhere it hasn't been, it isn't going round and round: the way may lead off from the target for long
		// (LP10, ended half way along the only one there was). Of six trips this ended in the soaks, four were on their way.
		if (!onErrand() && go.trip.comeSomewhereNew(here, nearest)) {
			go.trip.ticksWithoutProgress = 0;
		}
		if (nearest) {
			go.trip.bestDistance = distance;
			go.trip.ticksWithoutProgress = 0;
			go.trip.recoveries = 0;
			if (go.trip.minLevel > 0 && distance < go.trip.escalatedAtDistance - 16) {
				go.trip.minLevel = 0; // well past the obstacle: back to cheap small searches
			}
		} else if (++go.trip.ticksWithoutProgress > Budgets.Watchdog.NO_PROGRESS_TICKS + (go.route == null ? 0 : go.route.planned)) {
			if (go.trip.minLevel < go.levels.length - 1) {
				// Probably circling in a dead end the small window can't see out of: think bigger.
				go.trip.minLevel++;
				go.trip.escalatedAtDistance = distance;
				go.trip.ticksWithoutProgress = 0;
				replan("太久没靠近目标，扩大搜索范围");
			} else {
				fail(Why.MISHAP, "用最大搜索范围也没能靠近目标，可能在原地绕圈");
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
		if (travel == null || !go.target.equals(travelTarget) || go.horizontalOnly != travelHorizontal) {
			travel = new TravelEstimate(bot.level(), bot.getInventory(), go.mode, go.target, go.horizontalOnly);
			travelTarget = go.target;
			travelHorizontal = go.horizontalOnly;
		}
		return travel.ticks(here) * go.mode.speed();
	}

	/** If the bot hasn't moved at all (and isn't mining), drop to the ground and plan again. */
	private void watchdog() {
		Vec3 now = bot.position();
		// Waiting at the end of a stretch for the next, planned while it walked: that's thinking, as
		// for any other search (which never gets here). Taken for stuck, the half-done next stretch
		// was thrown away after 2 seconds and planned again from nothing, and it stood there longer:
		// in a real world, at the end of every stretch of a long trip (each search costs seconds there).
		// Same for a breath the plan stops for (Doing.Kind.BREATHE): still on purpose, till the air is
		// full, up to 75 ticks from empty; a wait that never ends is still caught by its own time
		// (stepTimedOut). Taken for stuck, it planned again half way through the breath.
		boolean breathing = doing() != null && doing().kind() == Doing.Kind.BREATHE;
		if (hands.breaking() != null || now.distanceToSqr(lastPosition) > 1e-6 || routes.waitingForLookahead() || breathing) {
			lastPosition = now;
			frozenTicks = 0;
			return;
		}
		if (++frozenTicks < Budgets.Watchdog.FROZEN_TICKS) {
			return;
		}
		frozenTicks = 0;
		if (++go.trip.recoveries > Budgets.Watchdog.MAX_RECOVERIES) {
			fail(Why.MISHAP, "在 " + feet().toShortString() + " 卡住，动不了");
			return;
		}
		replan("原地 2 秒没动，自我恢复（" + frozenAt(now) + "）");
		body.settleToGround();
	}

	/** What it was at when it stood still (for the log: which step, where, on what). */
	private String frozenAt(Vec3 now) {
		StringBuilder s = new StringBuilder();
		if (go.route != null && !go.route.over()) {
			PathStep st = go.route.step();
			s.append("第 ").append(go.route.index + 1).append('/').append(go.route.steps.size()).append(" 步 ").append(st.name())
					.append(' ').append(st.from().toShortString()).append(" → ").append(st.to().toShortString());
			if (doing() != null && doings.size() > 1) {
				s.append("，做到第 ").append(this.now + 1).append('/').append(doings.size()).append(" 件：").append(doing().kind()).append(' ').append(doing().at().toShortString());
			}
		} else {
			s.append("没有路线");
		}
		BlockPos feet = BlockPos.containing(now);
		s.append(String.format(java.util.Locale.ROOT, "；在 %.2f, %.2f, %.2f", now.x, now.y, now.z))
				.append("，脚 ").append(bot.level().getBlockState(feet).getBlock().getName().getString())
				.append("，脚下 ").append(bot.level().getBlockState(feet.below()).getBlock().getName().getString())
				.append(body.isGrounded() ? "，着地" : "，没着地").append(body.isInWater() ? "，在水里" : "")
				.append(bot.isUsingItem() ? "，在用手里的东西" : "").append(go.status == Status.MOVING ? "" : "，状态 " + go.status);
		return s.toString();
	}

	void fail(Why why, String reason) {
		go.trip.why = why;
		bot.log("移动失败：" + reason);
		com.vale.helperbot.trace.Trace.event(bot, "move.fail", "reason", reason, "at", feet(), "target", go.target, "recoveries", go.trip.recoveries,
				"emptyPlans", go.trip.emptyPlans, "refusedDigs", go.trip.refusedDigs, "why", why, "minLevel", go.trip.minLevel,
				"bestDistance", go.trip.bestDistance);
		hands.abortBreaking();
		go.failReason = reason;
		go.status = Status.FAILED;
		go.route = null;
		go.wantsBlocks = false;
		resetStep();
	}

	void resetStep() {
		stepTicks = 0;
		doings = null;
		now = 0;
		pillarJumps = 0;
		resetDoing();
	}

	private void resetDoing() {
		hands.resetAttempts();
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

	// ---- learning from collisions -------------------------------------------------------

	int blockedTicks;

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

	void nextStep() {
		String off = checkStep();
		Route route = go.route;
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
			go.toWalk.remove(st.from().asLong());
			route.index++;
		}
		resetStep();
	}

	// ---- borrowed from Baritone: step timeout, checking ahead, sticking to the route ------

	/**
	 * For the log: where it is in the plan, as the plan saw it (the step, the breath it expected at
	 * its start and end, its ticks planned and spent so far), or null if it's not following one.
	 * Where the real breath falls well short, the plan's picture of what moving costs is off.
	 */
	public String planAirNote() {
		if (go.route == null || go.route.over()) {
			return null;
		}
		Route route = go.route;
		PathStep s = route.step();
		int before = route.index > 0 ? route.air.get(route.index - 1) : -1;
		return "第 " + (route.index + 1) + "/" + route.steps.size() + " 步（" + s.name() + (!s.digs() ? "" : "，要挖 " + s.toBreak().size() + " 块")
				+ "）计划开始时 " + (before >= 0 ? before + " 刻" : "?") + "、结束时 " + route.air.get(route.index) + " 刻，计划用 "
				+ String.format(java.util.Locale.ROOT, "%.0f", route.ticks.get(route.index)) + " 刻、已用 " + (bot.tickCount - stepBegan) + " 刻";
	}

	/** For the test scenes: told of every step as it's done, the ticks planned and taken, and what each thing in it took (see PathStep#doings). */
	public static StepTap stepTap;

	public interface StepTap {
		void done(PathStep step, double planned, int took, int[] each);
	}

	/** When the current step began (for planAirNote). */
	private int stepBegan;

	/**
	 * The step just done, held against what the plan took the world to be after it: the head out of the water
	 * where it said so, the blocks it dug dry where it said so. Says how they differ, for the record (the log and
	 * the trace), or null; does nothing about it (the breathing layer and the next steps see to the bot).
	 */
	private String checkStep() {
		if (go.route == null || go.route.over()) {
			return null;
		}
		LocalPathfinder.Expect expect = go.route.expect.get(go.route.index);
		PathStep st = go.route.step();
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
		bot.log("和计划不一样（第 " + (go.route.index + 1) + "/" + go.route.steps.size() + " 步 " + st.name() + "）：" + off);
		return off.toString();
	}
	/** Ticks spent on the current step. */
	private int stepTicks;

	/** That's the way from now on; {@code zone}: see {@link Route#zone}. */
	void adopt(LocalPathfinder.Result result, boolean zone) {
		if (com.vale.helperbot.trace.Trace.on()) {
			double total = 0;
			for (double t : result.ticks()) {
				total += t;
			}
			com.vale.helperbot.trace.Trace.event(bot, "move.route", "steps", result.steps().size(), "reaches", result.reachesGoal(), "ticks", total,
					"end", result.steps().isEmpty() ? null : result.steps().get(result.steps().size() - 1).to(), "work", result.work());
		}
		go.trip.nothing = null;
		follow(new Route(result, go.goal, zone)); // (a goal changed since the search began cancels it: see retarget, replan)
	}

	/**
	 * The route in hand still goes there, and it's off it (pushed, fallen, back from a fight): on from here, if a step to come sets off
	 * from here; else back onto it wherever that gets there soonest (see RouteSearch#startRejoin). The whole way over again takes
	 * seconds on a slow machine, standing there, and is asked for only if there's no way back.
	 */
	private void offRoute() {
		java.util.Map<BlockPos, Integer> joins = go.route.joins(bot.level());
		Integer on = joins.get(feet());
		com.vale.helperbot.trace.Trace.event(bot, "move.off", "at", feet(), "should", go.route.at(), "step", go.route.index, "of", go.route.steps.size(), "joins", joins.size(), "on", on);
		hands.abortBreaking();
		resetStep();
		if (on == null) {
			routes.startRejoin(joins);
			return;
		}
		go.route.index = on;
		stepBegan = bot.tickCount;
	}

	/** Back onto the route in hand by this way, and on from step {@code on} of it. */
	void rejoin(LocalPathfinder.Result back, int on) {
		bot.log("走 " + back.steps().size() + " 步接回原来的路（第 " + (on + 1) + "/" + go.route.steps.size() + " 步）");
		com.vale.helperbot.trace.Trace.event(bot, "move.rejoin", "steps", back.steps().size(), "on", on, "of", go.route.steps.size());
		follow(go.route.after(back, on));
	}

	private void follow(Route route) {
		go.route = route;
		stepBegan = bot.tickCount;
		doings = null;
		now = 0;
		go.toWalk.clear();
		for (PathStep s : route.steps) {
			go.toWalk.add(s.from().asLong());
			go.toWalk.add(s.to().asLong());
		}
	}

	/** It's there, with this left to mine from where it stands (null: nothing). */
	void arrived(List<BlockPos> work) {
		go.status = Status.ARRIVED;
		go.work = work;
		go.route = null;
		com.vale.helperbot.trace.Trace.event(bot, "move.arrived", "at", feet(), "target", go.target);
	}

	/**
	 * Whatever the reason a step is stuck (and there are endless ones), it shows as taking far
	 * longer than planned: give up on it, keep away from where it was going for a while, plan
	 * again. A catch-all next to the specific checks (blocked, frozen, fell off the path).
	 */
	private boolean stepTimedOut(PathStep step) {
		if (bot.isUsingItem()) {
			return false; // waiting for the hands (see executeStep), not stuck
		}
		double expected = go.route.ticks.get(go.route.index);
		if (++stepTicks <= expected + Budgets.Watchdog.STEP_TIMEOUT_EXTRA) {
			return false;
		}
		giveUpOn(step);
		replan("这一步比预计慢太多（预计 " + (int) expected + " 刻，已用 " + stepTicks + " 刻），换条路");
		return true;
	}

	/**
	 * Check the next few steps against the world as it is now: sand fell in, water flowed in,
	 * someone built or dug there. Plan again right away instead of walking up to it first. Only up
	 * to the first step that changes the world itself: the ones after it count on that change.
	 */
	private boolean aheadChanged() {
		Route route = go.route;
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
						replan("前方第 " + (i - route.index) + " 步要挖的方块现在不能挖了");
						return true;
					}
				}
				return false;
			}
			if (Double.isNaN(Foothold.footing(level, s.to()))) {
				replan("前方第 " + (i - route.index) + " 步走不通了（那里变了）");
				return true;
			}
		}
		return false;
	}


	void replan(String why) {
		bot.log("重新规划：" + why);
		com.vale.helperbot.trace.Trace.event(bot, "move.replan", "why", why, "at", feet(), "step", go.route == null ? null : go.route.index, "of", go.route == null ? null : go.route.steps.size());
		dropRoute();
	}

	/**
	 * This step went wrong. Whatever the reason, the same step from the same place going wrong again and again
	 * (e.g. in a waterfall: plan one step up, it fails, plan the same step...) means the plan's
	 * picture of it is wrong: keep out of where it leads for a while, so the next plan
	 * finds another way. True: that's now. (Null, past the last one: nothing to go wrong.)
	 */
	private boolean wentWrong(PathStep step) {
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

	/** The way in hand is no use any more, nor any search under way. */
	private void dropRoute() {
		if (go.route != null) {
			wentWrong(go.route.step());
		}
		hands.abortBreaking();
		go.route = null;
		routes.cancelSearches();
		go.replanRequested = false;
		resetStep();
	}

	// ---- waiting for building blocks, and lending to the restock reflex ------------------

	/**
	 * No way but perhaps by building, and too few blocks to build it: the movement waits, and the
	 * restock reflex (see BotPlayer#restock) tops up from the ground around through the gathering task,
	 * then gives the movement back (see {@link #restocked}).
	 */
	public boolean wantsBlocks() {
		return go.wantsBlocks;
	}

	/** The reflex found no ground in reach to dig: as good as trying and getting none. */
	public void noBlocksAround() {
		go.wantsBlocks = false;
		if (lookedEnough()) {
			fail(go.wholeForBlocks ? Why.SHORT_OF_BLOCKS : Why.MISHAP, "没有路可走，附近也挖不到可以用来搭路的方块");
		}
	}

	/** Waiting for blocks, if building might give a way (see {@link #wantsBlocks}). False if not worth it. */
	boolean askForBlocks() {
		// Only for the task itself: the restock is what would answer, and it'd wait on this (they waited on each other).
		if (holder() != BotPlayer.Layer.TASK || body.isInWater() || body.inLava() || BuildingBlocks.stocked(bot.getInventory())) {
			return false;
		}
		com.vale.helperbot.trace.Trace.event(bot, "move.wantsBlocks", "target", go.target, "from", feet(), "has", BuildingBlocks.count(bot.getInventory()));
		go.wantsBlocks = true;
		return true;
	}

	/**
	 * Between steps on firm ground of the world's own (not out on a bridge or pillar it laid), nothing
	 * being dug, dived for, fought over or walked out of a zone: the restock may borrow it. Halfway across a chasm
	 * the restock went off digging, from its own bridge.
	 */
	public boolean mayLend() {
		boolean may = holder() == BotPlayer.Layer.TASK && hands.breaking() == null
				&& body.isGrounded() && !body.isInWater() && !onOwnBlocks()
				&& go.wayTargets == null && go.leaving == null && !(go.route != null && go.route.zone);
		// (Walking on it's never between two steps by itself: it stops after this one, and is asked again.)
		stopAfterStep = may && underWay;
		return may && !underWay && now == 0;
	}

	/** Out on a bridge or pillar of its own: no restock from here (see {@link #mayLend}). */
	public boolean onOwnBlocks() {
		return hands.laid(feet().below());
	}

	/**
	 * The restock is over, and the task has its movement back (see {@link #giveBack}): was it waiting for blocks, now it has some, or
	 * none are to be had, as if it had tried itself (see {@link #noBlocksAround}).
	 */
	public void restocked(boolean gotBlocks) {
		if (!go.wantsBlocks) {
			return;
		}
		if (gotBlocks) {
			go.wantsBlocks = false;
			go.trip.emptyPlans = 0;
		} else {
			// (Went for some and got none: that ground is out of reach now, it may find other. So never by asking the same.)
			go.trip.nothing = null;
			noBlocksAround();
		}
	}

	public Mode mode() {
		return go.mode;
	}

	// ---- a step's doings, one after another ----------------------------------------------

	/** What it's at in the step in hand, or null: no step. */
	private Doing doing() {
		if (go.route == null || go.route.over()) {
			return null;
		}
		if (doings == null) {
			doings = go.route.step().doings();
			took = new int[doings.size()];
			nowBegan = stepBegan;
		}
		return now < doings.size() ? doings.get(now) : null;
	}

	/** The floor is dug out, and falling is what the step says comes next: no accident, and its own to do. */
	private boolean fallsNext() {
		if (doing() == null || go.wantsBlocks || go.wayTargets != null || go.question != null || go.search != null) {
			return false;
		}
		int next = now;
		while (next < doings.size() - 1 && doer(doings.get(next)).already(this, doings.get(next))) {
			next++;
		}
		return doings.get(next).kind() == Doing.Kind.FALL;
	}

	private void executeStep(PathStep step) {
		// Dropped below both ends of this step (the floor was dug out from under us): on
		// from where we are instead of jumping at a ledge that's no longer within reach.
		if (bot.getY() < Math.min(step.from().getY(), step.to().getY()) - 0.6 && !body.isInWater()) {
			hands.abortBreaking();
			resetStep(); // (then it's off the route: see #goOn)
			return;
		}
		Doing d = doing();
		if (!underWay) {
			// Sand came down into one it had dug: that too (the plan has the time for it, see LocalPathfinder.Doings).
			for (int i = now - 1; i >= 0 && doings.get(i).kind() != Doing.Kind.LAY; i--) {
				if (!doer(doings.get(i)).already(this, doings.get(i))) {
					now = i;
				}
			}
			while ((d = doing()) != null && doer(d).already(this, d)) {
				done(Math.max(nowBegan, bot.tickCount - 1)); // (the tick before: this one goes to what's next)
			}
		}
		Doer who = doer(d);
		// Taking out a tool or a block ends a meal, and it starts over: it ate one apple nine times
		// through a tunnel. Walking goes on while it eats, the hands wait.
		if (bot.isUsingItem() && who.needsHands(this)) {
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
		if (who.tick(this, step, d)) {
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
		hands.abortBreaking(); // (a block that went some other way than by its hand)
		resetDoing();
		body.verticalVelocity = 0; // (where that leaves it is where it stops: what's next starts from rest)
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
					m.fail(Why.MISHAP, "路上要挖的格子 " + m.go.trip.refusedDigs + " 次都挖不了（最后是 " + d.at().toShortString() + "）");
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
				throw new IllegalStateException("步子里的 " + kind + " 没有人做（MovementController.DOERS）");
			}
		}
	}

	private static Doer doer(Doing d) {
		return DOERS.get(d.kind());
	}

	// ---- movement -----------------------------------------------------------------------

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
				replan("这一步的落脚点没了");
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
		BlockPos here = feet();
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
				learnObstacle(bot.getBoundingBox().move(mx, my, mz));
				replan("游泳时被挡住");
				return false;
			}
		}
		return Math.abs(bot.getX() - tx) < 1e-3 && Math.abs(bot.getZ() - tz) < 1e-3 && Math.abs(bot.getY() - ty) < 1e-3;
	}

	/** See {@link Body#fall}. */
	void fall() {
		body.fall(go.status == Status.ARRIVED);
	}

	public boolean isInWater() {
		return body.isInWater();
	}

	public boolean inLava() {
		return body.inLava();
	}

	/** One tick of getting out of lava (see {@link Body#leaveLava}). */
	public void leaveLava(com.vale.helperbot.path.LavaExit.Step step) {
		body.leaveLava(step);
		body.trackFallDamage();
		bot.setOnGround(body.isGrounded());
	}

	/** Out of the lava, and it stays out: standing on something, or in water. Only up level with the shore, it would slide back in (BB9). */
	public boolean isOut() {
		return !body.inLava() && body.isSupported();
	}

	private void showPath() {
		if (go.route == null) {
			return;
		}
		for (int i = go.route.index; i < go.route.steps.size(); i++) {
			PathStep step = go.route.steps.get(i);
			BlockPos p = step.to();
			bot.level().sendParticles(ParticleTypes.END_ROD, p.getX() + 0.5, p.getY() + 0.2, p.getZ() + 0.5, 1, 0, 0, 0, 0);
			for (BlockPos b : step.toBreak()) {
				bot.level().sendParticles(ParticleTypes.FLAME, b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5, 1, 0, 0, 0, 0);
			}
			if (step.place() != null) {
				BlockPos b = step.place();
				bot.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5, 2, 0.2, 0.2, 0.2, 0);
			}
		}
	}
}
