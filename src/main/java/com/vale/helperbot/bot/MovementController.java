package com.vale.helperbot.bot;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.guard.ZoneExit;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Escape;
import com.vale.helperbot.path.BuildingBlocks;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

import java.util.List;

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
		/**
		 * Something on the way, or no luck looking: going round in circles, stuck, digs that wouldn't go, a search for the quickest of many
		 * (see {@link #goToAny}) stopped at its limit. It says nothing of the place.
		 */
		MISHAP
	}


	final BotPlayer bot;
	/** Which search to run, and what to make of it (see RouteSearch). */
	final RouteSearch routes;
	/** Moving the body by vanilla's rules (see Body). */
	final Body body;
	/** Mining and placing, the hands of the bot (see Hands). */
	final Hands hands;
	/** The body a tick at a time, for a fight (see Steering). */
	final Steering steering;
	/** Is it getting there (see Headway). */
	final Headway headway;
	/** The step in hand, till it's done (see StepInHand). */
	final StepInHand inHand;
	/** What it's at, all of it (see Going): the task's, or that of whoever has borrowed it (see {@link #borrow}). */
	Going go = new Going(Mode.DEFAULT);

	/** Someone waits for it to stand between two steps (see {@link #mayLend}): it stops at the end of this one. */
	private boolean stopAfterStep;


	MovementController(BotPlayer bot) {
		this.bot = bot;
		this.routes = new RouteSearch(this);
		this.body = new Body(bot);
		this.hands = new Hands(bot);
		this.steering = new Steering(this);
		this.headway = new Headway(this);
		this.inHand = new StepInHand(this);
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
		headway.newTrip();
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

	/**
	 * The last whole search had that place in its box: a no from it was about it too. Of many, the furthest may be left out (see RouteSearch#box);
	 * not by {@link #findWay}, which takes in all it's asked about.
	 */
	public boolean searched(BlockPos at) {
		return go.searchedBox == null || go.searchedBox.holds(go.searchFrom, at);
	}

	/** Near enough, and loaded, to be gone to by the whole way or not at all (see {@link #goTo}). */
	public boolean inSight(BlockPos at) {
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
	 * To whichever of these it has soonest, the way there and what there is to do once there (see PathGoal#withLeft): one whole
	 * search for all of them (see {@link #goTo}; they're all {@link #inSight}). It doesn't wait to be told to set off; which one it's
	 * off to, {@link #wayReaches} says once {@link #findingWay} is over, and that one is then to be {@link #settle settled} on.
	 *
	 * @param anyOf where each target can be got at from
	 */
	public void goToAny(List<BlockPos> targets, PathGoal anyOf, Mode mode) {
		BlockPos from = feet();
		goTo(anyOf, targets.stream().min(java.util.Comparator.comparingDouble(from::distSqr)).orElse(from), mode);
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
		goToAny(targets, anyOf, mode);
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

	/** Of several ({@link #goToAny}, {@link #findWay}), which one it gets to isn't known yet. */
	public boolean findingWay() {
		return go.status == Status.MOVING && go.wayOut == null;
	}

	/** Where the way to one of several comes out; null: there's none, or not known yet. */
	public BlockPos wayEnd() {
		return go.wayOut == null ? null : go.wayOut.at();
	}

	/** The route {@link #findWay} found is the whole search's, the quickest there is; not the flood's, the first it came to (see RouteSearch#endWay). */
	public boolean wayQuickest() {
		return go.wayDug;
	}

	/**
	 * Which of {@code targets} that way gets to: one whose goal holds where it comes out, of several the one with the least left to do from
	 * there (see PathGoal#extraWork), and of those the nearest to there; null if none. Asked of the world as the way leaves it, what's to be mined from
	 * there mined (see LocalPathfinder.Result#end): a buried one doesn't hold before.
	 */
	public <T> T wayReaches(java.util.Collection<T> targets, java.util.function.Function<T, PathGoal> goal, java.util.function.Function<T, BlockPos> place) {
		Going.WayOut out = go.wayOut;
		return out == null ? null : targets.stream().filter(t -> goal.apply(t).test(out.world(), out.at(), out.floor()))
				.min(java.util.Comparator.<T>comparingDouble(t -> goal.apply(t).extraWork(out.world(), out.at(), out.floor()))
						.thenComparingDouble(t -> place.apply(t).distSqr(out.at()))).orElse(null);
	}

	/** That's where the way comes out that this search found. */
	void comesOut(LocalPathfinder.Result found) {
		go.wayOut = new Going.WayOut(found.steps().isEmpty() ? feet() : found.steps().get(found.steps().size() - 1).to(), found.floor(), found.end());
	}

	/** Of what {@link #goToAny} or {@link #findWay} looked for, the one the route leads to: the rest is no longer the goal. */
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
		inHand.resetStep();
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
		Doing d = inHand.underWay() ? inHand.doing() : null;
		return hands.breaking() == null && body.isSupported() && (!inHand.underWay() || d != null && (d.kind() == Doing.Kind.WALK || d.kind() == Doing.Kind.SWIM));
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
	record Borrowed(BotPlayer.Layer by, Going was, BlockPos at) {
	}

	/** The last taken first. Whoever is more urgent takes it from whoever has it, and has given it back before they get their turn again. */
	private final java.util.ArrayDeque<Borrowed> borrowed = new java.util.ArrayDeque<>();

	/** What it was at as whoever has it now took it; null: nobody has. */
	Borrowed lent() {
		return borrowed.peek();
	}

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
		inHand.resetStep();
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
		boolean falls = !inHand.underWay() && !body.isSupported();
		if (falls && !inHand.fallsNext()) {
			hands.abortBreaking();
			inHand.resetStep();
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
		inHand.tickLeft = 1;
		if (!goOn(falls)) {
			return;
		}
		headway.watchdog();
		headway.checkProgress();
		if (bot.isDebugPath() && bot.tickCount % 10 == 0) {
			showPath();
		}
	}

	/**
	 * On with the route: between two steps, whether it's there by now and which way it goes on; then a tick of the
	 * step, and what that leaves of the tick on again (see {@link StepInHand#tickLeft}). False: it didn't come to a step,
	 * being there, or thinking.
	 */
	private boolean goOn(boolean falls) {
		boolean atStepBoundary = inHand.between() && !falls && hands.breaking() == null;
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
				} else if (headway.wentWrong(go.route.step())) {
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
			// ahead is still checked by Headway#aheadChanged.) The way up is different: the world there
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
			if (headway.stepTimedOut(step) || headway.aheadChanged()) {
				return false;
			}
			Route route = go.route;
			inHand.executeStep(step);
			routes.advanceLookahead();
			if (go.route == route && route.step() != step && inHand.tickLeft > 1e-3) {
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
		inHand.resetStep();
	}

	// ---- the route taken up, left and got back onto --------------------------------------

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
		if (result.reachesGoal() && !zone) { // (through a protected area it may be out of it that it gets, see RouteSearch#startZoneSearch)
			comesOut(result);
		}
		follow(new Route(result, feet(), go.goal, zone)); // (a goal changed since the search began cancels it: see retarget, replan)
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
		inHand.resetStep();
		if (on == null) {
			routes.startRejoin(joins);
			return;
		}
		go.route.index = on;
		inHand.begins();
	}

	/** Back onto the route in hand by this way, and on from step {@code on} of it. */
	void rejoin(LocalPathfinder.Result back, int on) {
		bot.log("走 " + back.steps().size() + " 步接回原来的路（第 " + (on + 1) + "/" + go.route.steps.size() + " 步）");
		com.vale.helperbot.trace.Trace.event(bot, "move.rejoin", "steps", back.steps().size(), "on", on, "of", go.route.steps.size());
		follow(go.route.after(back, on));
	}

	private void follow(Route route) {
		go.route = route;
		inHand.anotherRoute();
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
		if (go.wayOut == null) {
			go.wayOut = new Going.WayOut(feet(), floor(), bot.level()); // (there as it was, no search)
		}
		com.vale.helperbot.trace.Trace.event(bot, "move.arrived", "at", feet(), "target", go.target);
	}


	void replan(String why) {
		bot.log("重新规划：" + why);
		com.vale.helperbot.trace.Trace.event(bot, "move.replan", "why", why, "at", feet(), "step", go.route == null ? null : go.route.index, "of", go.route == null ? null : go.route.steps.size());
		dropRoute();
	}

	/** The way in hand is no use any more, nor any search under way. */
	private void dropRoute() {
		if (go.route != null) {
			headway.wentWrong(go.route.step());
		}
		hands.abortBreaking();
		go.route = null;
		routes.cancelSearches();
		go.replanRequested = false;
		inHand.resetStep();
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
		stopAfterStep = may && inHand.underWay();
		return may && inHand.between();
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

	// ---- what the body says, and what it does off its way --------------------------------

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
