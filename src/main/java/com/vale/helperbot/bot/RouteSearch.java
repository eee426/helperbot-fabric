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
import com.vale.helperbot.path.Snapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;

/**
 * Which search to run, and what to make of it: the windows for where it can't see, one whole search
 * for what it can (see MovementController#goTo), the flood for many targets in the water, the
 * search through a protected area, and planning the next stretch while it walks. The searching itself
 * is LocalPathfinder's, on a background thread; following what comes of it is the movement controller's.
 * What's under way is kept with the rest of what the movement is at (see Going), not here.
 */
final class RouteSearch {
	private final MovementController c;

	RouteSearch(MovementController c) {
		this.c = c;
	}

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
		ZoneExit exit = c.go.leaving != null ? c.go.leaving : ZoneExit.at(c.bot.level(), from);
		if (exit == null) {
			return false;
		}
		PathGoal searchGoal = c.go.goal;
		java.util.function.ToDoubleFunction<BlockPos> ahead = null;
		int reach = Math.max(LocalPathfinder.LEVELS[2].radiusXZ(), (int) Math.sqrt(from.distSqr(c.go.target)) + 16);
		if (c.go.leaving != null) {
			// At the cheapest a block across goes for, as the cost map prices (walking it was, and swimming
			// may be cheaper).
			double least = LocalPathfinder.leastAcross(c.go.mode);
			ahead = p -> exit.blocksOut(p) * least;
		} else if (!exit.contains(c.go.target)) {
			// Going through: any way out nearer the target than here will do. One further off is the
			// way it came in, and it would come straight back in.
			PathGoal original = c.go.goal;
			BlockPos to = c.go.target;
			double now = flatDistSq(from, to);
			// Priced by the target alone (see PathGoal#orAlso): the way out is found on the way there.
			searchGoal = PathGoal.orAlso(original, (w, p, f) -> exit.outside(w, p) && flatDistSq(p, to) < now);
		}
		int radius = Math.min(reach, (c.bot.level().getServer().getPlayerList().getViewDistance() + 1) * 16);
		LocalPathfinder.Limits last = LocalPathfinder.LEVELS[2];
		c.bot.log("在保护区里，一次搜完 ±" + radius + " 格" + (c.go.leaving != null ? "找出口" : "，目标 " + c.go.target.toShortString()));
		if (c.go.search != null) {
			c.go.search.cancel();
		}
		started(startSearch(from, c.floor(), new LocalPathfinder.Limits(radius, last.up(), last.down(), Budgets.Route.ZONE_NODES), searchGoal, c.go.target, c.go.horizontalOnly, ahead, true)
				.trace(c.bot, "zone"), from);
		c.go.zoneSearch = true;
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
		for (BlockPos t : c.go.wayTargets) {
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
		started(startSearch(Snapshot.box(level, minX, lowest, minZ, maxX, top, maxZ), from, c.floor(), limits, c.go.goal, c.go.target, c.go.horizontalOnly, null, true, true)
				.trace(c.bot, c.go.wayDug ? "way-dig" : "way"), from);
		c.go.zoneSearch = false;
	}

	/** What the search of MovementController#findWay came to. */
	private void endWay() {
		PathJob job = c.go.search;
		c.go.search = null;
		c.inHand.resetStep();
		if (!job.result().reachesGoal() && !c.go.wayDug && !c.headUnderwater()) {
			// The flood digs nothing: a wall of rock is the end of it, and from a dry mine that's most
			// ways in. Once, for the nearest: going through them all takes minutes, for what's mostly no.
			c.go.wayDug = true;
			c.bot.log("不挖到不了（" + job.nodes() + " 格），查一次最近的能不能挖过去");
			startLocked();
			return;
		}
		if (c.go.lockedSearch) {
			c.go.searchedNodes += job.nodes();
			if (lookWider(job)) {
				return;
			}
		}
		c.go.lockedSearch = false;
		int targets = c.go.wayTargets.size();
		c.go.wayTargets = null;
		LocalPathfinder.Result result = job.result();
		c.bot.log("一次搜完 " + targets + " 个目标：" + job.nodes() + " 格，用了 " + (c.bot.tickCount - c.go.searchedAt) / 20.0 + " 秒，"
				+ (result.reachesGoal() ? result.steps().size() + " 步能到" : job.hitNodeLimit() ? "到上限也没搜到" : "都到不了"));
		if (!result.reachesGoal()) {
			c.bot.log(job.diagnose());
			c.fail(why(job), "一次搜完了，都到不了" + unfinished(job));
			return;
		}
		if (result.steps().isEmpty()) {
			there(result);
			return;
		}
		c.adopt(result, false);
		c.go.trip.emptyPlans = 0;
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

	/** The box around the bot and where it's going (see {@link #box}), one search, to the end (and maybe a wider one: {@link #lookWider}): see MovementController#goTo. */
	void startLocked() {
		c.go.searchedNodes = 0;
		startLocked(Budgets.Route.LOCK_MARGIN, c.go.trip.lockNodes);
	}

	/**
	 * It found no way, but from somewhere it got to there was one on past a side of the box: whether that one leads round to
	 * the target it hasn't seen, and "surely no way there" was said of a target behind a long wall (LP16). So once more, further to the
	 * sides, as far as the box goes for a target at the very edge of what it searches whole (see Budgets.Movement#LOCK_RANGE) and no further. Where nothing led out of the box, shut in, that's
	 * the answer: it's most of them. False if it's not to be looked at again.
	 */
	private boolean lookWider(PathJob job) {
		int across = job.limits().radiusXZ() - c.go.lockedMargin; // (what the box went out to, less what it went past that)
		int wider = Math.min(Budgets.Route.LOCK_WIDER, Budgets.Movement.LOCK_RANGE + Budgets.Route.LOCK_MARGIN - across);
		if (job.result().reachesGoal() || job.hitNodeLimit() || !job.moreToTheSides() || c.go.lockedMargin >= wider) {
			return false;
		}
		c.bot.log("框外 " + c.go.lockedMargin + " 格内没有路（" + job.nodes() + " 格，用了 " + (c.bot.tickCount - c.go.searchedAt) / 20.0 + " 秒），但还有路通到框外，放大到框外 " + wider + " 格再看一次");
		com.vale.helperbot.trace.Trace.event(c.bot, "move.wider", "target", c.go.target, "from", c.feet(), "margin", c.go.lockedMargin, "wider", wider, "nodes", job.nodes());
		startLocked(wider, Math.min(Budgets.Route.LOCK_WIDER_NODES, Math.max(1, c.go.trip.lockNodes - c.go.searchedNodes)));
		return true;
	}

	private void startLocked(int margin, int nodes) {
		c.go.wayOut = null; // (this one says)
		c.go.lockedMargin = margin;
		c.go.zoneSearch = false;
		BlockPos from = c.feet();
		LocalPathfinder.Limits limits = box(from, margin, nodes);
		long started = System.nanoTime();
		Snapshot world = Snapshot.around(c.bot.level(), from, limits, c.airProfile().limited());
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
		// The kernel's own estimate, from the blocks (see BlockMap). It was the trip estimate, which took
		// the sea for rock: 21 blocks down in a pool was 10000 ticks off, and the way was never found (W34).
		started(startSearch(world, from, c.floor(), limits, c.go.goal, c.go.target, c.go.horizontalOnly, null, true, false).trace(c.bot, "locked"), from);
		c.go.lockedSearch = true;
		c.go.search.await(Budgets.Route.PLAN_WAIT_NANOS);
	}

	/**
	 * Round {@code from} and the target, so far past them ({@code margin} to the sides). A goal that holds round many places (see
	 * PathGoal#places) has them all in it, from the nearest on: what's past the box can't be got to, however short the way, and which of
	 * them is the quickest to get to nobody knows yet. As many as the cost map can take in; the furthest are left out.
	 */
	private LocalPathfinder.Limits box(BlockPos from, int margin, int nodes) {
		List<BlockPos> ends = new java.util.ArrayList<>();
		if (c.go.wayTargets == null) { // (if there are any, this is the look after the flood, for the nearest alone: see #endWay)
			c.go.goal.places().stream().filter(p -> p.from() != null).forEach(p -> ends.add(BlockPos.containing(p.from())));
			ends.sort(java.util.Comparator.comparingDouble(from::distSqr));
		}
		ends.add(0, c.go.target);
		int across = 0, up = 0, down = 0;
		LocalPathfinder.Limits box = null;
		for (BlockPos at : ends) {
			across = Math.max(across, Math.max(Math.abs(at.getX() - from.getX()), Math.abs(at.getZ() - from.getZ())));
			up = Math.max(up, at.getY() - from.getY());
			down = Math.max(down, from.getY() - at.getY());
			LocalPathfinder.Limits more = new LocalPathfinder.Limits(across + margin, up + Budgets.Route.LOCK_MARGIN, down + Budgets.Route.LOCK_MARGIN, nodes);
			if (box != null && !more.fitsMap()) {
				break;
			}
			box = more;
		}
		return box;
	}

	/** What {@link #startLocked} came to. No is only believed with the head out: see {@link MovementController.Why#NO_WAY}. */
	private void endLocked() {
		PathJob job = c.go.search;
		c.go.search = null;
		c.go.lockedSearch = false;
		c.inHand.resetStep();
		c.go.searchedNodes += job.nodes();
		c.go.searchedBox = job.limits();
		LocalPathfinder.Result result = job.result();
		if (result.reachesGoal()) {
			if (result.steps().isEmpty()) {
				there(result);
				return;
			}
			c.bot.log("规划出 " + result.steps().size() + " 步（全量，能到终点）");
			c.adopt(result, false);
			c.go.trip.emptyPlans = 0;
			return;
		}
		c.bot.log("全量搜了 " + job.nodes() + " 格，用了 " + (c.bot.tickCount - c.go.searchedAt) / 20.0 + " 秒，" + (job.hitNodeLimit() ? "到上限了" : "搜完了")
				+ "，到不了 " + c.go.target.toShortString());
		c.go.route = null;
		if (c.headUnderwater() && Air.budget(c.bot) < Air.UNLIMITED) {
			c.go.airRequested = true; // with its breath running, that says little: again from up there
			return;
		}
		if (startZoneSearch() || lookWider(job) || blocksFirst(job)) {
			return;
		}
		// (Of many, one that stopped at its limit says nothing of any one of them: it went after what looked the quickest to get to. Not so the
		// flood, which goes out every way alike: see #endWay.)
		c.fail(job.hitNodeLimit() && c.go.goal.places().size() > 1 ? MovementController.Why.MISHAP : why(job),
				"全量搜索到不了 " + c.go.target.toShortString() + unfinished(job));
	}

	/**
	 * It went through all there was to go through and there's no way, that is, with the blocks it has: where it had too few for
	 * a bridge or a pillar, that might do, so some more first, once (see MovementController#wantsBlocks). Asked before any "no way there".
	 */
	private boolean blocksFirst(PathJob job) {
		if (!job.shortOfBlocks() || c.go.trip.emptyPlans > 0 || !c.askForBlocks()) {
			return false;
		}
		c.go.wholeForBlocks = true;
		c.go.trip.emptyPlans++;
		c.go.route = null;
		return true;
	}

	/**
	 * The way back onto the route in hand, to any of the cells it can be gone on with from (see Route#joins), whichever gets it to the
	 * furthest of them soonest: in the smallest window the nearest of them is in, gone through to the end.
	 */
	void startRejoin(java.util.Map<BlockPos, Integer> joins) {
		cancelSearches();
		Route route = c.go.route;
		int last = joins.values().stream().mapToInt(i -> i).max().orElseThrow();
		java.util.Map<BlockPos, Double> left = new java.util.HashMap<>();
		joins.forEach((cell, step) -> left.put(cell, route.ticks(step, last)));
		PathGoal goal = new PathGoal() {
			@Override
			public boolean test(net.minecraft.world.level.BlockGetter world, BlockPos feet, double floor) {
				return left.containsKey(feet);
			}

			@Override
			public double extraWork(net.minecraft.world.level.BlockGetter world, BlockPos feet, double floor) {
				return left.getOrDefault(feet, 0.0);
			}

			@Override
			public List<Place> places() {
				return left.keySet().stream().map(cell -> new Place(net.minecraft.world.phys.Vec3.atBottomCenterOf(cell), 0)).toList();
			}
		};
		BlockPos from = c.feet();
		BlockPos nearest = joins.keySet().stream().min(java.util.Comparator.comparingDouble(from::distSqr)).orElseThrow();
		LocalPathfinder.Limits window = null;
		for (LocalPathfinder.Limits w : LocalPathfinder.levels(c.headUnderwater())) {
			if (window == null || !window.holds(from, nearest)) {
				window = w;
			}
		}
		started(startSearch(from, c.floor(), window, goal, nearest, false, null, true).trace(c.bot, "rejoin"), from);
		c.go.joins = joins;
		c.go.search.await(Budgets.Route.PLAN_WAIT_NANOS);
	}

	/** What {@link #startRejoin} came to: on along the route, or, with no way back near here, the whole way over again. */
	private void endRejoin() {
		LocalPathfinder.Result back = c.go.search.result();
		java.util.Map<BlockPos, Integer> joins = c.go.joins;
		BlockPos end = back.steps().isEmpty() ? c.go.searchFrom : back.steps().get(back.steps().size() - 1).to();
		int radius = c.go.search.limits().radiusXZ();
		c.go.search = null;
		c.go.joins = null;
		c.inHand.resetStep();
		if (back.reachesGoal() && joins.containsKey(end)) {
			c.rejoin(back, joins.get(end));
		} else {
			c.replan("±" + radius + " 格内接不回原来的路");
		}
	}

	/** The search under way from now on. */
	private void started(PathJob job, BlockPos from) {
		c.go.search = job;
		c.go.searchFrom = from;
		c.go.searchedAt = c.bot.tickCount;
	}

	/** It's where it was going as it is, says a search; that's where it was when it asked: not there now, it asks again. */
	private void there(LocalPathfinder.Result result) {
		if (c.feet().equals(c.go.searchFrom)) {
			c.comesOut(result);
			c.go.route = new Route(result, c.feet(), c.go.goal, false);
			if (!c.body.recentre()) { // (else it's there once it's in the middle: see MovementController#goOn)
				c.arrived(result.work());
			}
		} else {
			c.replan("想好的时候已经不在原来站的地方了");
		}
	}

	void startPlanning(int levelIndex) {
		if (c.go.locked) {
			startLocked();
			return;
		}
		c.go.zoneSearch = false;
		if (levelIndex == c.go.trip.minLevel) {
			c.go.levels = LocalPathfinder.levels(c.headUnderwater());
		}
		c.go.searchLevel = levelIndex;
		if (c.go.search != null) {
			c.go.search.cancel();
		}
		c.go.searchFloor = c.floor();
		c.go.searchBreath = Air.budget(c.bot);
		// On the way up for air the window is gone through to the end (see LocalPathfinder#whole): the
		// goal is anywhere to breathe, and the place it heads for is only straight up. As a partial
		// search it stopped at the window's edge, under a lid of rock 18 up, with the air 8 blocks off
		// to the side under a wall, and drowned there.
		started(startSearch(c.feet(), c.floor(), window(levelIndex), c.go.forAir).trace(c.bot, "level-" + levelIndex), c.feet());
		long started = System.nanoTime();
		c.go.search.await(Budgets.Route.PLAN_WAIT_NANOS);
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
	}

	/**
	 * The window of that level. On the way up for air it holds all of the way up there is, as long as the table says it
	 * takes: that's what let it come down here (see Air#enough), and what's looked through after may not be less. It
	 * may be 54 blocks off on a plain breath, and the widest window went 24 up and 32 down: past that there was "no
	 * way", and straight up it went, digging (AF11-AF13).
	 */
	private LocalPathfinder.Limits window(int level) {
		return c.go.forAir ? c.go.levels[level].holding(Air.blocks(c.escapeTicks())) : c.go.levels[level];
	}

	/**
	 * Starts a search in the background, on a copy of the blocks around it and of everything else
	 * it reads (tools, cells to avoid, the last route), so it never touches what the server thread
	 * is changing meanwhile. The copying is timed as pathfinding on the server thread.
	 */
	private PathJob startSearch(BlockPos start, double startFloor, LocalPathfinder.Limits limits, boolean whole) {
		return startSearch(start, startFloor, limits, c.go.goal, c.go.target, c.go.horizontalOnly, null, whole);
	}

	private PathJob startSearch(BlockPos start, double startFloor, LocalPathfinder.Limits limits, PathGoal goal, BlockPos target, boolean horizontalOnly,
								java.util.function.ToDoubleFunction<BlockPos> ahead, boolean whole) {
		return startSearch(Snapshot.around(c.bot.level(), start, limits, c.airProfile().limited()), start, startFloor, limits, goal, target, horizontalOnly, ahead, whole, false);
	}

	private PathJob startSearch(Snapshot world, BlockPos start, double startFloor, LocalPathfinder.Limits limits, PathGoal goal, BlockPos target, boolean horizontalOnly,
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
			favored.addAll(c.go.toWalk); // (thinking ahead from the path's end, all of it is behind)
		}
		LocalPathfinder finder = new LocalPathfinder(world, tools, c.go.mode, spare, start, startFloor,
				goal, target, horizontalOnly, limits, avoided, air, favored.isEmpty() ? LocalPathfinder.NO_ROUTE : favored::contains,
				whole, ahead, reachOnly).keeping(c.bot.movement().keptEscape()).reusing(c.bot.movement().keptMaps(), favored).seeing(c.onErrand() ? null : c.go.trip.seen);
		if (reachOnly) {
			int lowest = start.getY(), highest = lowest;
			for (BlockPos t : c.go.wayTargets) {
				lowest = Math.min(lowest, t.getY());
				highest = Math.max(highest, t.getY());
			}
			finder.between(lowest - Budgets.Route.WAY_MARGIN, highest + Budgets.Route.WAY_MARGIN);
		}
		if (c.go.forAir) {
			finder.forAir(c.hands.digOut());
		}
		// (A fight's doesn't wait either: the task's own may be going on in the background, put by.)
		PathJob job = new PathJob(finder, c.go.forAir || c.onErrand() && !whole)
				.asked(new Asked(c.go.goal, world, limits, start, startFloor, tools, spare, air, avoided, null));
		c.bot.perf().add(Perf.Part.PATHFIND, System.nanoTime() - started);
		return job;
	}

	/**
	 * Would the last search that came to nothing (see Memory.Trip#nothing) be asked the very same again, from here and now? At the
	 * end of a bridge in the Nether the widest was gone through twice, half a minute each, one after the other, and of
	 * twelve the second never found what the first hadn't (docs/data/nether-bridge-2026-12-24.txt).
	 */
	boolean sameAgain() {
		Asked then = c.go.trip.nothing;
		if (then == null) {
			return false;
		}
		Air.Profile air = c.airProfile();
		return then.same(new Asked(c.go.goal, Snapshot.around(c.bot.level(), c.feet(), then.limits(), air.limited()), then.limits(), c.feet(), c.floor(),
				com.vale.helperbot.game.Digging.copyBag(c.bot), Mode.spareHealth(c.bot.getHealth()), air, avoidedNow(), null));
	}

	/** A search for further along: the breath the plan has for there, not what it has now. -1: now. */
	private int breathAtStart = -1;
	/** The same for the health it has to spare by then (see Mode#spareHealth). */
	private int spareAtStart = -1;

	/**
	 * A search asked from a place, whose answer is about that place wherever it is when it comes: whether
	 * a breath would help (see {@link #startAirCheck}; {@code breath}, the breath it would have back
	 * there), or the task's own search in the widest window, under water, when the breath layer took
	 * over (-1; {@code breathThen}, the breath it set off on). Each used to be the search under way, and
	 * the breath layer planning its way up in its place dropped it: nothing from the end of a sealed
	 * cave was never heard, nor whether a breath would help there, and down it went again after the
	 * breath, the same (WB4). Now it goes on in the background, put by with the task (see
	 * Going), and back from the breath its answer is there.
	 */
	record Question(PathJob job, PathGoal goal, BlockPos from, double floor, LocalPathfinder.Limits limits, int breathThen, int breath) {
	}

	void cancelQuestion() {
		if (c.go.question != null) {
			c.go.question.job().cancel();
			c.go.question = null;
		}
	}

	/**
	 * Of what it's looking for, what's kept as the breath layer takes over: the question out, or as one the search under way if it's
	 * the widest window's, under water (a no from there is the one that counts, and the breath is what cut it short). It goes on.
	 */
	void keepQuestionOnly() {
		if (c.go.question == null && c.go.search != null && !c.go.lockedSearch && !c.go.zoneSearch && c.go.joins == null && c.go.wayTargets == null
				&& c.go.searchLevel == c.go.levels.length - 1 && c.headUnderwater()) {
			c.go.question = new Question(c.go.search, c.go.goal, c.go.searchFrom, c.go.searchFloor, c.go.levels[c.go.searchLevel], c.go.searchBreath, -1);
			c.go.search = null;
		}
		cancelSearches();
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
		return startAirCheck(c.feet(), c.floor(), c.go.levels[c.go.searchLevel], Air.budget(c.bot), c.escapeTicks(), "现在");
	}

	/** The same from {@code from}, where it had {@code breathThen} and the way up takes {@code up} ticks. */
	private boolean startAirCheck(BlockPos from, double floor, LocalPathfinder.Limits limits, int breathThen, double up, String then) {
		if (Double.isInfinite(up)) {
			com.vale.helperbot.trace.Trace.event(c.bot, "move.airCheck", "target", c.go.target, "from", from, "has", breathThen, "answer", "not asked: no way up known");
			c.bot.log("气不够走下去，但看不出怎么上去：没法问换口气有没有用，当作普通的找不到路（换气层看到上不去，自己会接手）");
			return false;
		}
		int breath = (int) Math.max(0, Air.fullBudget(c.bot) - up);
		if (breath <= breathThen) {
			com.vale.helperbot.trace.Trace.event(c.bot, "move.airCheck", "target", c.go.target, "from", from, "has", breathThen, "up", up, "after", breath,
					"answer", "not asked: no more breath back here than now");
			c.bot.log("气不够走下去，但换完气回到这里也只剩 " + breath + " 刻（" + then + " " + breathThen + " 刻，上去要 " + (int) up + " 刻）：换气没用，不去换气");
			return false;
		}
		breathAtStart = breath;
		cancelQuestion();
		c.go.question = new Question(startSearch(from, floor, limits, c.go.forAir).trace(c.bot, "air-check"), c.go.goal, from, floor, limits, breathThen, breath);
		breathAtStart = -1;
		c.go.searchedAt = c.bot.tickCount;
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
		Question asked = c.go.question;
		c.bot.perf().testWait(asked.job().paceForTests());
		if (!finished(asked.job())) {
			return;
		}
		c.go.question = null;
		if (asked.goal() != c.go.goal) {
			return; // (asked for another goal: nothing to say about this one)
		}
		if (asked.breath() < 0) {
			ownSearchAnswered(asked);
			return;
		}
		PathJob check = asked.job();
		LocalPathfinder.Result result = check.result();
		int airCheckBreath = asked.breath();
		c.inHand.resetStep();
		// Worth a breath by the rule the search back here would go by (see continuePlanning): to the
		// goal, or real progress on a way not proven to lead nowhere. Any step at all used to do: a
		// pocket with a few more strokes in it on a full breath, and up it went, came back, and the
		// search back here turned those strokes down; round again.
		boolean proven = check.provenUnreachable();
		double progress = check.progressBlocks();
		com.vale.helperbot.trace.Trace.event(c.bot, "move.airCheck", "target", c.go.target, "from", asked.from(), "has", asked.breathThen(), "after", airCheckBreath,
				"answer", worthIt(check) ? "a breath gives a way" : "a breath gives none");
		if (worthIt(check)) {
			c.go.route = null;
			if (!c.headUnderwater() || Air.budget(c.bot) >= airCheckBreath) {
				// It has had the breath meanwhile (the breath layer went up for one while this went on):
				// on with the way, from here.
				c.bot.log("按换完气回来时的气（" + airCheckBreath + " 刻）再搜一次：能走 " + result.steps().size() + " 步"
						+ (result.reachesGoal() ? "，能到终点" : "，近了 " + String.format("%.1f", progress) + " 格") + "；已经换过气了，接着走");
				return;
			}
			c.bot.log("按换完气回来时的气（" + airCheckBreath + " 刻）再搜一次：能走 " + result.steps().size() + " 步"
					+ (result.reachesGoal() ? "，能到终点" : "，近了 " + String.format("%.1f", progress) + " 格") + "，这口气不够走下去，先去换气");
			c.go.airRequested = true;
			return;
		}
		String why = result.steps().isEmpty() ? "也走不出去" : proven ? "搜完了，确定到不了" : "只近了 " + String.format("%.1f", progress) + " 格，没用";
		c.bot.log("按换完气回来时的气（" + airCheckBreath + " 刻）再搜一次" + why + "：不是气的问题，不去换气");
		deadEnd(asked.from(), "a full breath back here still finds no way on");
		c.go.noPathForAir = false;
		c.onNoPath();
	}

	/**
	 * The task's own search in the widest window, put by as the breath layer took over (see
	 * {@link #keepQuestionOnly}), has come to something. A way worth it: from where it was, not from here; planning from
	 * here finds its own. None: there was none from there, as if it had come before the breath (and, if
	 * breath was why, whether a breath would help is asked from there).
	 */
	private void ownSearchAnswered(Question asked) {
		PathJob job = asked.job();
		LocalPathfinder.Result result = job.result();
		if (worthIt(job)) {
			return;
		}
		c.inHand.resetStep();
		c.bot.log("在 ±" + asked.limits().radiusXZ() + " 格内找不到路（换气前从 " + asked.from().toShortString() + " 搜的"
				+ (result.steps().isEmpty() ? "" : "，" + result.steps().size() + " 步只近了 " + String.format("%.1f", job.progressBlocks()) + " 格") + "）：" + job.diagnose());
		double up = new com.vale.helperbot.path.Escape(c.bot.level(), c.bot.getInventory(), c.airProfile(), c.bot.movement().keptEscape()).ticks(asked.from());
		if (!c.go.forAir && job.airRejected() > 0
				&& startAirCheck(asked.from(), asked.floor(), asked.limits(), asked.breathThen(), up, "那时")) {
			return;
		}
		deadEnd(asked.from(), "the widest search from here found no way, and not for want of air");
		c.go.noPathForAir = false;
		c.onNoPath();
	}

	/**
	 * There's no way on from {@code from}, it's been told (see Memory.Trip#deadEnds): for the rest of
	 * this trip a bit of the way that ends there isn't taken.
	 */
	private void deadEnd(BlockPos from, String why) {
		c.go.trip.deadEnds.add(from);
		c.bot.log("记下 " + from.toShortString() + "：从那里走不下去，这一趟不再去那里");
		com.vale.helperbot.trace.Trace.remember(c.bot, "trip.deadEnds", c.go.target, from, why);
	}

	/** Does this bit of the way end where this trip was told there's no way on (see #deadEnd)? Null if not. */
	private BlockPos endsAtDeadEnd(LocalPathfinder.Result result) {
		if (result.reachesGoal() || result.steps().isEmpty()) {
			return null;
		}
		BlockPos end = result.steps().get(result.steps().size() - 1).to();
		int r = Budgets.Route.DEAD_END_BLOCKS;
		for (BlockPos d : c.go.trip.deadEnds) {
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
		return !c.onErrand() && !result.reachesGoal() && !result.steps().isEmpty() && c.go.trip.beenBy(result.steps().get(result.steps().size() - 1).to());
	}

	/** All it can get to on this trip has been seen past, and there's no way out left (see Seen). */
	private boolean nothingLeft() {
		return !c.onErrand() && c.go.trip.seen.nothingLeft();
	}

	/**
	 * Cells it's steering around right now, and which of them a step was given up on (see
	 * Memory.Timed#avoidUntil); expired ones are dropped. A copy: the search reads it on its own thread.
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
		c.go.lockedSearch = false;
		c.go.zoneSearch = false;
		c.go.joins = null;
		if (c.go.search != null) {
			c.go.search.cancel();
			c.go.search = null;
		}
		cancelLookahead();
	}

	void cancelLookahead() {
		if (c.go.lookahead != null) {
			c.go.lookahead.cancel();
			c.go.lookahead = null;
		}
	}


	/**
	 * Runs the current search for this tick's budget. If it finds nothing useful (no path, or a
	 * partial path that barely gets closer), the next bigger window is tried.
	 */
	void continuePlanning() {
		c.bot.perf().testWait(c.go.search.paceForTests());
		if (!finished(c.go.search)) {
			return;
		}
		if (c.go.wayTargets != null) {
			endWay();
			return;
		}
		if (c.go.joins != null) {
			endRejoin();
			return;
		}
		if (c.go.lockedSearch) {
			endLocked();
			return;
		}
		LocalPathfinder.Result result = c.go.search.result();
		boolean wasZone = c.go.zoneSearch;
		c.go.zoneSearch = false;
		if (c.go.tracking && !wasZone && !result.reachesGoal() && c.go.target != null && c.inSight(c.go.target)) {
			// Keeping up with something: the small window gets there, or the whole search says (see
			// MovementController#follow). Never a bit of the way, never the wider windows.
			if (c.holder() == BotPlayer.Layer.COMBAT) {
				// (But not for a fight: what it's after is well inside that window, and the whole search takes a slow machine
				// longer than it stays after one it can't get at, standing there. A zombie over a ravine isn't worth that: L8.)
				PathJob job = c.go.search;
				c.go.search = null;
				c.fail(why(job), "±" + job.limits().radiusXZ() + " 格内到不了 " + c.go.target.toShortString() + unfinished(job));
				return;
			}
			c.go.locked = true;
			c.inHand.resetStep();
			// Two reasons, said apart: it went through all it could and there was none, or it stopped
			// at its limit of nodes before it had (under water, with the air as well, that comes soon).
			String why = c.go.search.hitNodeLimit() ? "节点到上限，没搜完" : "搜完了";
			boolean breathFirst = c.headUnderwater() && Air.budget(c.bot) < Air.UNLIMITED;
			com.vale.helperbot.trace.Trace.event(c.bot, "move.whole", "target", c.go.target, "from", c.feet(), "window", c.go.search.limits().radiusXZ(),
					"hitLimit", c.go.search.hitNodeLimit(), "breathFirst", breathFirst);
			if (breathFirst) {
				// Under water the whole search's no isn't believed, and it thinks standing still on what
				// breath is left (ten seconds, once). The whole search said yes before the dive; the small
				// window, a cube 33 across, says no now: whatever changed (it swam off, the way's shut,
				// breath ran short), the whole search up top says, on a full breath, where a no counts.
				c.bot.log("±" + c.go.search.limits().radiusXZ() + " 格内到不了 " + c.go.target.toShortString() + "（" + why + "），先上去换气，回来用全量搜索再看");
				c.go.search = null;
				c.go.route = null;
				c.go.airRequested = true;
				return;
			}
			c.bot.log("±" + c.go.search.limits().radiusXZ() + " 格内到不了 " + c.go.target.toShortString() + "（" + why + "），改用全量搜索");
			startLocked();
			return;
		}
		if (!wasZone && !result.reachesGoal() && !c.headUnderwater() && startZoneSearch()) {
			return;
		}
		// Not when it's known to lead nowhere: under water that would use up the breath getting
		// nearer, come up, and start over from the same answer.
		boolean proven = !wasZone && c.go.search.provenUnreachable();
		String ended = (c.go.search.hitNodeLimit() ? "，节点到上限，没搜完" : proven ? "，搜完了" : "")
				+ (c.go.search.shortOfBlocks() ? "，方块不够" : "");
		if (!wasZone && !result.reachesGoal() && nothingLeft()) {
			// (Wider windows have nothing to add: none of what it could get to is at the edge of this one.)
			c.bot.log("走得到的地方都看过了，没有别的出口，到不了 " + (c.go.target == null ? "（无）" : c.go.target.toShortString()));
			com.vale.helperbot.trace.Trace.remember(c.bot, "trip.nothingLeft", c.go.target, c.feet(), "everything it can get to has been seen past");
			c.go.trip.nothing = c.go.search.asked();
			c.go.search = null;
			c.inHand.resetStep();
			c.go.noPathForAir = false;
			c.onNoPath();
			return;
		}
		BlockPos deadEnd = wasZone ? null : endsAtDeadEnd(result);
		boolean wider = c.go.searchLevel < c.go.levels.length - 1, back = !wasZone && wider && endsWhereItHasBeen(result);
		boolean useful = wasZone && !result.steps().isEmpty() || worthIt(c.go.search) && deadEnd == null && !back;
		if (!useful && !wasZone && wider) {
			// The last line before a long think: if it never comes back, this says what it was doing.
			c.bot.log("±" + c.go.search.limits().radiusXZ() + " 格内没有可用的路（用了 " + (c.bot.tickCount - c.go.searchedAt) / 20.0 + " 秒" + ended
					+ (result.steps().isEmpty() ? "，一步也没有" : deadEnd != null ? "，" + result.steps().size() + " 步回到 " + deadEnd.toShortString() + "，那里走不下去"
					: back ? "，" + result.steps().size() + " 步停在这趟去过的地方"
					: "，" + result.steps().size() + " 步只近了 " + String.format("%.1f", c.go.search.progressBlocks()) + " 格") + "），扩大到 ±"
					+ window(c.go.searchLevel + 1).radiusXZ() + " 格，目标 " + (c.go.target == null ? "（无）" : c.go.target.toShortString()));
			startPlanning(c.go.searchLevel + 1);
			return;
		}
		int radius = c.go.search.limits().radiusXZ();
		PathJob finished = c.go.search;
		c.go.trip.nothing = finished.asked(); // (none, once a way is taken: see MovementController#adopt)
		c.go.search = null;
		c.inHand.resetStep();
		if (result.reachesGoal() && result.steps().isEmpty()) {
			there(result);
			return;
		}
		if (result.steps().isEmpty()) {
			c.bot.log("在 ±" + radius + " 格内找不到路：" + finished.diagnose());
			c.go.noPathForAir = finished.airRejected() > 0;
			c.onNoPath();
			return;
		}
		if (deadEnd != null) {
			// Even the widest window has only the way back to where there's no way on (see #deadEnd).
			c.bot.log("±" + radius + " 格内只有回到 " + deadEnd.toShortString() + " 的路，那里走不下去，不走");
			c.go.noPathForAir = false;
			c.onNoPath();
			return;
		}
		if (proven) {
			// Steps it could take, none of them to the goal, in the widest search there is.
			if (blocksFirst(finished)) {
				return; // (it was "surely no way" off an island with two blocks in the bag, standing on dirt: RB4)
			}
			c.fail(why(finished), "±" + radius + " 格内搜完了，确定到不了 " + c.go.target.toShortString());
			return;
		}
		c.go.noPathForAir = finished.airRejected() > 0;
		if (!wasZone && !worthIt(finished) && c.asksForBreath()) {
			// A step or two on what breath is left, in the widest window there is: as good as none. (Taken, it was
			// hardly off when the breath ran low, and nobody had asked: after it, back it came, WB9.)
			c.go.route = null;
			return;
		}
		if (c.holder() != BotPlayer.Layer.COMBAT) { // (after something that moves, it plans again and again)
			c.bot.log("规划出 " + result.steps().size() + " 步（±" + radius + " 格，"
					+ (result.reachesGoal() ? "能到终点" : "先走一段") + ended + "）");
		}
		c.adopt(result, wasZone);
		c.go.trip.emptyPlans = 0;
		if (!wasZone && result.reachesGoal() && c.go.searchLevel > c.go.trip.minLevel) {
			// The way there takes a window this wide: plan again from it, not from the small one, which
			// can't see the goal and heads off the way the target lies. Under water, where it plans
			// every second, the two took turns: a step along the route, a step back.
			c.go.trip.minLevel = c.go.searchLevel;
			c.go.trip.escalatedAtDistance = c.headway.remaining(c.bot.blockPosition());
		}
	}

	/**
	 * Think while walking: when the current (partial) path is nearly done, start planning the next
	 * stretch from where it ends, a little each tick, so it's ready on arrival and the bot doesn't
	 * stop to think. Only once the remaining steps won't change the world (no digging or placing
	 * left), since the search sees the world as it is now.
	 */
	void advanceLookahead() {
		if (c.go.lookahead != null) {
			c.bot.perf().testWait(c.go.lookahead.paceForTests());
			finished(c.go.lookahead); // only to count its time; it's taken at the end of the route
			return;
		}
		if (c.go.route == null || c.routeReachesGoal() || c.go.replanRequested || c.go.route.zone || c.go.route.steps.size() - c.go.route.index > Budgets.Movement.LOOKAHEAD_STEPS) {
			return;
		}
		for (int i = c.go.route.index; i < c.go.route.steps.size(); i++) {
			if (c.go.route.steps.get(i).changesWorld()) {
				return;
			}
		}
		BlockPos end = c.go.route.end();
		double endFloor = Foothold.footing(c.bot.level(), end);
		if (!Double.isFinite(endFloor)) {
			return; // (nowhere to go on from yet)
		}
		breathAtStart = c.go.route.air.get(c.go.route.air.size() - 1);
		spareAtStart = Math.max(0, Mode.spareHealth(c.bot.getHealth()) - c.go.route.hurtAhead());
		c.go.lookahead = startSearch(end, endFloor, c.go.levels[c.go.trip.minLevel], false).trace(c.bot, "lookahead");
		breathAtStart = -1;
		spareAtStart = -1;
	}

	/**
	 * At the end of the path, standing there for the next stretch, still being worked out: thinking,
	 * not stuck (see Headway#watchdog).
	 */
	boolean waitingForLookahead() {
		return c.go.lookahead != null && c.go.route != null && c.go.route.over();
	}

	/**
	 * At the end of the current path: continue straight onto the next stretch if the lookahead
	 * found a good one. Returns false if a normal (standing) re-plan is needed instead.
	 */
	boolean switchToLookahead() {
		PathJob next = c.go.lookahead;
		c.go.lookahead = null;
		if (next == null || c.go.replanRequested || c.go.route == null || !c.feet().equals(c.go.route.end())) {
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
			c.go.lookahead = next; // almost always done by now; if not, finish it next tick
			return true;
		}
		LocalPathfinder.Result result = next.result();
		boolean useful = result.reachesGoal()
				|| (!c.go.tracking && worthIt(next) && endsAtDeadEnd(result) == null && !endsWhereItHasBeen(result) && !nothingLeft());
		if (!useful || next.provenUnreachable() || (!result.reachesGoal() && ProtectionZones.isProtected(c.bot.level(), c.feet()))) {
			return false; // let the normal planner try (and widen the search if needed)
		}
		c.adopt(result, false);
		c.go.trip.emptyPlans = 0;
		c.inHand.resetStep();
		return true;
	}
}
