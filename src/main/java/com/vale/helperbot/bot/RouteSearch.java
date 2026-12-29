package com.vale.helperbot.bot;

import com.vale.helperbot.game.Terrain;
import com.vale.helperbot.path.BuildingBlocks;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.guard.ZoneExit;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Asked;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.path.PathJob;
import com.vale.helperbot.path.PathStep;
import com.vale.helperbot.path.Snapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;

/**
 * Which search to run, and what to make of it: the windows for where it can't see, one whole search
 * for what it can (see MovementController#locked), the flood for many targets in the water, the
 * search through a protected area, and planning the next stretch while it walks. The searching itself
 * is LocalPathfinder's, on a background thread; following what comes of it is the movement controller's.
 */
final class RouteSearch {
	private final MovementController c;

	RouteSearch(MovementController c) {
		this.c = c;
	}

	/** The search running in the background, if any (see PathJob). */
	PathJob search;
	int searchLevel;
	/** The next stretch, planned while walking the current one. */
	PathJob lookahead;
	/** The search under way is {@link #startLocked}'s. */
	boolean lockedSearch;
	/** How many nodes the last whole search took, both times if it looked twice (their most: Memory.Trip#lockNodes). */
	int searchedNodes;
	/** Set while it's yet to know if there's a way to these (see MovementController#findWay). */
	List<BlockPos> wayTargets;
	BlockPos wayEnd;
	/** The world as that route leaves it there (see LocalPathfinder.Result#end), or null. */
	net.minecraft.world.level.BlockGetter wayWorld;
	/** The search that digs has had its say (see endWay). */
	boolean wayDug;

	/** Search windows in use: a small cube first under water (see LocalPathfinder#WATER_LEVELS). */
	LocalPathfinder.Limits[] levels = LocalPathfinder.LEVELS;
	int plannedAt;
	/** The search under way is one of startZoneSearch's. */
	boolean zoneSearch;
	/** The path being walked came from one: it's what it should be, not something to second-guess. */
	boolean zoneRoute;

	/**
	 * In a protected area, where nothing can be dug or built, a wall is a wall: the small windows
	 * and "go as far as you can see, then think again" that do so well outdoors walk it into dead
	 * ends. And little needs thinking about there (it can only walk), so one search can take in all
	 * that's loaded. It finishes what it starts: within what it sees, a dead end is simply never
	 * chosen. If the way out lies past that, the path ends where it's nearest to it, and it looks
	 * again from there. False if it isn't in a protected area.
	 */
	boolean startZoneSearch() {
		BlockPos from = c.feet();
		ZoneExit exit = c.leaving != null ? c.leaving : ZoneExit.at(c.bot.level(), from);
		if (exit == null) {
			return false;
		}
		PathGoal searchGoal = c.goal;
		java.util.function.ToDoubleFunction<BlockPos> ahead = null;
		int reach = Math.max(LocalPathfinder.LEVELS[2].radiusXZ(), (int) Math.sqrt(from.distSqr(c.target)) + 16);
		if (c.leaving != null) {
			// At the cheapest a block across goes for, as the cost map prices (walking it was, and swimming
			// may be cheaper).
			double least = LocalPathfinder.leastAcross(c.mode);
			ahead = p -> exit.blocksOut(p) * least;
		} else if (!exit.contains(c.target)) {
			// Going through: any way out nearer the target than here will do. One further off is the
			// way it came in, and it would come straight back in.
			PathGoal original = c.goal;
			BlockPos to = c.target;
			double now = flatDistSq(from, to);
			// Priced by the target alone (see PathGoal#orAlso): the way out is found on the way there.
			searchGoal = PathGoal.orAlso(original, (w, p, f) -> exit.outside(w, p) && flatDistSq(p, to) < now);
		}
		int radius = Math.min(reach, (c.bot.level().getServer().getPlayerList().getViewDistance() + 1) * 16);
		LocalPathfinder.Limits last = LocalPathfinder.LEVELS[2];
		c.bot.log("在保护区里，一次搜完 ±" + radius + " 格" + (c.leaving != null ? "找出口" : "，目标 " + c.target.toShortString()));
		if (search != null) {
			search.cancel();
		}
		search = startSearch(from, c.floor(), new LocalPathfinder.Limits(radius, last.up(), last.down(), Budgets.Route.ZONE_NODES), searchGoal, ahead).trace(c.bot, "zone");
		zoneSearch = true;
		plannedAt = c.bot.tickCount;
		return true;
	}

	private static double flatDistSq(BlockPos a, BlockPos b) {
		double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
		return dx * dx + dz * dz;
	}

	/**
	 * See MovementController#findWay: the box is whole chunks, from the bottom of the world up over all that's
	 * in it, gone through once: first what's between the bot's height and the targets', then the rest (see
	 * LocalPathfinder#between). It was two searches, that part and then everything, the same over again wherever
	 * there was no way.
	 */
	void startWay() {
		ServerLevel level = c.bot.level();
		BlockPos from = c.feet();
		int minX = from.getX(), maxX = minX, minZ = from.getZ(), maxZ = minZ;
		for (BlockPos t : wayTargets) {
			minX = Math.min(minX, t.getX());
			maxX = Math.max(maxX, t.getX());
			minZ = Math.min(minZ, t.getZ());
			maxZ = Math.max(maxZ, t.getZ());
		}
		minX -= Budgets.Route.WAY_MARGIN;
		maxX += Budgets.Route.WAY_MARGIN;
		minZ -= Budgets.Route.WAY_MARGIN;
		maxZ += Budgets.Route.WAY_MARGIN;
		int top = from.getY();
		for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
				var chunk = level.getChunkSource().getChunkNow(cx, cz);
				for (int i = 0; chunk != null && i < 16; i++) {
					for (int j = 0; j < 16; j++) {
						top = Math.max(top, Terrain.columnTop(chunk, i, j, Terrain.Height.TOP));
					}
				}
			}
		}
		top += Budgets.Route.WAY_MARGIN;
		int lowest = level.getMinY();
		int side = 16 + Math.max(Math.max(from.getX() - minX, maxX - from.getX()), Math.max(from.getZ() - minZ, maxZ - from.getZ()));
		LocalPathfinder.Limits limits = new LocalPathfinder.Limits(side, top - from.getY(), from.getY() - lowest, Budgets.Route.WAY_NODES);
		search = startSearch(Snapshot.box(level, minX, lowest, minZ, maxX, top, maxZ), from, c.floor(), limits, c.goal, null, true, true)
				.trace(c.bot, wayDug ? "way-dig" : "way");
		zoneSearch = false;
		zoneRoute = false;
		plannedAt = c.bot.tickCount;
	}

	/** What the search of MovementController#findWay came to. */
	private void endWay() {
		PathJob job = search;
		search = null;
		c.resetStep();
		if (!job.result().reachesGoal() && !wayDug && !c.headUnderwater()) {
			// The flood digs nothing: a wall of rock is the end of it, and from a dry mine that's most
			// ways in. Once, for the nearest: going through them all takes minutes, for what's mostly no.
			wayDug = true;
			c.bot.log("不挖到不了（" + job.nodes() + " 格），查一次最近的能不能挖过去");
			startLocked();
			return;
		}
		if (lockedSearch) {
			searchedNodes += job.nodes();
			if (lookWider(job)) {
				return;
			}
		}
		lockedSearch = false;
		int targets = wayTargets.size();
		wayTargets = null;
		LocalPathfinder.Result result = job.result();
		c.bot.log("一次搜完 " + targets + " 个目标：" + job.nodes() + " 格，用了 " + (c.bot.tickCount - plannedAt) / 20.0 + " 秒，"
				+ (result.reachesGoal() ? result.steps().size() + " 步能到" : job.hitNodeLimit() ? "到上限也没搜到" : "都到不了"));
		if (!result.reachesGoal()) {
			c.bot.log(job.diagnose());
			c.fail(why(job), "一次搜完了，都到不了" + unfinished(job));
			return;
		}
		wayEnd = result.steps().isEmpty() ? c.feet() : result.steps().get(result.steps().size() - 1).to();
		wayWorld = result.end();
		if (result.steps().isEmpty()) {
			c.status = MovementController.Status.ARRIVED;
			c.path = null;
			return;
		}
		c.adopt(result);
		c.trip.emptyPlans = 0;
	}

	/** What a whole search that found nothing says: with steps it had too few blocks for, that more of them might do. */
	private MovementController.Why why(PathJob job) {
		return job.shortOfBlocks() && !BuildingBlocks.stocked(c.bot.getInventory())
				? MovementController.Why.SHORT_OF_BLOCKS : MovementController.Why.NO_WAY;
	}

	/** Said along with a no from a search that stopped at its limit: it's taken for one all the same, the same again would take as long. */
	private static String unfinished(PathJob job) {
		return job.hitNodeLimit() ? "（搜到上限，没搜完）" : "";
	}

	/** The box around the bot and the target, one search, to the end (and maybe a wider one: {@link #lookWider}): see {@link #locked}. */
	void startLocked() {
		searchedNodes = 0;
		startLocked(Budgets.Route.LOCK_MARGIN, c.trip.lockNodes);
	}

	/** How far past the bot and the target, to the sides, the whole search under way looks. */
	private int lockedMargin;

	/**
	 * It found no way, but from somewhere it got to there was one on past a side of the box: whether that one leads round to
	 * the target it hasn't seen, and "surely no way there" was said of a target behind a long wall (LP16). So once more, further to the
	 * sides, as far as the box of the furthest target goes and no further. Where nothing led out of the box, shut in, that's
	 * the answer: it's most of them. False if it's not to be looked at again.
	 */
	private boolean lookWider(PathJob job) {
		int across = Math.max(Math.abs(c.target.getX() - c.feet().getX()), Math.abs(c.target.getZ() - c.feet().getZ()));
		int wider = Math.min(Budgets.Route.LOCK_WIDER, Budgets.Movement.LOCK_RANGE + Budgets.Route.LOCK_MARGIN - across);
		if (job.result().reachesGoal() || job.hitNodeLimit() || !job.moreToTheSides() || lockedMargin >= wider) {
			return false;
		}
		c.bot.log("框外 " + lockedMargin + " 格内没有路（" + job.nodes() + " 格，用了 " + (c.bot.tickCount - plannedAt) / 20.0 + " 秒），但还有路通到框外，放大到框外 " + wider + " 格再看一次");
		com.vale.helperbot.trace.Trace.event(c.bot, "move.wider", "target", c.target, "from", c.feet(), "margin", lockedMargin, "wider", wider, "nodes", job.nodes());
		startLocked(wider, Math.min(Budgets.Route.LOCK_WIDER_NODES, Math.max(1, c.trip.lockNodes - searchedNodes)));
		return true;
	}

	private void startLocked(int margin, int nodes) {
		lockedMargin = margin;
		zoneSearch = false;
		zoneRoute = false;
		BlockPos from = c.feet();
		int across = Math.max(Math.abs(c.target.getX() - from.getX()), Math.abs(c.target.getZ() - from.getZ()));
		LocalPathfinder.Limits limits = new LocalPathfinder.Limits(across + margin, Math.max(0, c.target.getY() - from.getY()) + Budgets.Route.LOCK_MARGIN,
				Math.max(0, from.getY() - c.target.getY()) + Budgets.Route.LOCK_MARGIN, nodes);
		long started = System.nanoTime();
		Snapshot world = Snapshot.around(c.bot.level(), from, limits, c.airProfile().limited());
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
		// The kernel's own estimate, from the blocks (see BlockMap). It was the trip estimate, which took
		// the sea for rock: 21 blocks down in a pool was 10000 ticks off, and the way was never found (W34).
		search = startSearch(world, from, c.floor(), limits, c.goal, null, true, false).trace(c.bot, "locked");
		lockedSearch = true;
		search.await(Budgets.Route.PLAN_WAIT_NANOS);
		plannedAt = c.bot.tickCount;
	}

	/** It was a whole search that sent it waiting for blocks, not one of the small windows (see MovementController#noBlocksAround). */
	boolean wholeForBlocks;

	/** What {@link #startLocked} came to. No is only believed with the head out: see {@link MovementController.Why#NO_WAY}. */
	private void endLocked() {
		PathJob job = search;
		search = null;
		lockedSearch = false;
		c.resetStep();
		searchedNodes += job.nodes();
		LocalPathfinder.Result result = job.result();
		if (result.reachesGoal()) {
			if (result.steps().isEmpty()) {
				c.status = MovementController.Status.ARRIVED;
				c.path = null;
				c.work = result.work();
				return;
			}
			c.bot.log("规划出 " + result.steps().size() + " 步（全量，能到终点）");
			c.adopt(result);
			c.trip.emptyPlans = 0;
			return;
		}
		c.bot.log("全量搜了 " + job.nodes() + " 格，用了 " + (c.bot.tickCount - plannedAt) / 20.0 + " 秒，" + (job.hitNodeLimit() ? "到上限了" : "搜完了")
				+ "，到不了 " + c.target.toShortString());
		c.path = null;
		if (c.headUnderwater() && Air.budget(c.bot) < Air.UNLIMITED) {
			c.airRequested = true; // with its breath running, that says little: again from up there
			return;
		}
		if (startZoneSearch() || lookWider(job) || blocksFirst(job)) {
			return;
		}
		c.fail(why(job), "全量搜索到不了 " + c.target.toShortString() + unfinished(job));
	}

	/**
	 * It went through all there was to go through and there's no way, that is, with the blocks it has: where it had too few for
	 * a bridge or a pillar, that might do, so some more first, once (see MovementController#wantsBlocks). Asked before any "no way there".
	 */
	private boolean blocksFirst(PathJob job) {
		if (!job.shortOfBlocks() || c.trip.emptyPlans > 0 || !c.askForBlocks()) {
			return false;
		}
		wholeForBlocks = true;
		c.trip.emptyPlans++;
		c.path = null;
		return true;
	}

	void startPlanning(int levelIndex) {
		if (c.locked) {
			startLocked();
			return;
		}
		zoneSearch = false;
		zoneRoute = false;
		if (levelIndex == c.trip.minLevel) {
			levels = LocalPathfinder.levels(c.headUnderwater());
		}
		searchLevel = levelIndex;
		if (search != null) {
			search.cancel();
		}
		searchFrom = c.feet();
		searchFloor = c.floor();
		searchBreath = Air.budget(c.bot);
		// On the way up for air the window is gone through to the end (see LocalPathfinder#whole): the
		// goal is anywhere to breathe, and the place it heads for is only straight up. As a partial
		// search it stopped at the window's edge, under a lid of rock 18 up, with the air 8 blocks off
		// to the side under a wall, and drowned there.
		search = startSearch(c.feet(), c.floor(), window(levelIndex), c.goal, null, c.ignoreAir).trace(c.bot, "level-" + levelIndex);
		long started = System.nanoTime();
		search.await(Budgets.Route.PLAN_WAIT_NANOS);
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
		plannedAt = c.bot.tickCount;
	}

	/**
	 * The window of that level. On the way up for air it holds all of the way up there is, as long as the table says it
	 * takes: that's what let it come down here (see Air#enough), and what's looked through after may not be less. It
	 * may be 54 blocks off on a plain breath, and the widest window went 24 up and 32 down: past that there was "no
	 * way", and straight up it went, digging (AF11-AF13).
	 */
	private LocalPathfinder.Limits window(int level) {
		return c.ignoreAir ? levels[level].holding(Air.blocks(c.escapeTicks())) : levels[level];
	}

	/**
	 * Starts a search in the background, on a copy of the blocks around it and of everything else
	 * it reads (tools, cells to avoid, the last route), so it never touches what the server thread
	 * is changing meanwhile. The copying is timed as pathfinding on the server thread.
	 */
	private PathJob startSearch(BlockPos start, double startFloor, LocalPathfinder.Limits limits) {
		return startSearch(start, startFloor, limits, c.goal, null, false);
	}

	/** A search through a protected area (see startZoneSearch). */
	private PathJob startSearch(BlockPos start, double startFloor, LocalPathfinder.Limits limits, PathGoal goal,
								java.util.function.ToDoubleFunction<BlockPos> ahead) {
		return startSearch(start, startFloor, limits, goal, ahead, true);
	}

	private PathJob startSearch(BlockPos start, double startFloor, LocalPathfinder.Limits limits, PathGoal goal,
								java.util.function.ToDoubleFunction<BlockPos> ahead, boolean whole) {
		return startSearch(Snapshot.around(c.bot.level(), start, limits, c.airProfile().limited()), start, startFloor, limits, goal, ahead, whole, false);
	}

	private PathJob startSearch(Snapshot world, BlockPos start, double startFloor, LocalPathfinder.Limits limits, PathGoal goal,
								java.util.function.ToDoubleFunction<BlockPos> ahead, boolean whole, boolean reachOnly) {
		long started = System.nanoTime();
		Air.Profile air = c.airProfile();
		if (breathAtStart >= 0 && air.limited()) {
			air = new Air.Profile(breathAtStart, air.full(), true, air.workTicks(), air.refill(), air.sprintBlocks());
		}
		Inventory tools = com.vale.helperbot.game.Digging.copyBag(c.bot);
		com.vale.helperbot.path.Avoided avoided = avoidedNow();
		int spare = spareAtStart >= 0 ? spareAtStart : Mode.spareHealth(c.bot.getHealth());
		it.unimi.dsi.fastutil.longs.LongOpenHashSet favored = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		if (start.equals(c.feet())) {
			favored.addAll(c.toWalk); // (thinking ahead from the path's end, all of it is behind)
		}
		LocalPathfinder finder = new LocalPathfinder(world, tools, c.mode, spare, start, startFloor,
				goal, c.target, c.horizontalOnly, limits, avoided, air, favored.isEmpty() ? LocalPathfinder.NO_ROUTE : favored::contains,
				whole, ahead, reachOnly).keeping(c.bot.movement().keptEscape()).reusing(c.bot.movement().keptMaps(), favored).seeing(c.engaged ? null : c.trip.seen);
		if (reachOnly) {
			int lowest = start.getY(), highest = lowest;
			for (BlockPos t : wayTargets) {
				lowest = Math.min(lowest, t.getY());
				highest = Math.max(highest, t.getY());
			}
			finder.between(lowest - Budgets.Route.WAY_MARGIN, highest + Budgets.Route.WAY_MARGIN);
		}
		if (c.ignoreAir) {
			finder.forAir(c.hands.digOut());
		}
		PathJob job = new PathJob(finder, c.ignoreAir)
				.asked(new Asked(c.goal, world, limits, start, startFloor, tools, spare, air, avoided, null));
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
		return job;
	}

	/**
	 * Would the last search that came to nothing (see Memory.Trip#nothing) be asked the very same again, from here and now? At the
	 * end of a bridge in the Nether the widest was gone through twice, half a minute each, one after the other, and of
	 * twelve the second never found what the first hadn't (docs/data/nether-bridge-2026-12-24.txt).
	 */
	boolean sameAgain() {
		Asked then = c.trip.nothing;
		if (then == null) {
			return false;
		}
		Air.Profile air = c.airProfile();
		return then.same(new Asked(c.goal, Snapshot.around(c.bot.level(), c.feet(), then.limits(), air.limited()), then.limits(), c.feet(), c.floor(),
				com.vale.helperbot.game.Digging.copyBag(c.bot), Mode.spareHealth(c.bot.getHealth()), air, avoidedNow(), null));
	}

	/** A search for further along: the breath the plan has for there, not what it has now. -1: now. */
	private int breathAtStart = -1;
	/** The same for the health it has to spare by then (see Mode#spareHealth). */
	private int spareAtStart = -1;

	/** Where the search under way (one of startPlanning's) set off from, and on what breath. */
	private BlockPos searchFrom;
	private double searchFloor;
	private int searchBreath;

	/**
	 * A search asked from a place, whose answer is about that place wherever it is when it comes: whether
	 * a breath would help (see {@link #startAirCheck}; {@code breath}, the breath it would have back
	 * there), or the task's own search in the widest window, under water, when the breath layer took
	 * over (-1; {@code breathThen}, the breath it set off on). Each used to be the search under way, and
	 * the breath layer planning its way up in its place dropped it: nothing from the end of a sealed
	 * cave was never heard, nor whether a breath would help there, and down it went again after the
	 * breath, the same (WB4). Now it goes on in the background, put by with the task (see
	 * MovementController#TaskState), and back from the breath its answer is there.
	 */
	record Question(PathJob job, PathGoal goal, BlockPos from, double floor, LocalPathfinder.Limits limits, int breathThen, int breath) {
	}

	/** The question out, if any: the movement waits on it, as on any search (see MovementController#tickMoving). */
	Question question;

	void cancelQuestion() {
		if (question != null) {
			question.job().cancel();
			question = null;
		}
	}

	/**
	 * What to put by with the task as the breath layer takes over (see MovementController#capture): the
	 * question out, or the search under way if it's the widest window's, under water (a no from there is
	 * the one that counts, and the breath is what cut it short); taken from here, not cancelled.
	 */
	Question putBy() {
		Question q = question;
		question = null;
		if (q == null && search != null && !lockedSearch && !zoneSearch && wayTargets == null && searchFrom != null
				&& searchLevel == levels.length - 1 && c.headUnderwater()) {
			q = new Question(search, c.goal, searchFrom, searchFloor, levels[searchLevel], searchBreath, -1);
			search = null;
		}
		return q;
	}

	/**
	 * Under water and nowhere to go, some ways turned down for want of breath: would a breath help?
	 * The same search again from here, with the breath it would have back here after going up for one
	 * and coming down again (a full one, less the way up, about as long as the way back). If that finds
	 * a way, a breath is worth it; if not, it isn't the breath. It used to go up for one every time:
	 * in a pocket with no way out, swim in, "not enough breath", up, back, the same, round and round.
	 * False if there's nothing to ask: no way up at all, or no more breath to be had back here than now.
	 */
	boolean startAirCheck() {
		return startAirCheck(c.feet(), c.floor(), levels[searchLevel], Air.budget(c.bot), c.escapeTicks(), "现在");
	}

	/** The same from {@code from}, where it had {@code breathThen} and the way up takes {@code up} ticks. */
	private boolean startAirCheck(BlockPos from, double floor, LocalPathfinder.Limits limits, int breathThen, double up, String then) {
		if (Double.isInfinite(up)) {
			com.vale.helperbot.trace.Trace.event(c.bot, "move.airCheck", "target", c.target, "from", from, "has", breathThen, "answer", "not asked: no way up known");
			c.bot.log("气不够走下去，但看不出怎么上去：没法问换口气有没有用，当作普通的找不到路（换气层看到上不去，自己会接手）");
			return false;
		}
		int breath = (int) Math.max(0, Air.fullBudget(c.bot) - up);
		if (breath <= breathThen) {
			com.vale.helperbot.trace.Trace.event(c.bot, "move.airCheck", "target", c.target, "from", from, "has", breathThen, "up", up, "after", breath,
					"answer", "not asked: no more breath back here than now");
			c.bot.log("气不够走下去，但换完气回到这里也只剩 " + breath + " 刻（" + then + " " + breathThen + " 刻，上去要 " + (int) up + " 刻）：换气没用，不去换气");
			return false;
		}
		breathAtStart = breath;
		cancelQuestion();
		question = new Question(startSearch(from, floor, limits, c.goal, null, c.ignoreAir).trace(c.bot, "air-check"), c.goal, from, floor, limits, breathThen, breath);
		breathAtStart = -1;
		plannedAt = c.bot.tickCount;
		return true;
	}

	/**
	 * A way worth setting off on, or a breath to come back to it: to the goal, or real progress on one not proven
	 * to lead nowhere. Said here alone: back from a breath, a step a block nearer was a way too, though planning
	 * there it's none, and it swam back to the end of a sealed cave (WB9).
	 */
	private static boolean worthIt(PathJob job) {
		LocalPathfinder.Result r = job.result();
		return r.reachesGoal() || !r.steps().isEmpty() && !job.provenUnreachable() && job.progressBlocks() >= Budgets.Route.MIN_USEFUL_PROGRESS;
	}

	/** What the question out came to, once it has (see {@link #question}). */
	void pollQuestion() {
		Question asked = question;
		c.bot.perf().testWait(asked.job().paceForTests());
		if (!finished(asked.job())) {
			return;
		}
		question = null;
		if (asked.goal() != c.goal) {
			return; // (asked for another goal: nothing to say about this one)
		}
		if (asked.breath() < 0) {
			ownSearchAnswered(asked);
			return;
		}
		PathJob check = asked.job();
		LocalPathfinder.Result result = check.result();
		int airCheckBreath = asked.breath();
		c.resetStep();
		// Worth a breath by the rule the search back here would go by (see continuePlanning): to the
		// goal, or real progress on a way not proven to lead nowhere. Any step at all used to do: a
		// pocket with a few more strokes in it on a full breath, and up it went, came back, and the
		// search back here turned those strokes down; round again.
		boolean proven = check.provenUnreachable();
		double progress = check.progressBlocks();
		com.vale.helperbot.trace.Trace.event(c.bot, "move.airCheck", "target", c.target, "from", asked.from(), "has", asked.breathThen(), "after", airCheckBreath,
				"answer", worthIt(check) ? "a breath gives a way" : "a breath gives none");
		if (worthIt(check)) {
			c.path = null;
			if (!c.headUnderwater() || Air.budget(c.bot) >= airCheckBreath) {
				// It has had the breath meanwhile (the breath layer went up for one while this went on):
				// on with the way, from here.
				c.bot.log("按换完气回来时的气（" + airCheckBreath + " 刻）再搜一次：能走 " + result.steps().size() + " 步"
						+ (result.reachesGoal() ? "，能到终点" : "，近了 " + String.format("%.1f", progress) + " 格") + "；已经换过气了，接着走");
				return;
			}
			c.bot.log("按换完气回来时的气（" + airCheckBreath + " 刻）再搜一次：能走 " + result.steps().size() + " 步"
					+ (result.reachesGoal() ? "，能到终点" : "，近了 " + String.format("%.1f", progress) + " 格") + "，这口气不够走下去，先去换气");
			c.airRequested = true;
			return;
		}
		String why = result.steps().isEmpty() ? "也走不出去" : proven ? "搜完了，确定到不了" : "只近了 " + String.format("%.1f", progress) + " 格，没用";
		c.bot.log("按换完气回来时的气（" + airCheckBreath + " 刻）再搜一次" + why + "：不是气的问题，不去换气");
		deadEnd(asked.from(), "a full breath back here still finds no way on");
		c.noPathForAir = false;
		c.onNoPath();
	}

	/**
	 * The task's own search in the widest window, put by as the breath layer took over (see
	 * {@link #putBy}), has come to something. A way worth it: from where it was, not from here; planning from
	 * here finds its own. None: there was none from there, as if it had come before the breath (and, if
	 * breath was why, whether a breath would help is asked from there).
	 */
	private void ownSearchAnswered(Question asked) {
		PathJob job = asked.job();
		LocalPathfinder.Result result = job.result();
		if (worthIt(job)) {
			return;
		}
		c.resetStep();
		c.bot.log("在 ±" + asked.limits().radiusXZ() + " 格内找不到路（换气前从 " + asked.from().toShortString() + " 搜的"
				+ (result.steps().isEmpty() ? "" : "，" + result.steps().size() + " 步只近了 " + String.format("%.1f", job.progressBlocks()) + " 格") + "）：" + job.diagnose());
		double up = new com.vale.helperbot.path.Escape(c.bot.level(), c.bot.getInventory(), c.airProfile(), c.bot.movement().keptEscape()).ticks(asked.from());
		if (!c.ignoreAir && job.airRejected() > 0
				&& startAirCheck(asked.from(), asked.floor(), asked.limits(), asked.breathThen(), up, "那时")) {
			return;
		}
		deadEnd(asked.from(), "the widest search from here found no way, and not for want of air");
		c.noPathForAir = false;
		c.onNoPath();
	}

	/**
	 * There's no way on from {@code from}, it's been told (see Memory.Trip#deadEnds): for the rest of
	 * this trip a bit of the way that ends there isn't taken.
	 */
	private void deadEnd(BlockPos from, String why) {
		c.trip.deadEnds.add(from);
		c.bot.log("记下 " + from.toShortString() + "：从那里走不下去，这一趟不再去那里");
		com.vale.helperbot.trace.Trace.remember(c.bot, "trip.deadEnds", c.target, from, why);
	}

	/** Does this bit of the way end where this trip was told there's no way on (see #deadEnd)? Null if not. */
	private BlockPos endsAtDeadEnd(LocalPathfinder.Result result) {
		if (result.reachesGoal() || result.steps().isEmpty()) {
			return null;
		}
		BlockPos end = result.steps().get(result.steps().size() - 1).to();
		int r = Budgets.Route.DEAD_END_BLOCKS;
		for (BlockPos d : c.trip.deadEnds) {
			if (Math.abs(end.getX() - d.getX()) <= r && Math.abs(end.getY() - d.getY()) <= r && Math.abs(end.getZ() - d.getZ()) <= r) {
				return d;
			}
		}
		return null;
	}

	/**
	 * Does this bit of the way end where it has been on this trip? Then it isn't looking far enough: there it would see
	 * what it saw, and work out what it did. The next wider window it is; and with the widest, there it goes, on its way
	 * out of a dead end deeper than that (LP11). Under water it's the only thing that tells: how far a breath
	 * goes isn't on the map, and back at the air hole it swam in again (WB9).
	 */
	private boolean endsWhereItHasBeen(LocalPathfinder.Result result) {
		return !c.engaged && !result.reachesGoal() && !result.steps().isEmpty() && c.trip.beenBy(result.steps().get(result.steps().size() - 1).to());
	}

	/** All it can get to on this trip has been seen past, and there's no way out left (see Seen). */
	private boolean nothingLeft() {
		return !c.engaged && c.trip.seen.nothingLeft();
	}

	/**
	 * Cells it's steering around right now, and which of them a step was given up on (see
	 * MovementController#avoidUntil); expired ones are dropped. A copy: the search reads it on its own thread.
	 */
	private com.vale.helperbot.path.Avoided avoidedNow() {
		return new com.vale.helperbot.path.Avoided(current(c.bot.memory().timed.avoidUntil), current(c.bot.memory().timed.givenUpUntil));
	}

	private it.unimi.dsi.fastutil.longs.LongOpenHashSet current(it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap until) {
		it.unimi.dsi.fastutil.longs.LongOpenHashSet cells = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		for (var it = until.long2IntEntrySet().iterator(); it.hasNext(); ) {
			var e = it.next();
			if (e.getIntValue() < c.bot.tickCount) {
				it.remove(); // its time is up
			} else {
				cells.add(e.getLongKey());
			}
		}
		return cells;
	}

	/** Has the search finished? Counts its background time once, when it has. */
	private boolean finished(PathJob job) {
		if (!job.done()) {
			return false;
		}
		c.bot.perf().add(Perf.Part.BACKGROUND, job.takeNanos());
		return true;
	}

	void cancelSearches() {
		lockedSearch = false;
		if (search != null) {
			search.cancel();
			search = null;
		}
		cancelLookahead();
	}

	void cancelLookahead() {
		if (lookahead != null) {
			lookahead.cancel();
			lookahead = null;
		}
	}


	/**
	 * Runs the current search for this tick's budget. If it finds nothing useful (no path, or a
	 * partial path that barely gets closer), the next bigger window is tried.
	 */
	void continuePlanning() {
		c.bot.perf().testWait(search.paceForTests());
		if (!finished(search)) {
			return;
		}
		if (wayTargets != null && !c.engaged) {
			endWay();
			return;
		}
		if (lockedSearch) {
			endLocked();
			return;
		}
		LocalPathfinder.Result result = search.result();
		boolean wasZone = zoneSearch;
		zoneSearch = false;
		if (c.tracking && !wasZone && !result.reachesGoal() && c.target != null && c.inSight(c.target)) {
			// Keeping up with something: the small window gets there, or the whole search says (see
			// MovementController#tracking). Never a bit of the way, never the wider windows.
			c.locked = true;
			c.resetStep();
			// Two reasons, said apart: it went through all it could and there was none, or it stopped
			// at its limit of nodes before it had (under water, with the air as well, that comes soon).
			String why = search.hitNodeLimit() ? "节点到上限，没搜完" : "搜完了";
			boolean breathFirst = c.headUnderwater() && Air.budget(c.bot) < Air.UNLIMITED;
			com.vale.helperbot.trace.Trace.event(c.bot, "move.whole", "target", c.target, "from", c.feet(), "window", search.limits().radiusXZ(),
					"hitLimit", search.hitNodeLimit(), "breathFirst", breathFirst);
			if (breathFirst) {
				// Under water the whole search's no isn't believed, and it thinks standing still on what
				// breath is left (ten seconds, once). The whole search said yes before the dive; the small
				// window, a cube 33 across, says no now: whatever changed (it swam off, the way's shut,
				// breath ran short), the whole search up top says, on a full breath, where a no counts.
				c.bot.log("±" + search.limits().radiusXZ() + " 格内到不了 " + c.target.toShortString() + "（" + why + "），先上去换气，回来用全量搜索再看");
				search = null;
				c.path = null;
				c.airRequested = true;
				return;
			}
			c.bot.log("±" + search.limits().radiusXZ() + " 格内到不了 " + c.target.toShortString() + "（" + why + "），改用全量搜索");
			startLocked();
			return;
		}
		if (!wasZone && !result.reachesGoal() && !c.headUnderwater() && startZoneSearch()) {
			return;
		}
		// Not when it's known to lead nowhere: under water that would use up the breath getting
		// nearer, come up, and start over from the same answer.
		boolean proven = !wasZone && search.provenUnreachable();
		String ended = (search.hitNodeLimit() ? "，节点到上限，没搜完" : proven ? "，搜完了" : "")
				+ (search.shortOfBlocks() ? "，方块不够" : "");
		if (!wasZone && !result.reachesGoal() && nothingLeft()) {
			// (Wider windows have nothing to add: none of what it could get to is at the edge of this one.)
			c.bot.log("走得到的地方都看过了，没有别的出口，到不了 " + (c.target == null ? "（无）" : c.target.toShortString()));
			com.vale.helperbot.trace.Trace.remember(c.bot, "trip.nothingLeft", c.target, c.feet(), "everything it can get to has been seen past");
			c.trip.nothing = search.asked();
			search = null;
			c.resetStep();
			c.noPathForAir = false;
			c.onNoPath();
			return;
		}
		BlockPos deadEnd = wasZone ? null : endsAtDeadEnd(result);
		boolean wider = searchLevel < levels.length - 1, back = !wasZone && wider && endsWhereItHasBeen(result);
		boolean useful = wasZone && !result.steps().isEmpty() || worthIt(search) && deadEnd == null && !back;
		if (!useful && !wasZone && wider) {
			// The last line before a long think: if it never comes back, this says what it was doing.
			c.bot.log("±" + search.limits().radiusXZ() + " 格内没有可用的路（用了 " + (c.bot.tickCount - plannedAt) / 20.0 + " 秒" + ended
					+ (result.steps().isEmpty() ? "，一步也没有" : deadEnd != null ? "，" + result.steps().size() + " 步回到 " + deadEnd.toShortString() + "，那里走不下去"
					: back ? "，" + result.steps().size() + " 步停在这趟去过的地方"
					: "，" + result.steps().size() + " 步只近了 " + String.format("%.1f", search.progressBlocks()) + " 格") + "），扩大到 ±"
					+ window(searchLevel + 1).radiusXZ() + " 格，目标 " + (c.target == null ? "（无）" : c.target.toShortString()));
			startPlanning(searchLevel + 1);
			return;
		}
		int radius = search.limits().radiusXZ();
		PathJob finished = search;
		c.trip.nothing = finished.asked(); // (none, once a way is taken: see MovementController#adopt)
		search = null;
		c.resetStep();
		if (result.reachesGoal() && result.steps().isEmpty()) {
			c.status = MovementController.Status.ARRIVED; // it's already where the plan would have it
			c.path = null;
			c.work = result.work();
			return;
		}
		if (result.steps().isEmpty()) {
			c.bot.log("在 ±" + radius + " 格内找不到路：" + finished.diagnose());
			c.noPathForAir = finished.airRejected() > 0;
			c.onNoPath();
			return;
		}
		if (deadEnd != null) {
			// Even the widest window has only the way back to where there's no way on (see #deadEnd).
			c.bot.log("±" + radius + " 格内只有回到 " + deadEnd.toShortString() + " 的路，那里走不下去，不走");
			c.noPathForAir = false;
			c.onNoPath();
			return;
		}
		if (proven) {
			// Steps it could take, none of them to the goal, in the widest search there is.
			if (blocksFirst(finished)) {
				return; // (it was "surely no way" off an island with two blocks in the bag, standing on dirt: RB4)
			}
			c.fail(why(finished), "±" + radius + " 格内搜完了，确定到不了 " + c.target.toShortString());
			return;
		}
		c.noPathForAir = finished.airRejected() > 0;
		if (!wasZone && !worthIt(finished) && c.asksForBreath()) {
			// A step or two on what breath is left, in the widest window there is: as good as none. (Taken, it was
			// hardly off when the breath ran low, and nobody had asked: after it, back it came, WB9.)
			c.path = null;
			return;
		}
		c.bot.log("规划出 " + result.steps().size() + " 步（±" + radius + " 格，"
				+ (result.reachesGoal() ? "能到终点" : "先走一段") + ended + "）");
		c.adopt(result);
		c.trip.emptyPlans = 0;
		zoneRoute = wasZone;
		if (!wasZone && result.reachesGoal() && searchLevel > c.trip.minLevel) {
			// The way there takes a window this wide: plan again from it, not from the small one, which
			// can't see the goal and heads off the way the target lies. Under water, where it plans
			// every second, the two took turns: a step along the route, a step back.
			c.trip.minLevel = searchLevel;
			c.trip.escalatedAtDistance = c.remaining(c.bot.blockPosition());
		}
	}

	/**
	 * Think while walking: when the current (partial) path is nearly done, start planning the next
	 * stretch from where it ends, a little each tick, so it's ready on arrival and the bot doesn't
	 * stop to think. Only once the remaining steps won't change the world (no digging or placing
	 * left), since the search sees the world as it is now.
	 */
	void advanceLookahead() {
		if (lookahead != null) {
			c.bot.perf().testWait(lookahead.paceForTests());
			finished(lookahead); // only to count its time; it's taken at the end of the c.path
			return;
		}
		if (c.path == null || c.routeReachesGoal() || c.replanRequested || zoneRoute || c.path.size() - c.index > Budgets.Movement.LOOKAHEAD_STEPS) {
			return;
		}
		for (int i = c.index; i < c.path.size(); i++) {
			PathStep step = c.path.get(i);
			if (step.changesWorld()) {
				return;
			}
		}
		BlockPos end = c.path.get(c.path.size() - 1).to();
		double endFloor = Foothold.footing(c.bot.level(), end);
		if (!Double.isFinite(endFloor)) {
			return; // (nowhere to go on from yet)
		}
		breathAtStart = c.pathAir.isEmpty() ? -1 : c.pathAir.get(c.pathAir.size() - 1);
		spareAtStart = Math.max(0, Mode.spareHealth(c.bot.getHealth()) - c.hurtAhead());
		lookahead = startSearch(end, endFloor, levels[c.trip.minLevel]).trace(c.bot, "lookahead");
		breathAtStart = -1;
		spareAtStart = -1;
	}

	/**
	 * At the end of the path, standing there for the next stretch, still being worked out: thinking,
	 * not stuck (see MovementController#watchdog).
	 */
	boolean waitingForLookahead() {
		return lookahead != null && c.path != null && c.index >= c.path.size();
	}

	/**
	 * At the end of the current path: continue straight onto the next stretch if the lookahead
	 * found a good one. Returns false if a normal (standing) re-plan is needed instead.
	 */
	boolean switchToLookahead() {
		PathJob next = lookahead;
		lookahead = null;
		if (next == null || c.replanRequested || c.path == null || !c.feet().equals(c.path.get(c.path.size() - 1).to())) {
			if (next != null) {
				next.cancel();
			}
			return false;
		}
		// (Waiting for it at the end, a real tick's time per tick in tests too, as while walking:
		// sprinting ahead of it here, the wait looked many ticks longer than in a real game.)
		c.bot.perf().testWait(next.paceForTests());
		long started = System.nanoTime();
		next.await(Budgets.Route.PLAN_WAIT_NANOS);
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
		if (!finished(next)) {
			lookahead = next; // almost always done by now; if not, finish it next tick
			return true;
		}
		LocalPathfinder.Result result = next.result();
		boolean useful = result.reachesGoal()
				|| (!c.tracking && worthIt(next) && endsAtDeadEnd(result) == null && !endsWhereItHasBeen(result) && !nothingLeft());
		if (!useful || next.provenUnreachable() || (!result.reachesGoal() && ProtectionZones.isProtected(c.bot.level(), c.feet()))) {
			return false; // let the normal planner try (and widen the search if needed)
		}
		c.adopt(result);
		c.trip.emptyPlans = 0;
		c.resetStep();
		return true;
	}
}
