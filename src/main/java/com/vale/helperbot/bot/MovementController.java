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
	Status status = Status.IDLE;
	private String failReason = "";
	PathGoal goal;
	BlockPos target;
	Mode mode = Mode.DEFAULT;
	boolean horizontalOnly;

	/** The route in hand reaches the goal it was planned for, {@link #pathGoal}: see {@link #routeReachesGoal}. */
	private boolean pathReachesGoal;
	/**
	 * The goal the route in hand was planned for. A new goal keeps the old route to go on with till a
	 * new one comes ({@link #retarget}), and the old one doesn't reach the new goal: see
	 * {@link #routeReachesGoal}.
	 */
	private PathGoal pathGoal;
	boolean replanRequested;

	/** This way's counts and memories (see Memory.Trip): a new goal, a new one. */
	Memory.Trip trip = new Memory.Trip();

	List<PathStep> path;
	int index;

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
	 * @param horizontalOnly the target's Y is unknown (a far-away biome): steer and measure
	 *                       progress by horizontal distance, so the bot doesn't climb or dig
	 *                       towards a made-up height
	 */
	public void goTo(PathGoal goal, BlockPos target, Mode mode, boolean horizontalOnly) {
		stop();
		this.leaving = null;
		this.goal = goal;
		this.target = target;
		this.mode = mode;
		this.locked = !horizontalOnly && inSight(target);
		routes.searchedNodes = 0;
		// Where it can't see yet it goes by the map, not towards a depth that may lie under the sea.
		this.horizontalOnly = !locked;
		this.status = Status.MOVING;
		this.trip = new Memory.Trip();
		this.trip.from = bot.blockPosition();
		this.trip.setOff(trip.from, target, mode.speed());
		this.frozenTicks = 0;
		this.goalWork = 0;
		com.vale.helperbot.trace.Trace.event(bot, "move.goto", "target", target, "mode", mode, "locked", locked, "horizontalOnly", this.horizontalOnly, "from", feet());
	}

	/** What it will do on arrival, in ticks: set right after going there (see Air.Profile#workTicks). */
	public void workAtGoal(double ticks) {
		goalWork = ticks;
	}

	private double goalWork;

	/**
	 * Going to something it knows the place of, and can see all the way to: a block, an item, an
	 * animal, a player nearby. It doesn't set off without the whole way (see RouteSearch#startLocked):
	 * yes or no, before the first step. Heading off a bit at a time towards a place it could not see
	 * took it to the sea bed, nearest the target by the crow, and nothing to dig there.
	 */
	boolean locked;
	/**
	 * Keeping up with something that moves, that it knows the place of and sees the way to (see
	 * {@link #follow}): the small window first, as fast as it gets, but only for a way that gets
	 * there. When the small window has none, the whole search, not the wider windows: a bit of the way
	 * in the hope of the rest, under water, dived on a breath for a squid that had gone deeper, came up
	 * for air, and dived again, and the small windows never proved it out of reach.
	 */
	boolean tracking;

	/**
	 * Hold the search of the {@link #goTo} just called to what's left of what the caller has to spend
	 * here: one budget for all it tries in one place, so a place with nothing to be had costs the same
	 * however many targets there are.
	 */
	public void limitSearch(int nodes) {
		trip.lockNodes = Math.max(1, nodes);
	}

	/** Nodes the last whole search went through, both times if it looked twice (see RouteSearch#lookWider). */
	public int searchedNodes() {
		return routes.searchedNodes;
	}

	boolean inSight(BlockPos at) {
		BlockPos from = feet();
		return Math.abs(at.getX() - from.getX()) <= Budgets.Movement.LOCK_RANGE && Math.abs(at.getZ() - from.getZ()) <= Budgets.Movement.LOCK_RANGE
				&& bot.level().getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null;
	}

	/**
	 * Keep up with something that moves, close by, once it knows it can get there (see {@link #locked}):
	 * the small window, again and again, as it drifts or runs, where that gets there; where it doesn't,
	 * the whole search (see {@link #tracking}). A whole search each time would have it stand and think
	 * while the thing got away.
	 */
	public void follow(PathGoal goal, BlockPos target, Mode mode) {
		goTo(goal, target, mode);
		locked = false;
		horizontalOnly = false;
		tracking = true;
	}

	/**
	 * The trip failed less than Budgets.Movement STUCK_BLOCKS from where it set off: it never got going.
	 * Whatever the reason, it's where it stands that says no, as likely as where it was going (see task/Stuck).
	 */
	public boolean failedWhereItSetOff() {
		return status == Status.FAILED && trip.from != null && bot.blockPosition().distManhattan(trip.from) < Budgets.Movement.STUCK_BLOCKS;
	}

	/** Why the trip failed; null: it hasn't. (Stopped by someone, it's no trip any more: see {@link Status#IDLE}.) */
	public Why whyFailed() {
		return status == Status.FAILED ? trip.why : null;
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
		routes.wayEnd = null;
		routes.wayWorld = null;
		routes.wayTargets = targets;
		routes.wayDug = false;
		com.vale.helperbot.trace.Trace.event(bot, "move.findway", "targets", targets);
	}

	/**
	 * Still finding out, by the whole search, whether it can get there at all (no route yet). Re-aimed
	 * in the meantime it drops to the small windows, which never prove anything: a spider shuffling
	 * about a sealed cave was never out of reach, only chased till the time ran out, hunt after hunt.
	 */
	public boolean deciding() {
		return locked && path == null && status == Status.MOVING;
	}

	public boolean findingWay() {
		return routes.wayTargets != null;
	}

	/** Where the route {@link #findWay} found comes out. */
	public BlockPos wayEnd() {
		return routes.wayEnd;
	}

	/** That route is the whole search's, the quickest there is; not the flood's, the first it came to (see RouteSearch#endWay). */
	public boolean wayQuickest() {
		return routes.wayDug;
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
		net.minecraft.world.level.BlockGetter world = routes.wayWorld != null ? routes.wayWorld : bot.level();
		return targets.stream().filter(t -> goal.apply(t).test(world, end))
				.min(java.util.Comparator.comparingDouble(t -> place.apply(t).distSqr(end))).orElse(null);
	}

	/** Of what {@link #findWay} looked for, the one the route leads to: the rest is no longer the goal. */
	public void settle(PathGoal goal, BlockPos target) {
		boolean routeFor = pathGoal == this.goal; // the route was planned for what it looked for, and leads to this one
		this.goal = goal;
		this.target = target;
		if (routeFor) {
			pathGoal = goal;
		}
	}

	/** Walk out of the protected area it's in, by the nearest way that leads out. */
	public void leaveZone(ZoneExit exit, Mode mode) {
		// Anywhere out (see PathGoal#anywhereFrom), the flood's blocks off at the least: priced to the
		// nearest chunk out alone, out a few blocks to the side of it was priced as the way to it (Z6, 35
		// ticks where it was out already).
		goTo(PathGoal.anywhereFrom((w, p, floor) -> exit.outside(w, p), exit::blocksOut), exit.nearestOutside(feet()), mode);
		locked = false;
		horizontalOnly = false;
		leaving = exit;
		com.vale.helperbot.trace.Trace.event(bot, "move.leavezone", "target", target);
	}

	/** Changes the destination; the current step finishes, then a new plan is made. */
	public void retarget(PathGoal goal, BlockPos target) {
		this.goal = goal;
		this.target = target;
		this.locked = false;
		this.horizontalOnly = false;
		this.tracking = true;
		this.replanRequested = true;
		routes.cancelSearches();
		routes.cancelQuestion();
		trip.bestDistance = Double.MAX_VALUE;
	}

	/** Same, for somewhere new it hasn't made sure of yet (a player who moved on): see {@link #locked}. */
	public void redirect(PathGoal goal, BlockPos target) {
		retarget(goal, target);
		trip.setOff(bot.blockPosition(), target, mode.speed());
		locked = inSight(target);
		horizontalOnly = !locked;
	}

	public void stop() {
		hands.abortBreaking();
		work = null;
		paused = false;
		locked = false;
		tracking = false;
		engaged = false;
		ignoreAir = false;
		airRequested = false;
		toWalk.clear(); // a new destination: the old route means nothing
		status = Status.IDLE;
		path = null;
		routes.cancelSearches();
		routes.cancelQuestion();
		replanRequested = false;
		routes.wayTargets = null;
		goal = null;
		target = null;
		wantsBlocks = false;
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
		return status == Status.ARRIVED && bot.getPose() == net.minecraft.world.entity.Pose.SWIMMING && bot.fitsStanding()
				? Status.MOVING : status;
	}

	/**
	 * What the plan left to mine from where it arrived, in that order, for the goal to hold (see
	 * PathGoal#toClear): checked by the search like every dig on the way, mined by the task (what with,
	 * and what comes out of it, is the task's to say). Null if nothing, or not arrived.
	 */
	public List<BlockPos> work() {
		return status == Status.ARRIVED ? work : null;
	}

	/** See {@link #work()}: the plan's, kept till another plan or destination. */
	List<BlockPos> work;

	/** Where it's going, or went last (null if nowhere yet): for the soak runs' captures. */
	public BlockPos target() {
		return target;
	}

	public String failReason() {
		return failReason;
	}

	public String describe() {
		return switch (status) {
			case IDLE -> "待命";
			case ARRIVED -> "已到达";
			case FAILED -> "失败：" + failReason;
			case MOVING -> routes.search != null ? "思考中（搜索范围 ±" + routes.search.limits().radiusXZ() + " 格）"
					: wantsBlocks ? "方块不够，等补方块（现有 " + BuildingBlocks.count(bot.getInventory()) + "）"
					: hands.breaking() != null ? "正在挖 " + hands.breaking().toShortString()
					: path == null ? "规划路线中" : "移动中（第 " + (index + 1) + "/" + path.size() + " 步）";
		};
	}

	/**
	 * Off the middle of its cell: a step back towards it, true while it's on its way. For putting
	 * something down beside it: shuffled off the middle, its own body was in the cell it put it in
	 * ("someone or something in the way": itself, U2).
	 */
	public boolean recentre() {
		return status != Status.MOVING && body.recentre();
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

	private boolean paused;

	/**
	 * Freeze whatever it's doing (e.g. to fight back): stop mining, keep the destination. Gravity
	 * still applies. {@link #resume()} picks the route up again from wherever it is then.
	 */
	public void pause() {
		if (!paused) {
			paused = true;
			hands.abortBreaking();
			hands.forgetTarget();
		}
	}

	public boolean isPaused() {
		return paused;
	}

	public void resume() {
		resume("战斗结束，继续原来的路线");
	}

	/** Same, with why it was paused (for the log). */
	public void resume(String why) {
		if (paused) {
			paused = false;
			if (status == Status.MOVING) {
				replan(why);
			}
		}
	}

	// ---- chasing in a fight, then back to the task -------------------------------------

	boolean engaged;
	/** What the task had it doing, while a chase or a breath has it (see {@link #engage}, {@link TaskState}). */
	private TaskState saved;

	/**
	 * All the task's own movement is, for whoever borrows it (a chase or a breath, see {@link #engage};
	 * the restock, see {@link #lend}) to put by and give back whole: where to and how, how its way was
	 * getting on (the nearest it had been and how long since, the recoveries, how wide the windows had
	 * gone, the searches that found nothing in a row), what a whole search found, and a search asked
	 * from a place, if one is out (see RouteSearch#question). One list for all of
	 * them: each kept its own, and what one left out was started again from nothing every time. The
	 * watchdog's, left out of the chase's: a way going nowhere in a sea cave, cut short by a breath
	 * every 20-odd seconds, never reached the 20 seconds that end it (WB5); the searches that found
	 * nothing, left out too, and two in a row never came (WB4). A task's state that's new goes here.
	 */
	record TaskState(PathGoal goal, BlockPos target, Mode mode, Status status, boolean horizontalOnly, boolean locked,
					 boolean tracking, double goalWork, Memory.Trip trip, RouteSearch.Question question) {
	}

	/** The task's movement, put by (see {@link TaskState}); a question out on the breath goes with it. */
	private TaskState capture() {
		TaskState s = new TaskState(goal, target, mode, status, horizontalOnly, locked, tracking, goalWork, trip.copy(), routes.putBy());
		return s;
	}

	/** Back to the task's movement as it was put by (see {@link TaskState}). */
	private void restore(TaskState s) {
		goal = s.goal();
		target = s.target();
		mode = s.mode();
		status = s.status();
		horizontalOnly = s.horizontalOnly();
		locked = s.locked();
		tracking = s.tracking();
		goalWork = s.goalWork();
		trip = s.trip().copy(); // a copy again: the same state may be taken back twice
		routes.cancelQuestion();
		routes.question = s.question();
	}

	/**
	 * Go somewhere for a fight (e.g. to get at a skeleton), remembering the task's own
	 * destination, which {@link #disengage()} restores. Calling it again just re-aims.
	 */
	public void engage(PathGoal chaseGoal, BlockPos chaseTarget) {
		engage(chaseGoal, chaseTarget, "追击");
	}

	/** Same, with what it's going there for (for the log). */
	public void engage(PathGoal chaseGoal, BlockPos chaseTarget, String why) {
		paused = false;
		if (!engaged) {
			com.vale.helperbot.trace.Trace.event(bot, "move.engage", "why", why, "target", chaseTarget);
			engaged = true;
			saved = capture();
			locked = false;
			toWalk.clear();
			goal = chaseGoal;
			target = chaseTarget;
			horizontalOnly = false;
			tracking = true; // (not on the way up for air: see headForAir)
			status = Status.MOVING;
			trip.chaseStart();
			replan(why);
		} else if (status != Status.MOVING) {
			goal = chaseGoal;
			target = chaseTarget;
			status = Status.MOVING;
			replan(why);
		} else {
			retarget(chaseGoal, chaseTarget);
		}
	}

	public boolean isEngaged() {
		return engaged;
	}

	// ---- breath -------------------------------------------------------------------------

	/** Planning ignores air (on the way up for air: any way up will do). */
	boolean ignoreAir;
	/** The planner found nowhere to go on the air left: the breathing layer should take over. */
	boolean airRequested;

	/**
	 * Ticks the route in hand still takes, from the step it's on to its end, if that end is the goal;
	 * NaN if there's no such route. The plan's own word on how far it is (see BotPlayer#breathe).
	 */
	public double ticksLeftOnRoute() {
		if (!routeReachesGoal() || index > pathTicks.size()) {
			return Double.NaN;
		}
		double t = 0;
		for (int i = index; i < pathTicks.size(); i++) {
			t += pathTicks.get(i);
		}
		return t;
	}

	/**
	 * The route in hand goes to the goal as it is now: it reaches the goal it was planned for, and
	 * that's the goal now. Kept on after a new goal till a new route comes (see {@link #retarget}),
	 * the old one goes on being walked but says nothing of the new goal: what it had left was read as
	 * the way to air, a way up getting nearer was never as near, and was dropped (WB10).
	 */
	boolean routeReachesGoal() {
		return path != null && pathReachesGoal && pathGoal == goal;
	}

	/**
	 * The route in hand, as something to tell one from the next by (it's replaced, never changed, by a
	 * new plan): for whoever wants to look again at what each new one costs (see task/DropFetch).
	 */
	public Object route() {
		return path;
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
		boolean r = airRequested;
		airRequested = false;
		return r;
	}

	/**
	 * Head for the nearest place to breathe, by the normal planner (so it can go around an overhang, and dig its way out if the
	 * breathing layer lets it: see Hands#digOut), remembering what it was doing; {@link #disengage()} goes back to that.
	 */
	public void headForAir() {
		BlockPos f = feet();
		if (!ignoreAir) {
			life = 0;
		}
		ignoreAir = true; // read when it plans, next tick
		if (Double.isInfinite(escapeTicks())) {
			life = Air.life(bot);
		}
		// A cell whose head space is still a block to dig only counts if it won't be water once dug
		// (the goal sees the world as it is now, not as the path will leave it).
		// Anywhere to breathe (see PathGoal#anywhere): the place it heads for is only straight up, and
		// priced to there the estimate was "no way" by the air hole beside it, under bedrock (WB3).
		engage(PathGoal.anywhere((w, p, floor) -> Air.breathable(w, p)
				&& (Foothold.isPassable(w, p.above()) || !Air.floodsWhenDug(w, p.above()))),
				f.above(Math.max(2, body.waterAbove())), "去换气");
		// Anywhere to breathe, not a place: up the windows, whatever gets nearer (see BotPlayer#breathe).
		tracking = false;
	}

	/** Back to what the task was doing before the chase (re-planning from here if it was walking). */
	public void disengage() {
		if (!engaged) {
			return;
		}
		engaged = false;
		ignoreAir = false;
		toWalk.clear();
		restore(saved);
		saved = null;
		replan("战斗结束，回到原来的事");
	}

	void tick() {
		if (paused) {
			bot.setSprinting(false);
			body.fall(status == Status.ARRIVED);
			body.trackFallDamage();
			bot.setOnGround(body.isGrounded());
			return;
		}
		if (status == Status.MOVING) {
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
			body.fall(status == Status.ARRIVED);
		}
		body.trackFallDamage();
		// Vanilla mines 5x slower when not on the ground, so this flag must be right even while
		// standing still (it used to only update on movement and could stay stale).
		bot.setOnGround(body.isGrounded());
	}

	private void tickMoving() {
		// Gravity first, whatever it's busy with (mining, waiting, thinking): only going somewhere
		// moves it vertically itself, or falling where the step says so. If the floor went (e.g. a player dug it out
		// mid-mining), drop what it was doing and re-plan from wherever it lands.
		boolean falls = !underWay && !body.isSupported();
		if (falls && !fallsNext()) {
			if (hands.breaking() != null || now > 0) {
				replan("脚下的方块没了，先掉下去");
			}
			body.fall(status == Status.ARRIVED);
			return;
		}
		if (wantsBlocks) {
			return; // the restock reflex is on it (see BotPlayer#restock)
		}
		if (routes.wayTargets != null && routes.search == null && !engaged) {
			if (headUnderwater() && Air.budget(bot) < Air.UNLIMITED) {
				airRequested = true; // up first (see findWay)
			} else {
				routes.startWay();
			}
			return;
		}
		if (routes.question != null) {
			// A search asked from a place (whether a breath would help, or its own from before a breath):
			// thinking too, till it says (see RouteSearch#question).
			routes.pollQuestion();
			return;
		}
		if (routes.search != null) {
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
			boolean atEnd = path != null && index >= path.size();
			Foothold.Spot at = body.spot();
			if (goal.test(bot.level(), at.cell(), at.feet()) && (atEnd && routeReachesGoal() || goal.extraWork(bot.level(), at.cell(), at.feet()) <= 0)
					|| atEnd && work != null) {
				// Arrived means at the middle of the cell, which is where plans and goals take it to
				// stand (what it sees and reaches from there). Pushed or shuffled off it (after picking
				// something up, say), it saw a block from the middle that was hidden from where it was.
				if (body.recentre()) {
					return false;
				}
				status = Status.ARRIVED;
				path = null;
				com.vale.helperbot.trace.Trace.event(bot, "move.arrived", "at", feet(), "target", target);
				return false;
			}
			// Not where the next step starts (fell into a hole someone dug, got pushed...): the rest
			// of this path no longer applies.
			if (path != null && index < path.size() && !feet().equals(path.get(index).from())) {
				replan("不在这一步的起点（被推开或掉下去了）：在 " + feet().toShortString() + "，应该在 " + path.get(index).from().toShortString());
			}
			// Hurt since the plan was made (an arrow, hunger), it may not have the health for this landing any more.
			if (path != null && index < path.size() && pathHurt.get(index) > Mode.spareHealth(bot.getHealth())) {
				replan("血不够往下跳了（剩 " + (int) bot.getHealth() + " 点，这一跳要掉 " + pathHurt.get(index) + " 点）");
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
			if (path != null && headUnderwater() && ignoreAir && bot.tickCount - routes.plannedAt > Budgets.Movement.WATER_REPLAN_TICKS) {
				hands.abortBreaking();
				path = null;
				routes.cancelLookahead();
			}
			// (Taking a breath before going under is a step of the plan now: see Doing.Kind.BREATHE.)
			if (path == null || index >= path.size() || replanRequested) {
				if (!routes.switchToLookahead()) {
					replanRequested = false;
					routes.startPlanning(trip.minLevel);
					routes.continuePlanning();
					// Planned within the tick (as most are): on with its first step now, as a player who
					// changes their mind doesn't stop to think. Stopping that tick, under water it stood up
					// (vanilla: no sprint, no swimming pose), and chasing something that moved, a jerk at
					// every new plan (SW2).
					if (routes.search != null || status != Status.MOVING || path == null || index >= path.size()) {
						return false;
					}
				}
			}
		}
		if (path != null && index < path.size()) {
			if (stepTimedOut(path.get(index)) || aheadChanged()) {
				return false;
			}
			PathStep step = path.get(index);
			executeStep(step);
			routes.advanceLookahead();
			if (path != null && index > 0 && path.get(index - 1) == step && tickLeft > 1e-3) {
				if (!stopAfterStep) {
					return goOn(false);
				}
				stopAfterStep = false;
			}
		}
		return true;
	}

	/** Set while getting out of a protected area is the whole point (see leaveZone). */
	ZoneExit leaving;

	public Air.Profile airProfile() {
		double sprint = mode.runs(bot) ? Air.sprintBlocks(bot) : 0;
		return ignoreAir && life > 0 ? Air.lastProfile(life, sprint) : Air.profile(bot, !ignoreAir, engaged ? 0 : goalWork, sprint);
	}

	/**
	 * On the way up for air, with none as near as a breath is good for: how long it lives (see Air#life), and the way up is looked
	 * for as far as that. Hurt, a breath is good for less, and 45 blocks down in open sea there was "no way up" (W78). 0: a breath will do.
	 */
	private double life;

	/** It may sprint now (see Mode#runs). */
	private boolean canSprintSwim() {
		return mode.runs(bot);
	}

	public boolean headUnderwater() {
		return Air.eyesUnder(bot);
	}

	/** The last search that found nothing turned steps down for want of air (see onNoPath). */
	boolean noPathForAir;

	/**
	 * Nowhere to go on the air left: would a full breath help? (a player diving to dig deeper goes down, digs, comes
	 * up, goes down again; but not into a pocket with no way out.) The search says, then up for air or not (see
	 * RouteSearch#startAirCheck). Only when air was the reason: it used to be assumed whenever it was under water with
	 * less than a full breath, and a drop it couldn't reach for another reason sent it up for air.
	 */
	boolean asksForBreath() {
		return !ignoreAir && headUnderwater() && noPathForAir && Air.budget(bot) < Air.fullBudget(bot) && routes.startAirCheck();
	}

	void onNoPath() {
		path = null;
		if (asksForBreath()) {
			return;
		}
		if (askForBlocks()) {
			// Maybe a bridge or pillar would work: get some blocks first (see wantsBlocks). After the
			// small windows, which prove nothing.
			routes.wholeForBlocks = false;
			return;
		}
		if (lookedEnough()) {
			int r = routes.levels[routes.levels.length - 1].radiusXZ();
			// Under water the usual reason is air: nowhere it could go and still get back up in time.
			fail(Why.MISHAP, headUnderwater() && !ignoreAir
					? "在水下，一口气能去又能回来换气的地方里找不到路（离换气的出口太远，或者头顶要挖的太慢）"
					: "方圆 " + r + " 格内都找不到能走的路（被保护区、岩浆、太高的墙挡住，或者没有方块可以搭路）");
		}
	}

	/**
	 * One more look that came to nothing: is that it? After a second, for the first may have had bad luck (a chunk not in yet, a
	 * cell to steer round for a while); after the first, if a second would be asked the very same (see RouteSearch#sameAgain).
	 */
	private boolean lookedEnough() {
		if (++trip.emptyPlans >= Budgets.Movement.MAX_EMPTY_PLANS) {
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
		if (target == null || status != Status.MOVING || hands.breaking() != null || routes.zoneRoute || locked) {
			return;
		}
		BlockPos here = bot.blockPosition();
		double distance = remaining(here);
		boolean nearest = distance < trip.bestDistance - 0.5;
		// Somewhere it hasn't been, it isn't going round and round: the way may lead off from the target for long
		// (LP10, ended half way along the only one there was). Of six trips this ended in the soaks, four were on their way.
		if (!engaged && trip.comeSomewhereNew(here, nearest)) {
			trip.ticksWithoutProgress = 0;
		}
		if (nearest) {
			trip.bestDistance = distance;
			trip.ticksWithoutProgress = 0;
			trip.recoveries = 0;
			if (trip.minLevel > 0 && distance < trip.escalatedAtDistance - 16) {
				trip.minLevel = 0; // well past the obstacle: back to cheap small searches
			}
		} else if (++trip.ticksWithoutProgress > Budgets.Watchdog.NO_PROGRESS_TICKS + plannedTicks) {
			if (trip.minLevel < routes.levels.length - 1) {
				// Probably circling in a dead end the small window can't see out of: think bigger.
				trip.minLevel++;
				trip.escalatedAtDistance = distance;
				trip.ticksWithoutProgress = 0;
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
		if (travel == null || !target.equals(travelTarget) || horizontalOnly != travelHorizontal) {
			travel = new TravelEstimate(bot.level(), bot.getInventory(), mode, target, horizontalOnly);
			travelTarget = target;
			travelHorizontal = horizontalOnly;
		}
		return travel.ticks(here) * mode.speed();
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
		if (++trip.recoveries > Budgets.Watchdog.MAX_RECOVERIES) {
			fail(Why.MISHAP, "在 " + feet().toShortString() + " 卡住，动不了");
			return;
		}
		replan("原地 2 秒没动，自我恢复（" + frozenAt(now) + "）");
		body.settleToGround();
	}

	/** What it was at when it stood still (for the log: which step, where, on what). */
	private String frozenAt(Vec3 now) {
		StringBuilder s = new StringBuilder();
		if (path != null && index < path.size()) {
			PathStep st = path.get(index);
			s.append("第 ").append(index + 1).append('/').append(path.size()).append(" 步 ").append(st.name())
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
				.append(bot.isUsingItem() ? "，在用手里的东西" : "").append(status == Status.MOVING ? "" : "，状态 " + status);
		return s.toString();
	}

	void fail(Why why, String reason) {
		trip.why = why;
		bot.log("移动失败：" + reason);
		com.vale.helperbot.trace.Trace.event(bot, "move.fail", "reason", reason, "at", feet(), "target", target, "recoveries", trip.recoveries,
				"emptyPlans", trip.emptyPlans, "refusedDigs", trip.refusedDigs, "why", why, "minLevel", trip.minLevel,
				"bestDistance", trip.bestDistance);
		hands.abortBreaking();
		failReason = reason;
		status = Status.FAILED;
		path = null;
		wantsBlocks = false;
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
		body.verticalVelocity = 0;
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
		if (stepTap != null && path != null && index < path.size() && index < pathTicks.size()) {
			stepTap.done(path.get(index), pathTicks.get(index), bot.tickCount - stepBegan, took);
		}
		if (com.vale.helperbot.trace.Trace.on() && path != null && index < path.size()) {
			PathStep st = path.get(index);
			List<Object> each = new java.util.ArrayList<>();
			for (int i = 0; i < doings.size(); i++) {
				each.add(List.of(doings.get(i).kind(), doings.get(i).ticks(), took[i]));
			}
			com.vale.helperbot.trace.Trace.event(bot, "move.step", "i", index, "step", st.name(), "to", st.to(), "took", bot.tickCount - stepBegan,
					"planned", pathTicks != null && index < pathTicks.size() ? pathTicks.get(index) : null,
					"broke", st.toBreak().size(), "placed", st.place(), "doings", each,
					"air", Air.budget(bot), "airPlanned", index < pathAir.size() ? pathAir.get(index) : null, "off", off);
		}
		stepBegan = bot.tickCount;
		if (path != null && index < path.size()) {
			toWalk.remove(path.get(index).from().asLong());
		}
		index++;
		resetStep();
	}

	// ---- borrowed from Baritone: step timeout, checking ahead, sticking to the route ------

	/** Real ticks each step of the path should take. */
	private List<Double> pathTicks = List.of();
	/** All of them: what the route in hand is planned to take. */
	private double plannedTicks;
	/** Breath the plan expects at the end of each step (see LocalPathfinder.Result#air). */
	List<Integer> pathAir = List.of();
	/** Health the plan has each step take, landing. */
	private List<Integer> pathHurt = List.of();

	/** What's left of the route takes so much health, landing. */
	int hurtAhead() {
		int hurt = 0;
		for (int i = index; i < pathHurt.size(); i++) {
			hurt += pathHurt.get(i);
		}
		return hurt;
	}

	/**
	 * For the log: where it is in the plan, as the plan saw it (the step, the breath it expected at
	 * its start and end, its ticks planned and spent so far), or null if it's not following one.
	 * Where the real breath falls well short, the plan's picture of what moving costs is off.
	 */
	public String planAirNote() {
		if (path == null || index >= path.size() || index >= pathAir.size()) {
			return null;
		}
		PathStep s = path.get(index);
		int before = index > 0 ? pathAir.get(index - 1) : -1;
		return "第 " + (index + 1) + "/" + path.size() + " 步（" + s.name() + (!s.digs() ? "" : "，要挖 " + s.toBreak().size() + " 块")
				+ "）计划开始时 " + (before >= 0 ? before + " 刻" : "?") + "、结束时 " + pathAir.get(index) + " 刻，计划用 "
				+ String.format(java.util.Locale.ROOT, "%.0f", pathTicks.get(index)) + " 刻、已用 " + (bot.tickCount - stepBegan) + " 刻";
	}

	/** For the test scenes: told of every step as it's done, the ticks planned and taken, and what each thing in it took (see PathStep#doings). */
	public static StepTap stepTap;

	public interface StepTap {
		void done(PathStep step, double planned, int took, int[] each);
	}

	/** When the current step began (for planAirNote). */
	private int stepBegan;

	/** What the plan takes the world to be after each step of the route in hand (see LocalPathfinder.Expect). */
	private List<LocalPathfinder.Expect> pathExpect = List.of();

	/**
	 * The step just done, held against what the plan took the world to be after it: the head out of the water
	 * where it said so, the blocks it dug dry where it said so. Says how they differ, for the record (the log and
	 * the trace), or null; does nothing about it (the breathing layer and the next steps see to the bot).
	 */
	private String checkStep() {
		if (path == null || index >= path.size() || index >= pathExpect.size()) {
			return null;
		}
		LocalPathfinder.Expect expect = pathExpect.get(index);
		PathStep st = path.get(index);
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
		bot.log("和计划不一样（第 " + (index + 1) + "/" + path.size() + " 步 " + st.name() + "）：" + off);
		return off.toString();
	}
	/**
	 * What's left to walk of the most recent path towards the current goal: favoured when planning again. (What it had walked was too:
	 * back was always half price, and from a stretch's end it turned round, over and over, PP2.)
	 */
	final it.unimi.dsi.fastutil.longs.LongOpenHashSet toWalk = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
	/** Ticks spent on the current step. */
	private int stepTicks;

	void adopt(LocalPathfinder.Result result) {
		if (com.vale.helperbot.trace.Trace.on()) {
			double total = 0;
			for (double t : result.ticks()) {
				total += t;
			}
			com.vale.helperbot.trace.Trace.event(bot, "move.route", "steps", result.steps().size(), "reaches", result.reachesGoal(), "ticks", total,
					"end", result.steps().isEmpty() ? null : result.steps().get(result.steps().size() - 1).to(), "work", result.work());
		}
		trip.nothing = null;
		path = result.steps();
		work = result.work();
		pathTicks = result.ticks();
		plannedTicks = pathTicks.stream().mapToDouble(Double::doubleValue).sum();
		pathAir = result.air();
		pathHurt = result.hurt();
		pathExpect = result.expect();
		stepBegan = bot.tickCount;
		pathReachesGoal = result.reachesGoal();
		pathGoal = goal; // (a goal changed since the search began cancels it: see retarget, replan)
		index = 0;
		doings = null;
		now = 0;
		toWalk.clear();
		for (PathStep s : path) {
			toWalk.add(s.from().asLong());
			toWalk.add(s.to().asLong());
		}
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
		double expected = index < pathTicks.size() ? pathTicks.get(index) : 20;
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
		if (path == null || bot.tickCount % Budgets.Movement.VERIFY_INTERVAL != 0 || index >= path.size()) {
			return false;
		}
		ServerLevel level = bot.level();
		if (path.get(index).changesWorld()) {
			return false;
		}
		for (int i = index + 1; i < Math.min(path.size(), index + 1 + Budgets.Movement.VERIFY_AHEAD); i++) {
			PathStep s = path.get(i);
			if (s.changesWorld()) {
				for (BlockPos b : s.toBreak()) {
					BlockState state = level.getBlockState(b);
					if (!Foothold.isPassable(level, b) && !Foothold.isOpenWater(level, b)
							&& !Guard.canBreak(level, b, state)) {
						replan("前方第 " + (i - index) + " 步要挖的方块现在不能挖了");
						return true;
					}
				}
				return false;
			}
			if (Double.isNaN(Foothold.footing(level, s.to()))) {
				replan("前方第 " + (i - index) + " 步走不通了（那里变了）");
				return true;
			}
		}
		return false;
	}


	void replan(String why) {
		bot.log("重新规划：" + why);
		com.vale.helperbot.trace.Trace.event(bot, "move.replan", "why", why, "at", feet(), "step", path == null ? null : index, "of", path == null ? null : path.size());
		if (path != null && index < path.size()) {
			// Whatever the reason, the same step from the same place going wrong again and again
			// (e.g. in a waterfall: plan one step up, it fails, plan the same step...) means the plan's
			// picture of it is wrong: keep out of where it leads for a while, so the next plan
			// finds another way.
			PathStep step = path.get(index);
			if (step.sameAs(bot.memory().timed.failedStep) && bot.tickCount - bot.memory().timed.failedStepTick <= Budgets.Watchdog.SAME_STEP_WINDOW) {
				bot.memory().timed.failedStepCount++;
			} else {
				bot.memory().timed.failedStep = step;
				bot.memory().timed.failedStepCount = 1;
			}
			bot.memory().timed.failedStepTick = bot.tickCount;
			if (bot.memory().timed.failedStepCount >= Budgets.Watchdog.SAME_STEP_FAILURES) {
				giveUpOn(step);
				bot.log("同一步（" + step.from().toShortString() + " → " + step.to().toShortString() + "）连续失败 "
						+ bot.memory().timed.failedStepCount + " 次，暂时当它走不通");
				bot.memory().timed.failedStep = null;
				bot.memory().timed.failedStepCount = 0;
			}
		}
		hands.abortBreaking();
		path = null;
		routes.cancelSearches();
		replanRequested = false;
		resetStep();
	}

	// ---- waiting for building blocks, and lending to the restock reflex ------------------

	/**
	 * No way but perhaps by building, and too few blocks to build it: the movement waits, and the
	 * restock reflex (see BotPlayer#restock) tops up from the ground around through the gathering task,
	 * then gives the movement back with {@link #takeBack}. It used to dig the dozen cells next to its
	 * feet itself, and only those: on a ledge by a lava lake there was nothing it might dig.
	 */
	private boolean wantsBlocks;

	public boolean wantsBlocks() {
		return wantsBlocks;
	}

	/** The reflex found no ground in reach to dig: as good as trying and getting none. */
	public void noBlocksAround() {
		wantsBlocks = false;
		if (lookedEnough()) {
			fail(routes.wholeForBlocks ? Why.SHORT_OF_BLOCKS : Why.MISHAP, "没有路可走，附近也挖不到可以用来搭路的方块");
		}
	}

	/** Waiting for blocks, if building might give a way (see {@link #wantsBlocks}). False if not worth it. */
	boolean askForBlocks() {
		// Lent to the restock itself: it's what would answer, and it waits on this (they waited on each other).
		if (engaged || lent || body.isInWater() || body.inLava() || BuildingBlocks.stocked(bot.getInventory())) {
			return false;
		}
		com.vale.helperbot.trace.Trace.event(bot, "move.wantsBlocks", "target", target, "from", feet(), "has", BuildingBlocks.count(bot.getInventory()));
		wantsBlocks = true;
		return true;
	}

	/** What the task had the movement doing (see {@link TaskState}), and whether it was waiting for blocks, while the restock reflex borrows it. */
	public static final class Lent {
		private final TaskState task;
		private final boolean wantedBlocks;

		private Lent(TaskState task, boolean wantedBlocks) {
			this.task = task;
			this.wantedBlocks = wantedBlocks;
		}
	}

	/**
	 * Between steps on firm ground of the world's own (not out on a bridge or pillar it laid), nothing
	 * being dug, dived for, fought over or walked out of a zone: it may be lent. Halfway across a chasm
	 * the restock went off digging, from its own bridge.
	 */
	public boolean mayLend() {
		boolean may = !engaged && !paused && hands.breaking() == null
				&& body.isGrounded() && !body.isInWater() && !onOwnBlocks()
				&& routes.wayTargets == null && leaving == null && !routes.zoneRoute;
		// (Walking on it's never between two steps by itself: it stops after this one, and is asked again.)
		stopAfterStep = may && underWay;
		return may && !underWay && now == 0;
	}

	/** Lent to the restock reflex, between {@link #lend} and {@link #takeBack}. */
	private boolean lent;

	/** Lend it to the restock reflex: what it was doing, to give back with {@link #takeBack}; meanwhile it's free. */
	public Lent lend() {
		Lent was = new Lent(capture(), wantsBlocks);
		stop();
		lent = true;
		return was;
	}

	/** Lent, and the task it was lent from is gone: nothing to give back, it's just free again. */
	public void dropLend() {
		stop();
		lent = false;
	}

	/** Out on a bridge or pillar of its own: no restock from here (see {@link #mayLend}). */
	public boolean onOwnBlocks() {
		return hands.laid(feet().below());
	}

	/**
	 * Back to what the task had it doing (planning again from here, if it was on its way), as the fight
	 * layer gives it back (see {@link #disengage}): the task never sees it was lent. Lent while waiting
	 * for blocks and none came: as if it had tried itself (see {@link #noBlocksAround}).
	 */
	public void takeBack(Lent lent, boolean gotBlocks) {
		stop();
		this.lent = false;
		restore(lent.task);
		if (status != Status.MOVING) {
			return;
		}
		if (lent.wantedBlocks) {
			if (gotBlocks) {
				trip.emptyPlans = 0;
			} else {
				// (Went for some and got none: that ground is out of reach now, it may find other. So never by asking the same.)
				trip.nothing = null;
				noBlocksAround();
				if (status != Status.MOVING) {
					return;
				}
			}
		}
		replan("补完方块，回到原来的事");
	}

	public Mode mode() {
		return mode;
	}

	// ---- a step's doings, one after another ----------------------------------------------

	/** What it's at in the step in hand, or null: no step. */
	private Doing doing() {
		if (path == null || index >= path.size()) {
			return null;
		}
		if (doings == null) {
			doings = path.get(index).doings();
			took = new int[doings.size()];
			nowBegan = stepBegan;
		}
		return now < doings.size() ? doings.get(now) : null;
	}

	/** The floor is dug out, and falling is what the step says comes next: no accident, and its own to do. */
	private boolean fallsNext() {
		if (doing() == null || wantsBlocks || routes.wayTargets != null && !engaged || routes.question != null || routes.search != null) {
			return false;
		}
		int next = now;
		while (next < doings.size() - 1 && doer(doings.get(next)).already(this, doings.get(next))) {
			next++;
		}
		return doings.get(next).kind() == Doing.Kind.FALL;
	}

	private void executeStep(PathStep step) {
		// Dropped below both ends of this step (the floor was dug out from under us): re-plan
		// from where we are instead of jumping at a ledge that's no longer within reach.
		if (bot.getY() < Math.min(step.from().getY(), step.to().getY()) - 0.6 && !body.isInWater()) {
			replan("掉到了这一步的起点和终点下面");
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
				if (++m.trip.refusedDigs >= Budgets.Movement.MAX_REFUSED_DIGS) {
					m.fail(Why.MISHAP, "路上要挖的格子 " + m.trip.refusedDigs + " 次都挖不了（最后是 " + d.at().toShortString() + "）");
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
			boolean moved = body.tryMove(mx, my, mz);
			if (!moved) {
				moved = Math.abs(my) > Body.EPS && body.tryMove(0, my, 0);
				moved |= (Math.abs(mx) > Body.EPS || Math.abs(mz) > Body.EPS) && body.slide(mx, mz);
			}
			if (moved) {
				blockedTicks = 0;
				// (Sprinting doesn't add to it in water.)
				bot.causeFoodExhaustion((float) (GameFacts.SWIM_EXHAUSTION_PER_BLOCK * Math.sqrt(mx * mx + my * my + mz * mz)));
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
		body.fall(status == Status.ARRIVED);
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
		if (path == null) {
			return;
		}
		for (int i = index; i < path.size(); i++) {
			PathStep step = path.get(i);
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
