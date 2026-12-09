package com.vale.helperbot.path;

import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.moves.MoveRules;
import net.minecraft.world.level.BlockGetter;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.guard.Placement;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.path.moves.Move;
import com.vale.helperbot.path.moves.Moves;
import com.vale.helperbot.path.moves.Planner;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * A* over foot cells inside a small window around the bot. A node is the block cell that
 * contains the bot's feet; its "floor" is the exact height the feet rest at, so slabs, paths,
 * snow layers and carpets all work as ground.
 *
 * <p>When the goal is outside the window it returns a partial path to the node closest to the
 * target; the caller walks a few steps and plans again, which also picks up world changes.
 *
 * <p>A search is resumable: {@link #step(long)} runs it for a time budget, so large windows can
 * be spread over several ticks instead of stalling the server.
 */
public final class LocalPathfinder implements Planner {
	/** Search window around the bot and how many nodes may be expanded in it. */
	public record Limits(int radiusXZ, int up, int down, int maxNodes) {
	}

	/** Escalation levels: tried in order when the smaller window finds nothing useful. */
	public static final Limits[] LEVELS = {
			new Limits(16, 8, 16, 40_000),
			new Limits(32, 16, 24, 100_000),
			new Limits(64, 24, 32, 200_000),
	};
	/**
	 * Under water the first try is a cube of 16 each way: about as far as one breath goes (sprint-
	 * swimming), and tall enough to take in the surface from most depths, so the plan can route up for
	 * a breath itself (see breathe). It was 8: from 10 down the surface was outside, and only the
	 * breathing layer could take it up. Each node also carries the air left, which multiplies the
	 * nodes; searches run in the background, so the main thread pays only for copying the blocks.
	 */
	public static final Limits[] WATER_LEVELS = {
			new Limits(16, 16, 16, 40_000),
			LEVELS[1],
			LEVELS[2],
	};

	public static Limits[] levels(boolean underwater) {
		return underwater ? WATER_LEVELS : LEVELS;
	}
	/** Within this above a floor it is on it: the one measure, for the body (see Body#isGrounded) and the search alike. */
	public static final double ON_GROUND = 0.03;
	/** Feet height above the cell bottom when floating at a water surface. */
	public static final double SWIM_FLOOR = 0.1;
	/** Air is tracked in steps of this many ticks: two routes to a cell differing by less are the same. */
	private static final int AIR_BUCKET = 30;
	/**
	 * A {@link #reachOnly} search goes on from whatever has the most air left, a tick of air outweighing
	 * any cost. So a cell first comes up with the best it will get, and is gone through once: going
	 * by cost, a wide sea took seven goes at each cell, each with a little more air than the last.
	 */
	private static final double MOST_AIR_FIRST = 1e6;

	/**
	 * @param ticks for each step, the real time it should take (no preferences): the walker gives
	 *              up on a step that takes far longer than this (see MovementController)
	 */
	/**
	 * {@code air}: the breath budget the plan expects on arriving at the end of each step (see Air).
	 * {@code work}: what's to be mined from where it ends for the goal to hold, in that order (see
	 * PathGoal#toClear), checked like the digs on the way; null if nothing.
	 * {@code end}: the world as the route leaves it where it ends (see AfterRoute), what the goal held
	 * on; null for the world as it is. Whoever asks again which goal it reaches asks it of this: asked
	 * of the world as it was, the ice it dug through on the way was still there (W41).
	 */
	public record Result(List<PathStep> steps, boolean reachesGoal, List<Double> ticks, List<Integer> air, List<BlockPos> work, BlockGetter end) {
		static final Result EMPTY = new Result(List.of(), false, List.of(), List.of(), null, null);
	}

	/**
	 * No previous route: nothing's charged {@link Budgets.Search#FAVOR_PREVIOUS}. Passed as this one, the cost map knows
	 * no cell is cheaper than its moves say (see BlockMap#steer); any other test, and it must allow for some.
	 */
	public static final LongPredicate NO_ROUTE = k -> false;
	/**
	 * Set HELPERBOT_HCHECK (scripts\run-scenarios.ps1 -Hcheck) and every search that finds the way checks its
	 * estimate along it: at no cell of the route may it say more is left than the route has left (see
	 * {@link #checkEstimate}). Off, it costs nothing.
	 */
	private static final boolean CHECK_ESTIMATE = System.getenv("HELPERBOT_HCHECK") != null;

	/**
	 * One cell reached with a given air bucket. While it waits in the open set a cheaper way there
	 * updates it in place (see {@link NodeHeap}); once expanded it is fixed, since later nodes
	 * point back to it, and a cheaper way after that makes a new node.
	 */
	private static final class Node {
		final BlockPos pos;
		double floor;
		double g;
		double f;
		Node parent;
		PathStep step;
		/** Air budget left on arrival here (see {@link Air}). */
		int air;
		/** Real ticks of the step that led here. */
		double ticks;
		/** Position in the open set, or -1 when not in it. */
		int heapIndex = -1;
		/** The floor this route dug through into water, if it did (see {@link #wayUp}). */
		BlockPos hole;
		/** Building blocks left when it gets here: a route can't lay more than it has. */
		int blocks;
		/** Cells near here this route dug that are water by now (see {@link Wet}). */
		Wet wet;
		/** Cells near here this route dug (see {@link Dug}). */
		Dug dug;
		/** The work in place the goal asked for from here, checked (see {@link #workHere}): reaching it is the end. */
		List<BlockPos> work;

		Node(BlockPos pos, double floor, double g, double h, Node parent, PathStep step, int air) {
			this.pos = pos;
			set(floor, g, h, parent, step, air);
		}

		void set(double floor, double g, double h, Node parent, PathStep step, int air) {
			this.floor = floor;
			this.g = g;
			this.f = g + h;
			this.hole = parent == null ? null : holeAfter(parent, step);
			this.parent = parent;
			this.step = step;
			this.air = air;
		}
	}

	/** Real ticks of the digging priced by the {@link #clearCost} calls since it was last reset. */
	private double digTicks;

	private final BlockGetter level;
	private final Inventory inventory;
	private final Mode mode;
	private final int maxDrop;
	private final BlockPos origin;
	private final BlockPos target;
	/** The target's height is unknown (e.g. a far-away biome): steer by horizontal distance only. */
	private final boolean horizontalOnly;
	private final Limits limits;
	private final PathGoal goal;
	/** Cells it steers round for now, as the bot found them in practice: closed, and some not to be dug into either (see {@link Avoided}). */
	private final Avoided avoid;
	private final double walkCost;
	private final boolean canBuild;
	/** 0 = unknown, 1 = passable, 2 = blocked. */
	/** What this search has worked out about each cell, and its best nodes there (see {@link Cells}). */
	private final Cells cells = new Cells();

	/**
	 * The target is outside the window, so this search can only return a partial path. Exploring
	 * the whole window for the best possible one is the expensive part, and the partial path gets
	 * re-planned anyway, so these searches lean towards the target and stop early (see below).
	 * Searches whose target is inside the window stay exact.
	 */
	private final boolean partial;
	private final double heuristicWeight;
	/**
	 * Goes through the window to the end, however far: no stopping at its edge, no leaning. If the
	 * goal isn't in it, the path ends at the cell that was best by {@link #ahead}. For places that
	 * can't be dug through, where the way that looks best is what ends in a dead end.
	 */
	private final boolean whole;
	/** What's left to go from a cell, if the caller knows better than the distance to the target. */
	private final ToDoubleFunction<BlockPos> ahead;
	/**
	 * Can it get there at all, with the way as it is: it digs and builds nothing (but for ice over
	 * water, a lid and not the lie of the land), and of the routes to a cell only the one with the
	 * most air goes on, whatever it cost. With nothing to dig the cells are few and it can finish.
	 */
	private final boolean reachOnly;
	/**
	 * What's left beyond the window, from its edge (where the cost map starts, see {@link BlockMap}),
	 * and plain running distance for the flood (see {@link #reachOnly}), which goes by air, not by it.
	 */
	private final TravelEstimate travel;
	/**
	 * What's left from a cell, from the blocks of the window: the estimate every search steers by
	 * that's given none of its own. Made on the first {@link #step}, so on the searches' own thread.
	 */
	private BlockMap map;

	private final NodeHeap open = new NodeHeap();
	private final Air.Profile air;
	private Escape escape;
	private final int buckets;
	private final Node startNode;
	private Node closest;
	private double closestH;
	private final double[] bestPartialValue = new double[Budgets.Search.PARTIAL_WEIGHTS.length];
	private final Node[] bestPartial = new Node[Budgets.Search.PARTIAL_WEIGHTS.length];
	/** Cells of the previous path towards the same goal (see {@link Budgets.Search#FAVOR_PREVIOUS}). */
	private final LongPredicate favored;
	private double progress;
	private int expanded;
	private int blocksShort;
	private Result result;

	/**
	 * Prepares a search; call {@link #step(long)} until it returns true, then read {@link #result()}.
	 *
	 * @param startFloor the bot's actual feet Y
	 * @param maxDrop    highest drop onto solid ground allowed right now (already limited by health);
	 *                   drops into water are only limited by the search window
	 * @param air        the bot's breath: under water, only routes it can always get back up from
	 */
	public LocalPathfinder(BlockGetter level, Inventory inventory, Mode mode, int maxDrop, BlockPos start, double startFloor,
						   PathGoal goal, BlockPos target, boolean horizontalOnly, Limits limits,
						   Avoided avoid, Air.Profile air, LongPredicate favored) {
		this(level, inventory, mode, maxDrop, start, startFloor, goal, target, horizontalOnly, limits, avoid, air, favored, false, null, false);
	}

	/** @param whole see {@link #whole}; @param ahead see {@link #ahead}, or null; @param reachOnly see {@link #reachOnly} */
	public LocalPathfinder(BlockGetter level, Inventory inventory, Mode mode, int maxDrop, BlockPos start, double startFloor,
						   PathGoal goal, BlockPos target, boolean horizontalOnly, Limits limits,
						   Avoided avoid, Air.Profile air, LongPredicate favored,
						   boolean whole, ToDoubleFunction<BlockPos> ahead, boolean reachOnly) {
		this.whole = whole;
		this.reachOnly = reachOnly;
		this.ahead = ahead;
		this.avoid = avoid;
		this.favored = favored;
		this.air = air;
		this.escape = new Escape(level, inventory, air);
		this.buckets = air.limited() ? Math.max(1, Math.min(air.full(), GameFacts.MAX_AIR * 4) / AIR_BUCKET + 1) : 1;
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.maxDrop = maxDrop;
		this.origin = start;
		this.target = target;
		this.horizontalOnly = horizontalOnly;
		this.limits = limits;
		this.goal = goal;
		this.walkCost = 1.0 / mode.speed();
		this.canBuild = !reachOnly && BuildingBlocks.count(inventory) > 0;
		this.partial = !whole && (horizontalOnly
				? Math.max(Math.abs(target.getX() - start.getX()), Math.abs(target.getZ() - start.getZ())) > limits.radiusXZ()
				: !inWindow(target));
		this.heuristicWeight = partial ? Budgets.Search.PARTIAL_HEURISTIC_WEIGHT : 1.0;
		this.travel = new TravelEstimate(level, inventory, mode, target, horizontalOnly, goal.reach());

		// The breath it really has: where it needs more before going under, the plan says so (see breathe).
		int startAir = air.now();
		// (Its estimate on the first step: see #map.)
		startNode = new Node(start, startFloor, 0, 0, null, null, startAir);
		startNode.blocks = BuildingBlocks.count(inventory);
		open.add(startNode);
		Node[] first = cell(start);
		first[cheapest(bucket(startAir))] = startNode;
		first[mostAir(bucket(startAir))] = startNode;
		closest = startNode;
		java.util.Arrays.fill(bestPartial, startNode);
	}

	/** On the first step: the start's estimate, now there's a map for it (see {@link #map}). */
	private void prime() {
		double h = heuristic(origin);
		startNode.f = heuristic(origin, startNode.air) * heuristicWeight;
		closestH = h;
		java.util.Arrays.fill(bestPartialValue, closestH);
	}

	private boolean primed;

	/** Runs the search for at most {@code budgetNanos}. Returns true once it has finished. */
	public boolean step(long budgetNanos) {
		if (result != null) {
			return true;
		}
		long deadline = System.nanoTime() + budgetNanos;
		if (!primed) {
			primed = true;
			prime();
		}
		while (!open.isEmpty() && expanded < limits.maxNodes()) {
			// Often enough that a slow stretch (under water, lots to dig) can't run far past the
			// budget: every 128 nodes it overshot to some 35 ms in a tick.
			if ((expanded & 15) == 0 && System.nanoTime() > deadline) {
				return false;
			}
			Node node = open.poll();
			if (node.work != null) {
				if (airForWork(node)) {
					result = reconstruct(node, true, afterRoute(node));
					resultCost = node.g;
					if (CHECK_ESTIMATE) {
						checkEstimate(node);
					}
					if (GAP_MIN >= 0 && (gapReplay || expanded >= GAP_MIN)) gapReport(node); // DEBUG
					progress = (heuristic(origin) - heuristic(node.pos)) / walkCost;
					return true;
				}
				continue;
			}
			if (reachOnly && cell(node.pos)[cheapest(bucket(node.air))] != node) {
				continue; // a route with more air came along while this one waited
			}
			if (GAP_MIN >= 0 && goal.test(afterRoute(node), node.pos, node.floor) && !airForWork(node)) dbgWork(node); // DEBUG
			if (goal.test(afterRoute(node), node.pos, node.floor) && airForWork(node)) {
				result = reconstruct(node, true, afterRoute(node));
				resultCost = node.g;
				if (CHECK_ESTIMATE) {
					checkEstimate(node);
				}
				if (GAP_MIN >= 0 && (gapReplay || expanded >= GAP_MIN)) gapReport(node); // DEBUG
				progress = (heuristic(origin) - heuristic(node.pos)) / walkCost;
				return true;
			}
			expanded++;
			if (traceCells != null) {
				traceCells.add(node.pos.asLong());
				if (wet(node.pos.above(), node.wet)) {
					expandedWet++;
				}
				if (node.step != null && !node.step.toBreak().isEmpty()) {
					expandedDug++;
				}
			}
			double h = heuristic(node.pos);
			if (h < closestH) {
				closestH = h;
				closest = node;
			}
			for (int i = 0; i < Budgets.Search.PARTIAL_WEIGHTS.length; i++) {
				double v = h + node.g / Budgets.Search.PARTIAL_WEIGHTS[i];
				if (v < bestPartialValue[i] - 0.01) {
					bestPartialValue[i] = v;
					bestPartial[i] = node;
				}
			}
			// A partial search has done its job once it reaches the edge of the window: going
			// further can't get closer to the target, only marginally improve the route here.
			if (partial && expanded >= Budgets.Search.EARLY_STOP_MIN_NODES && atWindowEdge(closest.pos)) {
				break;
			}
			List<Candidate> steps = neighbours(node);
			if (!reachOnly) {
				List<BlockPos> clear = goal.toClear(afterRoute(node), node.pos, node.floor);
				if (clear != null && !clear.isEmpty()) {
					workHere(node, clear);
				}
			}
			Candidate breath = breathe(node);
			if (breath != null) {
				steps.add(breath);
			}
			for (Candidate c : steps) {
				Wet wet = wetAfter(node, c.step());
				Dug dug = dugAfter(node, c.step());
				int airLeft = airAfter(node, c, wet);
				if (airLeft < 0) {
					continue; // couldn't get back up from there in time
				}
				int blocks = node.blocks - (c.step().place() != null ? 1 : 0);
				if (blocks < 0) {
					blocksShort++; // none left to lay
					continue;
				}
				long key = c.step().to().asLong();
				double g = node.g + c.cost() * (favored.test(key) ? Budgets.Search.FAVOR_PREVIOUS : 1);
				int b = bucket(airLeft);
				Node[] nodes = cell(c.step().to());
				if (reachOnly) {
					if (lessAir(nodes, b, airLeft)) {
						continue;
					}
					Node next = new Node(c.step().to(), c.floor(), g, heuristic(c.step().to()) * heuristicWeight, node, c.step(), airLeft);
					next.ticks = c.ticks();
					next.blocks = blocks;
					next.wet = wet;
					next.dug = dug;
					next.f += (air.full() - airLeft) * MOST_AIR_FIRST;
					nodes[b] = next;
					open.add(next);
					continue;
				}
				// Two kept for each step of air in a cell: the cheapest way there (for the best route)
				// and the one with the most air (so a way that has enough is never lost). With only the
				// cheapest, a cheaper way with up to 29 ticks less air pushed out the one that had
				// enough, and whether it was found came down to which it met first: the same search said
				// yes or no by how it was steered (W34: 21 steps by the straight-line estimate, "no way"
				// by the trip estimate, the squid 17 ticks inside the margin).
				if (dominated(nodes, b, g)) {
					continue;
				}
				Node cheap = nodes[cheapest(b)], most = nodes[mostAir(b)];
				boolean takeCheap = cheap == null || g < cheap.g;
				boolean takeAir = most == null || airLeft > most.air;
				if (!takeCheap && !takeAir) {
					continue; // no cheaper than the cheapest, no more air than the most: nothing new
				}
				double toGoal = heuristic(c.step().to(), airLeft) * heuristicWeight;
				Node next;
				if (takeCheap && cheap != null && cheap.heapIndex >= 0 && (cheap != most || takeAir)) {
					// Still waiting: just cheaper now (and not the most-air one losing air by it).
					next = cheap;
					next.set(c.floor(), g, toGoal, node, c.step(), airLeft);
					next.ticks = c.ticks();
					next.blocks = blocks;
					next.wet = wet;
					next.dug = dug;
					open.decreased(next);
				} else {
					if (takeCheap && cheap != null && cheap.heapIndex < 0) {
						reopened++; // gone through already, and now a cheaper way there
					}
					next = new Node(c.step().to(), c.floor(), g, toGoal, node, c.step(), airLeft);
					next.ticks = c.ticks();
					next.blocks = blocks;
					next.wet = wet;
					next.dug = dug;
					open.add(next);
				}
				if (takeCheap) {
					nodes[cheapest(b)] = next;
				}
				if (takeAir) {
					nodes[mostAir(b)] = next;
				}
			}
		}
		if (GAP_MIN >= 0 && !reachOnly && ahead == null && expanded >= limits.maxNodes()) dbgLimit(); // DEBUG
		Node end = partialEnd();
		result = end == startNode ? Result.EMPTY : beforeBuilding(reconstruct(end, false, null), end.blocks);
		resultCost = end.g;
		// What walking the steps it hands back gains: they may stop short of the node they were made
		// for (its last tenth, or the bridge it hasn't the blocks to finish). Measured at that node, a
		// few steps along the edge of a lava lake it couldn't bridge counted as getting well closer, and
		// were walked again and again for two minutes.
		List<PathStep> walked = result.steps();
		BlockPos reached = walked.isEmpty() ? origin : walked.get(walked.size() - 1).to();
		progress = (heuristic(origin) - heuristic(reached)) / walkCost;
		if (!whole && !walked.isEmpty() && progress < Budgets.Search.MIN_PARTIAL_GAIN && !provenUnreachable()) {
			// Getting it nowhere is no way: by a ravine it can't cross, with too few blocks to bridge it, the
			// path was cut to a step or two along the edge, a few tenths "nearer" by the cost map's coarse
			// cells, and at the widest window it took such steps one after another, never asking for blocks
			// or saying why (PP2, PP3).
			result = Result.EMPTY;
			progress = 0;
		}
		return true;
	}

	/** Where a path that doesn't reach the goal should end (see {@link Budgets.Search#PARTIAL_WEIGHTS}). */
	private Node partialEnd() {
		if (whole) {
			return closest;
		}
		for (Node n : bestPartial) {
			if (n.pos.distSqr(origin) >= Budgets.Search.MIN_PARTIAL_BLOCKS * Budgets.Search.MIN_PARTIAL_BLOCKS) {
				return n;
			}
		}
		return closest;
	}

	public Result result() {
		return result;
	}

	/**
	 * For the record only (see Trace), null when none is kept: the cells it went through, and of the
	 * nodes, how many with the head under water and how many got to by digging. The rest of the nodes
	 * are the same cell again on another breath (see #buckets).
	 */
	private final it.unimi.dsi.fastutil.longs.LongOpenHashSet traceCells = com.vale.helperbot.trace.Trace.on() ? new it.unimi.dsi.fastutil.longs.LongOpenHashSet() : null;
	private int expandedWet, expandedDug;

	/** For the record (see Trace): what this search was asked. */
	public java.util.Map<String, Object> traceStart() {
		return com.vale.helperbot.trace.Trace.fields("from", origin, "floor", startNode.floor, "target", target,
				"radius", limits.radiusXZ(), "up", limits.up(), "down", limits.down(), "maxNodes", limits.maxNodes(),
				"mode", mode, "whole", whole, "partial", partial, "reachOnly", reachOnly, "horizontalOnly", horizontalOnly,
				"air", air.now(), "airFull", air.full(), "airLimited", air.limited(), "blocks", startNode.blocks, "canBuild", canBuild);
	}

	/**
	 * For the record (see Trace): how it ended. Besides the answer, how far it got: the cell nearest
	 * the goal by its own estimate, and what it reckoned was left from there (ticks), so a search that
	 * found nothing still says where it stopped short.
	 */
	public java.util.Map<String, Object> traceEnd() {
		java.util.Map<String, Object> m = com.vale.helperbot.trace.Trace.fields("nodes", expanded, "hitLimit", hitNodeLimit(),
				"proven", provenUnreachable(), "openLeft", open.size(), "closest", closest.pos,
				"closestLeft", closestH, "closestBlocks", Math.sqrt(closest.pos.distSqr(target)),
				"airRejected", airRejected, "blocksShort", blocksShort, "progress", progress);
		if (traceCells != null) {
			m.put("cells", traceCells.size());
			m.put("wetNodes", expandedWet);
			m.put("dugNodes", expandedDug);
			m.put("mapMs", map == null ? 0 : (map.nanos() - mapNanosBefore) / 1_000_000);
			m.put("mapSettled", map == null ? 0 : map.settled - mapSettledBefore);
			m.put("mapReused", mapReused);
			m.put("tooLittleAir", tooLittleAir);
		}
		if (result != null) {
			m.put("reaches", result.reachesGoal());
			m.put("steps", result.steps().size());
			if (!result.steps().isEmpty()) {
				m.put("end", result.steps().get(result.steps().size() - 1).to());
				m.put("cost", resultCost);
				List<Object> path = new ArrayList<>();
				for (PathStep st : result.steps().subList(0, Math.min(result.steps().size(), 300))) {
					path.add(List.of(st.type(), st.to()));
				}
				m.put("path", path);
			}
		}
		return m;
	}

	/**
	 * The answer is no: the target was in the window, and it went through every cell it could get
	 * to, breaths included, without coming to the goal. A partial path out of such a search leads
	 * nowhere; one that stopped at {@link #hitNodeLimit} or at the window's edge doesn't know yet.
	 */
	public boolean provenUnreachable() {
		return result != null && !result.reachesGoal() && !partial && open.isEmpty();
	}

	/** Routes it turned down for want of blocks to lay. */
	public int blocksShort() {
		return blocksShort;
	}

	/** Cells it has been through. */
	public int nodes() {
		return expanded;
	}

	/** It stopped for its node limit, with cells still to look at. */
	public boolean hitNodeLimit() {
		return expanded >= limits.maxNodes();
	}

	private boolean atWindowEdge(BlockPos pos) {
		int r = limits.radiusXZ() - 1;
		if (Math.abs(pos.getX() - origin.getX()) >= r || Math.abs(pos.getZ() - origin.getZ()) >= r) {
			return true;
		}
		int dy = pos.getY() - origin.getY();
		return !horizontalOnly && (dy >= limits.up() - 1 || -dy >= limits.down() - 1);
	}

	/** What the route found costs, in the search's own terms (path costs, see Result#ticks for real time); for the ruler scenes (TE). */
	public double cost() {
		return resultCost;
	}

	private double resultCost;

	/** What it estimates is left from {@code pos} (unweighted): for the ruler scenes (TE) and checks of the progress it reports. */
	public double estimate(BlockPos pos) {
		return heuristic(pos);
	}

	/** How many blocks closer to the target the path found gets us. */
	public double progressBlocks() {
		return progress;
	}

	public Limits limits() {
		return limits;
	}

	/** Steps it turned down for want of air (see {@link #airAfter}): 0 means air wasn't why it found nothing. */
	public int airRejected() {
		return airRejected;
	}

	private int airRejected;

	/**
	 * For the log when a search found nothing: how far it got, and what's around the start (each
	 * neighbouring cell, how many first steps there were and how many the air ruled out). Called
	 * once the search is over.
	 */
	public String diagnose() {
		StringBuilder sb = new StringBuilder();
		sb.append("搜了 ").append(expanded).append(" 格；起点 ").append(origin.toShortString())
				.append(String.format(java.util.Locale.ROOT, "（脚高 %.2f）", startNode.floor));
		if (level instanceof Snapshot snap) {
			sb.append("；").append(snap.describe());
		}
		List<Candidate> first = neighbours(startNode);
		int noAir = 0;
		for (Candidate c : first) {
			if (airAfter(startNode, c, wetAfter(startNode, c.step())) < 0) {
				noAir++;
			}
		}
		sb.append("；起点的下一步 ").append(first.size()).append(" 个，因为气不够排除 ").append(noAir).append(" 个");
		sb.append(String.format(java.util.Locale.ROOT, "（气 %d/%d%s）", air.now(), air.full(), air.limited() ? "" : "，不限"));
		sb.append("；整次搜索因为气不够排除过 ").append(airRejected).append(" 步");
		sb.append("；方块 ").append(startNode.blocks).append(" 个，因为不够排除过 ").append(blocksShort).append(" 次");
		sb.append("；周围：");
		String[] names = {"上", "下", "北", "南", "西", "东"};
		Direction[] dirs = {Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
		for (int i = 0; i < dirs.length; i++) {
			sb.append(i == 0 ? "" : "，").append(names[i]).append(" ").append(describeCell(origin.relative(dirs[i])));
		}
		sb.append("，脚 ").append(describeCell(origin)).append("，头 ").append(describeCell(origin.above()));
		return sb.toString();
	}

	private String describeCell(BlockPos p) {
		if (!Worlds.loaded(level, p)) {
			return "未加载";
		}
		String avoided = avoid.givenUp(p.asLong()) ? "（绕开中，不往里走）" : avoid.closed(p.asLong()) ? "（绕开中）" : "";
		BlockState state = level.getBlockState(p);
		if (isPassable(level, p)) {
			return "空" + avoided;
		}
		if (isWater(level, p)) {
			return "水" + avoided;
		}
		return state.getBlock().getName().getString() + (Guard.canBreak(level, p, state) ? "" : "（不能挖）") + avoided;
	}

	// ---- air ----------------------------------------------------------------------------

	/**
	 * Air budget left after taking this step, or -1 if the step isn't allowed: with the head under
	 * water at the end of it, there must still be enough to get back up from there (see
	 * {@link Air#reserve}). Ending with the head in air is a fresh breath. A step that digs a block
	 * next to water ends under water too, whatever the cell looks like now: the water pours in.
	 */
	/** The hole a route has opened once it's taken this step: dropped through a floor into the water two down (see DigDownMove). */
	private static BlockPos holeAfter(Node from, PathStep step) {
		return step.type() == PathStep.Type.DESCEND && !step.toBreak().isEmpty() && step.from().getY() - step.to().getY() == 2
				? step.toBreak().get(0) : from.hole;
	}

	/**
	 * Cells a route dug that the water has come into by the time it's further on: the world it plans
	 * on still has the block (ice over a shallow sea bed, the bank of a lake), and taken for the dry
	 * hole it would be anywhere else, the plan dug on down from there with its head "out of the water",
	 * into what the ice had turned into, where its next dig had the head under and the hand refused it,
	 * and it tried the next patch of ice, over and over (player's report; with the steps' own way of
	 * taking water for a block still there, see MovementController#executeStep). The air rules already knew (see {@link #airAfter}); the cells around
	 * a node, what it may dig from there and how fast, didn't. Only the cells near the route's end are
	 * kept: further back they don't touch what it does next.
	 */
	record Wet(BlockPos pos, Wet next) {
		static boolean has(Wet w, BlockPos pos) {
			for (; w != null; w = w.next) {
				if (w.pos.equals(pos)) {
					return true;
				}
			}
			return false;
		}
	}

	/**
	 * Cells a route dug, near where it is by now: what the goal sees there is open (see AfterRoute).
	 * Only those near enough to count are kept (see {@link #dugKept}).
	 */
	record Dug(BlockPos pos, Dug next) {
		static boolean has(Dug d, BlockPos pos) {
			for (; d != null; d = d.next) {
				if (d.pos.equals(pos)) {
					return true;
				}
			}
			return false;
		}
	}

	/**
	 * How far from where a route is what it dug can matter to the goal: the eye (a block and a bit
	 * over the feet) and what it reaches from there, and the cells by the feet it stands on.
	 */
	private int dugKept() {
		return Math.max(WET_KEPT, (int) Math.ceil(goal.reach()) + 2);
	}

	/** {@code from}'s dug cells near where {@code step} ends, and those it digs itself. */
	private Dug dugAfter(Node from, PathStep step) {
		if (step.toBreak().isEmpty() && from.dug == null) {
			return null;
		}
		BlockPos to = step.to();
		int keep = dugKept();
		Dug kept = null;
		boolean all = true;
		for (Dug d = from.dug; d != null; d = d.next) {
			if (Math.max(Math.abs(d.pos.getX() - to.getX()), Math.max(Math.abs(d.pos.getY() - to.getY()),
					Math.abs(d.pos.getZ() - to.getZ()))) <= keep) {
				kept = new Dug(d.pos, kept);
			} else {
				all = false;
			}
		}
		if (all) {
			kept = from.dug; // nothing dropped: share it as it is
		}
		for (BlockPos b : step.toBreak()) {
			kept = new Dug(b, kept);
		}
		return kept;
	}

	/** The world as the route to {@code node} leaves it, for its goal (see AfterRoute). */
	private BlockGetter afterRoute(Node node) {
		return node.dug == null && node.wet == null ? level : new AfterRoute(level, node.dug, node.wet);
	}

	/** Further than this from where a route is, what it flooded is forgotten (see {@link Wet}). */
	private static final int WET_KEPT = 4;

	/** {@code from}'s flooded cells near where {@code step} ends, and those of its own that flood. */
	private Wet wetAfter(Node from, PathStep step) {
		if (step.toBreak().isEmpty() && from.wet == null) {
			return null;
		}
		BlockPos to = step.to();
		Wet kept = null;
		boolean all = true;
		for (Wet w = from.wet; w != null; w = w.next) {
			if (Math.max(Math.abs(w.pos.getX() - to.getX()), Math.max(Math.abs(w.pos.getY() - to.getY()),
					Math.abs(w.pos.getZ() - to.getZ()))) <= WET_KEPT) {
				kept = new Wet(w.pos, kept);
			} else {
				all = false;
			}
		}
		if (all) {
			kept = from.wet; // nothing dropped: share it as it is
		}
		for (BlockPos b : step.toBreak()) {
			if (floodsWhenDug(b, kept)) {
				kept = new Wet(b, kept);
			}
		}
		return kept;
	}

	/**
	 * The way up worked out with the boxes {@code kept} by whoever asks for this bot (see Escape.Kept):
	 * what an earlier search or the breathing layer made from the same blocks isn't made again.
	 */
	public LocalPathfinder keeping(Escape.Kept kept) {
		escape = new Escape(level, inventory, air, kept);
		return this;
	}

	/**
	 * The cost map from {@code kept} if the last search of the same left one there, and back there when
	 * this one's done (see KeptMaps, #keepMap). {@code favoredSet}: what {@link #favored} tests, to tell
	 * whether two searches favour the same route.
	 */
	public LocalPathfinder reusing(KeptMaps kept, it.unimi.dsi.fastutil.longs.LongOpenHashSet favoredSet) {
		this.keptMaps = kept;
		this.favoredSet = favoredSet;
		return this;
	}

	private KeptMaps keptMaps;
	private it.unimi.dsi.fastutil.longs.LongOpenHashSet favoredSet;
	private KeptMaps.Key mapKey;
	/** The map came from the last search of the same (see KeptMaps); what it had settled and spent by then. */
	private boolean mapReused;
	private int mapSettledBefore;
	private long mapNanosBefore;

	/** Done with the map: kept for the next search of the same (see #reusing). Not after a search that failed. */
	public void keepMap() {
		if (keptMaps != null && mapKey != null && map != null && level instanceof Snapshot world) {
			long cells = (long) (mapKey.x1() - mapKey.x0() + 1) * (mapKey.y1() - mapKey.y0() + 1) * (mapKey.z1() - mapKey.z0() + 1);
			keptMaps.give(mapKey, world, inventory, favoredSet, map, cells);
		}
	}

	/** {@link Escape#floodsWhenDug}, with what the route flooded itself as the water it is by then. */
	private boolean floodsWhenDug(BlockPos b, Wet wet) {
		if (Escape.floodsWhenDug(level, b) || Wet.has(wet, b.above())) {
			return true;
		}
		for (Direction dir : Direction.Plane.HORIZONTAL) {
			if (Wet.has(wet, b.relative(dir))) {
				return true;
			}
		}
		return false;
	}

	/** Water there, in the world or because the route let it in (see {@link Wet}). */
	private boolean wet(BlockPos pos, Wet wet) {
		return isWater(level, pos) || Wet.has(wet, pos);
	}

	/** {@link Air#breathable}, with what the route flooded itself. */
	private boolean breathable(BlockPos feet, Wet wet) {
		return Air.breathable(level, feet) && !Wet.has(wet, feet.above());
	}

	/**
	 * Ticks to air from {@code feet}, as things stand, or by the hole the route itself opened: the
	 * world it plans on still has that floor, and {@link Escape} would have it dug from below.
	 */
	private double wayUp(BlockPos feet, BlockPos hole) {
		double way = escape.ticks(feet);
		if (hole == null) {
			return way;
		}
		int across = Math.abs(feet.getX() - hole.getX()) + Math.abs(feet.getZ() - hole.getZ());
		return Math.min(way, Air.swimTicks(across, hole.getY() - feet.getY(), 0));
	}

	/** @param wet the flooded cells once the step is taken (see {@link #wetAfter}) */
	private int airAfter(Node from, Candidate c, Wet wet) {
		BlockPos to = c.step().to();
		boolean floods = false;
		for (BlockPos b : c.step().toBreak()) {
			if (Wet.has(wet, b)) {
				floods = true;
				break;
			}
		}
		if (!air.limited()) {
			return 0;
		}
		if (!floods && breathable(to, wet)) {
			// Head out of the water: the breath comes back as it goes, at vanilla's pace, not all at once.
			return (int) Math.min(air.full(), Math.max(0, from.air) + air.refill() * c.ticks());
		}
		// Charged with the real time the step takes, not its cost (which includes preferences).
		int left = from.air - (int) Math.ceil(c.ticks());
		// Kept all through the step, not just at its end: mining first, it stays where it set off
		// meanwhile, maybe further from air than where it ends up (a long dig down there ran out of
		// breath half way through, by the start's reckoning, on a step that ended fine).
		BlockPos hole = holeAfter(from, c.step());
		double way = c.step().toBreak().isEmpty() ? wayUp(to, hole) : Math.max(wayUp(to, hole), wayUp(from.pos, from.hole));
		if (!c.step().toBreak().isEmpty() && breathable(from.pos, from.wet)) {
			// Digging from where it can breathe (out of a dry mine, into the sea above it): if the water
			// comes, that's the way back, which the world it plans on doesn't show as open yet.
			way = Math.min(way, c.ticks());
		}
		if (!Air.enough(left, way, Conduct.Diving.PLAN_SLACK)) {
			airRejected++;
			if (GAP_MIN >= 0 && map != null) { String k = map.dbgWhich(from.pos, from.air) + (c.step().toBreak().isEmpty() ? "" : " dig") + " " + c.step().type(); dbgRej.merge(k, 1, Integer::sum); } // DEBUG
			return -1;
		}
		return left;
	}

	/**
	 * Stay here, head out of the water, until the breath is back: the plan's own way of taking a
	 * breath, at the time it takes (vanilla gives 4 air a tick), wherever on the route it's best. It
	 * used to be the breathing layer's alone, deciding as it went, and where its sums and the plan's
	 * differed the bot turned back half way along a planned route.
	 */
	private Candidate breathe(Node node) {
		// (A block for a head isn't air: it landed under ice just dug through, which the world here still has.)
		if (!air.limited() || node.air >= air.full() || !breathable(node.pos, node.wet) || !passable(node.pos.above())) {
			return null;
		}
		double ticks = Math.ceil((air.full() - node.air) / air.refill());
		return new Candidate(new PathStep(PathStep.Type.WAIT, node.pos, node.pos, List.of()), node.floor, ticks);
	}

	/**
	 * What it does on arrival takes breath too (see {@link Air.Profile#workTicks}): a goal that
	 * doesn't leave that isn't one, and the search goes on. This is what says if prey is too deep:
	 * how deep it lies says nothing of how long the way is from where the bot is.
	 */
	private boolean airForWork(Node node) {
		return !air.limited() || air.workTicks() <= 0 || breathable(node.pos, node.wet)
				|| Air.enough(node.air, wayUp(node.pos, node.hole), air.workTicks() + Conduct.Diving.PLAN_SLACK);
	}

	private int bucket(int airLeft) {
		return Math.min(buckets - 1, Math.max(0, airLeft) / AIR_BUCKET);
	}

	/**
	 * Some route already reached this cell in a higher step of air at no more cost: more air and no
	 * dearer, there's nothing this one could do better. (Within the same step, see the two kept.)
	 */
	private boolean dominated(Node[] nodes, int b, double g) {
		for (int i = b + 1; i < buckets; i++) {
			Node n = nodes[cheapest(i)];
			if (n != null && n.g <= g) {
				return true;
			}
		}
		return false;
	}

	/** Routes kept per step of air in a cell: the whole search keeps two (see where they're kept), the flood one. */
	private int slots() {
		return reachOnly ? 1 : 2;
	}

	/** Where in a cell's array the cheapest route with air in step {@code b} is kept. */
	private int cheapest(int b) {
		return b * slots();
	}

	/** And the one with the most air in that step (the same slot for the flood, which keeps one). */
	private int mostAir(int b) {
		return b * slots() + slots() - 1;
	}

	/**
	 * For {@link #reachOnly}: some route already reached this cell in this step of air or a better one
	 * (see {@link #AIR_BUCKET}), whatever it cost. By the step, like the whole search: going by the
	 * tick, it kept a way that had a few ticks more air than the whole search's, and right at the edge
	 * (a squid 20 down) the one said yes and the other no, to the same question. A dive that close
	 * to the last of a breath was hardly worth it anyway.
	 */
	private static boolean lessAir(Node[] nodes, int b, int air) {
		if (nodes[b] != null) {
			return true;
		}
		for (int i = b + 1; i < nodes.length; i++) {
			if (nodes[i] != null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The best node so far for each air bucket of this cell. A route to a cell is only worth
	 * exploring if no other route got there at least as cheaply with at least as much air left.
	 */
	private Node[] cell(BlockPos pos) {
		Cells.Section s = cells.at(pos);
		int i = Cells.index(pos);
		if (s.nodes == null) {
			s.nodes = new Node[Cells.SIZE][];
		}
		Node[] nodes = s.nodes[i];
		if (nodes == null) {
			nodes = new Node[buckets * slots()];
			s.nodes[i] = nodes;
		}
		return nodes;
	}

	/**
	 * Per-cell memory of one search, kept in blocks of 16x8x16 cells, one array per thing known:
	 * neighbouring cells sit next to each other, and a lookup is an array index once the block is
	 * found (usually the same block as last time). It replaced a hash map per thing, keyed by cell.
	 * Arrays are made when first written; zero means "not worked out yet" in each.
	 */
	private static final class Cells {
		static final int SIZE = 16 * 8 * 16;

		static final class Section {
			/** 0 = unknown, 1 = passable, 2 = blocked. */
			byte[] passable;
			/** 0 = unknown, 1 = lava near, 2 = none. */
			byte[] lava;
			/** Ticks to break + 1; 0 = unknown, {@link #BREAK_NO} = may not be broken. */
			int[] breakTicks;
			/** Floor height, stored as a bit pattern + 1 so that zero stays "unknown". */
			long[] floor;
			/** The cost map's estimate (see #heuristic), NaN until asked: it's asked many times a cell. */
			double[] estimate;
			Node[][] nodes;
		}

		/** Stored for "may not be broken": distinct from any real tick count. */
		static final int BREAK_NO = Integer.MIN_VALUE;

		private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
		private long lastKey = Long.MIN_VALUE;
		private Section last;

		Section at(BlockPos pos) {
			long key = ((long) (pos.getX() >> 4) & 0x3FFFFF) << 42
					| ((long) (pos.getZ() >> 4) & 0x3FFFFF) << 20
					| (long) (pos.getY() >> 3) & 0xFFFFF;
			if (key == lastKey) {
				return last;
			}
			Section s = sections.get(key);
			if (s == null) {
				s = new Section();
				sections.put(key, s);
			}
			lastKey = key;
			last = s;
			return s;
		}

		static int index(BlockPos pos) {
			return (pos.getX() & 15) | (pos.getZ() & 15) << 4 | (pos.getY() & 7) << 8;
		}
	}

	/**
	 * The open set: a binary min-heap on f where each node knows its slot, so a cheaper way to a
	 * waiting node moves it up in place. A plain priority queue can't, and kept a stale copy of
	 * the node for every improvement, to be skipped when it came out.
	 */
	private static final class NodeHeap {
		private Node[] heap = new Node[1024];
		private int size;

		boolean isEmpty() {
			return size == 0;
		}

		int size() {
			return size;
		}

		void add(Node n) {
			if (size == heap.length) {
				heap = java.util.Arrays.copyOf(heap, size * 2);
			}
			n.heapIndex = size;
			heap[size++] = n;
			up(n.heapIndex);
		}

		/** {@code n} is in the heap and its f just went down. */
		void decreased(Node n) {
			up(n.heapIndex);
		}

		Node poll() {
			Node top = heap[0];
			top.heapIndex = -1;
			Node last = heap[--size];
			heap[size] = null;
			if (size > 0) {
				heap[0] = last;
				last.heapIndex = 0;
				down(0);
			}
			return top;
		}

		private void up(int i) {
			Node n = heap[i];
			while (i > 0) {
				int parent = (i - 1) >>> 1;
				Node p = heap[parent];
				if (p.f <= n.f) {
					break;
				}
				heap[i] = p;
				p.heapIndex = i;
				i = parent;
			}
			heap[i] = n;
			n.heapIndex = i;
		}

		private void down(int i) {
			Node n = heap[i];
			int half = size >>> 1;
			while (i < half) {
				int child = 2 * i + 1;
				Node c = heap[child];
				int right = child + 1;
				if (right < size && heap[right].f < c.f) {
					child = right;
					c = heap[child];
				}
				if (n.f <= c.f) {
					break;
				}
				heap[i] = c;
				c.heapIndex = i;
				i = child;
			}
			heap[i] = n;
			n.heapIndex = i;
		}
	}

	/** Per block across at the least for a mode, as the cost map prices it (see BlockMap#leastAcross): for estimates of others' own. */
	public static double leastAcross(Mode mode) {
		return BlockMap.leastAcross(mode);
	}

	/**
	 * The estimate for a node at {@code pos} with {@code airLeft} ticks of breath: as {@link #heuristic(BlockPos)},
	 * but where the least there is a way only in the water this breath can't swim, the least of the other
	 * ways (see BlockMap#withAir). The block's own estimate is what a full breath could do there.
	 */
	private double heuristic(BlockPos pos, int airLeft) {
		double h = heuristic(pos);
		if (map == null || ahead != null || reachOnly || !air.limited() || h == 0) {
			return h;
		}
		double other = map.withAir(pos, airLeft);
		if (Double.isNaN(other)) {
			return h;
		}
		tooLittleAir++;
		return Math.min(other, goal.elsewhere(pos) * map.perBlock());
	}

	// ---- DEBUG (not to commit): where the estimate falls short of the route, step by step ----
	/** HELPERBOT_GAP=n: a search of n nodes or more that finds the way says, for each step of it, what the step cost less what the estimate dropped by; one that hits its node limit is run again with none first. */
	private static final int GAP_MIN = gapMin(); // DEBUG
	private static int gapMin() { String v = System.getenv("HELPERBOT_GAP"); if (v == null) return -1; try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return 0; } } // DEBUG
	private boolean gapReplay; // DEBUG
	private void gapReplay() { // DEBUG
		long t0 = System.nanoTime(); // DEBUG
		LocalPathfinder again = new LocalPathfinder(level, inventory, mode, maxDrop, origin, startNode.floor, goal, target, horizontalOnly, // DEBUG
				new Limits(limits.radiusXZ(), limits.up(), limits.down(), 4_000_000), avoid, air, favored, whole, ahead, reachOnly); // DEBUG
		again.gapReplay = true; // DEBUG
		again.step(Long.MAX_VALUE / 4); // DEBUG
		com.vale.helperbot.HelperBot.LOGGER.info("GAPREPLAY {} from {} limit {}: again with none, {} nodes, {} s, found={} cost={} (start h {})", target.toShortString(), origin.toShortString(), limits.maxNodes(), // DEBUG
				again.expanded, String.format(java.util.Locale.ROOT, "%.1f", (System.nanoTime() - t0) / 1e9), again.result != null && again.result.reachesGoal(), // DEBUG
				String.format(java.util.Locale.ROOT, "%.1f", again.resultCost), String.format(java.util.Locale.ROOT, "%.1f", again.heuristic(origin, air.now()))); // DEBUG
	} // DEBUG
	private final java.util.Map<String, Integer> dbgRej = new java.util.TreeMap<>(); // DEBUG
	private int dbgWorkN; private Node dbgWorkBest; // DEBUG
	private void dbgWork(Node n) { dbgWorkN++; if (dbgWorkBest == null || n.air > dbgWorkBest.air) dbgWorkBest = n; } // DEBUG
	private String dbgWorkSay() { // DEBUG
		if (dbgWorkBest == null) return "none"; Node n = dbgWorkBest; // DEBUG
		double way = wayUp(n.pos, n.hole); // DEBUG
		return String.format(java.util.Locale.ROOT, "%d at the goal turned down for the work's air; most air %s air %d work %.0f slack %.0f wayUp %.1f (escape %.1f, hole %s) needs > %.1f; map h there %.1f %s", // DEBUG
				dbgWorkN, n.pos.toShortString(), n.air, (double) air.workTicks(), (double) Conduct.Diving.PLAN_SLACK, way, escape.ticks(n.pos), n.hole == null ? "-" : n.hole.toShortString(), air.workTicks() + Conduct.Diving.PLAN_SLACK + Air.reserve(way), heuristic(n.pos, n.air), map.dbgWhich(n.pos, n.air)); // DEBUG
	} // DEBUG
	private void dbgLimit() { // DEBUG
		if (map == null) return; // DEBUG
		StringBuilder sb = new StringBuilder(); // DEBUG
		sb.append(String.format(java.util.Locale.ROOT, "LIMIT %s from %s: %d nodes, airRejected %d, tooLittleAir %d, closest %s air %d h %.1f; start h %.1f", target.toShortString(), origin.toShortString(), expanded, airRejected, tooLittleAir, // DEBUG
				closest.pos.toShortString(), closest.air, heuristic(closest.pos, closest.air), heuristic(origin, startNode.air))); // DEBUG
		sb.append("\n  refused for air, by the figure at the step's start: ").append(dbgRej).append("\n  at the goal: ").append(dbgWorkSay()); // DEBUG
		for (var e : java.util.List.of(java.util.Map.entry("closest", closest), java.util.Map.entry("start", startNode))) { // DEBUG
			Node n = e.getValue(); // DEBUG
			sb.append("\n  ").append(e.getKey()).append(' ').append(n.pos.toShortString()).append(": ").append(map.dbgExplain(n.pos, n.air)); // DEBUG
			java.util.List<BlockPos> mr = map.dbgRoute(n.pos); // DEBUG
			sb.append("\n    map route (").append(mr.size()).append(" blocks):"); // DEBUG
			sb.append("\n    the search on it (breathable/waterComing over the head/escape ticks):"); // DEBUG
			for (int j = 0; j < Math.min(40, mr.size()); j++) { BlockPos q = mr.get(j); sb.append(String.format(java.util.Locale.ROOT, " %s=%s%s/%.0f", q.toShortString(), Air.breathable(level, q) ? "B" : "-", Air.waterComing(level, q.above()) ? "C" : "", escape.ticks(q))); } // DEBUG
			sb.append("\n    map route:"); // DEBUG
			for (int j = 0; j < mr.size(); j++) { if (j < 80 || j == mr.size() - 1) sb.append(String.format(java.util.Locale.ROOT, " %s=%s/%.0f", mr.get(j).toShortString(), map.dbgKind(mr.get(j)), map.ticks(mr.get(j)))); else if (j == 80) sb.append(" ..."); } // DEBUG
		} // DEBUG
		com.vale.helperbot.HelperBot.LOGGER.info(sb.toString()); // DEBUG
	} // DEBUG
	private void gapReport(Node end) { // DEBUG
		if (map == null || ahead != null || reachOnly) return; // DEBUG
		java.util.List<Node> route = new ArrayList<>(); // DEBUG
		for (Node n = end; n != null; n = n.parent) route.add(n); // DEBUG
		Collections.reverse(route); // DEBUG
		double past = goal.done(afterRoute(end), end.pos, end.floor) ? 0 : heuristic(end.pos, end.air); // DEBUG
		double hStart = heuristic(origin, startNode.air); // DEBUG
		java.util.Map<String, double[]> byShape = new java.util.TreeMap<>(), byFigure = new java.util.TreeMap<>(); // DEBUG
		java.util.List<String[]> worst = new ArrayList<>(); // DEBUG
		double sumGap = 0; // DEBUG
		for (int k = 1; k < route.size(); k++) { // DEBUG
			Node p = route.get(k - 1), n = route.get(k); // DEBUG
			PathStep st = n.step; // DEBUG
			double c = n.g - p.g, hp = heuristic(p.pos, p.air), hn = heuristic(n.pos, n.air), gap = c - (hp - hn); // DEBUG
			sumGap += gap; // DEBUG
			int dx = n.pos.getX() - p.pos.getX(), dy = n.pos.getY() - p.pos.getY(), dz = n.pos.getZ() - p.pos.getZ(); // DEBUG
			boolean feetW = wet(n.pos, n.wet), headW = wet(n.pos.above(), n.wet), fromHeadW = wet(p.pos.above(), p.wet); // DEBUG
			String shape = st.type() + (dx != 0 && dz != 0 ? " diag" : dx != 0 || dz != 0 ? " straight" : " vertical") // DEBUG
					+ (Math.abs(dx) + Math.abs(dz) > 2 || Math.max(Math.abs(dx), Math.abs(dz)) > 1 ? "-far" : "") // DEBUG
					+ (dy > 0 ? " up" + dy : dy < 0 ? " down" + (-dy) : "") + (st.toBreak().isEmpty() ? "" : " dig") + (st.place() != null ? " build" : "") // DEBUG
					+ (headW || fromHeadW ? " underwater" : feetW ? " wading" : ""); // DEBUG
			String fig = map.dbgWhich(p.pos, p.air); // DEBUG
			for (var e : java.util.List.of(java.util.Map.entry(shape, byShape), java.util.Map.entry(fig, byFigure))) { // DEBUG
				double[] a = e.getValue().computeIfAbsent(e.getKey(), x -> new double[4]); // DEBUG
				a[0]++; a[1] += c; a[2] += hp - hn; a[3] += gap; // DEBUG
			} // DEBUG
			worst.add(new String[]{String.format(java.util.Locale.ROOT, "%08.2f", gap + 10000), String.format(java.util.Locale.ROOT, // DEBUG
					"#%d %s %s->%s cost %.1f h %.1f->%.1f (dropped %.1f) gap %.1f fig %s air %d->%d dig %d", k, shape, p.pos.toShortString(), n.pos.toShortString(), c, hp, hn, hp - hn, gap, fig, p.air, n.air, st.toBreak().size())}); // DEBUG
		} // DEBUG
		StringBuilder sb = new StringBuilder(); // DEBUG
		sb.append(String.format(java.util.Locale.ROOT, "GAP %s from %s%s: %d nodes, %d steps, route %.1f + past %.1f, start h %.1f (%.0f%%), gaps sum %.1f", target.toShortString(), origin.toShortString(), gapReplay ? " (replay)" : "", // DEBUG
				expanded, route.size() - 1, end.g, past, hStart, 100 * hStart / Math.max(1e-9, end.g + past), sumGap)); // DEBUG
		for (var e : java.util.List.of(java.util.Map.entry("by figure at the step's start", byFigure), java.util.Map.entry("by shape", byShape))) { // DEBUG
			sb.append("\n  ").append(e.getKey()).append(" [steps, cost, estimate dropped, gap]:"); // DEBUG
			e.getValue().entrySet().stream().sorted((x, y) -> Double.compare(y.getValue()[3], x.getValue()[3])).forEach(x -> sb.append(String.format(java.util.Locale.ROOT, // DEBUG
					"\n    %-40s %4.0f %8.1f %8.1f %8.1f", x.getKey(), x.getValue()[0], x.getValue()[1], x.getValue()[2], x.getValue()[3]))); // DEBUG
		} // DEBUG
		sb.append("\n  the map's own route where a run of steps short of it starts:"); // DEBUG
		double prevGap = 0; // DEBUG
		for (int k = 1; k < route.size(); k++) { Node p = route.get(k - 1), n = route.get(k); // DEBUG
			double gap = (n.g - p.g) - (heuristic(p.pos, p.air) - heuristic(n.pos, n.air)); // DEBUG
			if (gap > 1 && prevGap <= 1) { // DEBUG
				sb.append("\n    at #").append(k).append(' ').append(p.pos.toShortString()).append(':'); // DEBUG
				java.util.List<BlockPos> mr = map.dbgRoute(p.pos); // DEBUG
				for (int j = 0; j < Math.min(40, mr.size()); j++) sb.append(String.format(java.util.Locale.ROOT, " %s=%s/%.1f", mr.get(j).toShortString(), map.dbgKind(mr.get(j)), map.ticks(mr.get(j)))); // DEBUG
				if (mr.size() > 40) sb.append(" ... ").append(mr.size()).append(" blocks"); // DEBUG
			} // DEBUG
			prevGap = gap; } // DEBUG
		worst.sort((x, y) -> y[0].compareTo(x[0])); // DEBUG
		sb.append("\n  worst steps:"); // DEBUG
		for (String[] w : worst.subList(0, Math.min(25, worst.size()))) sb.append("\n    ").append(w[1]); // DEBUG
		sb.append("\n  route:"); // DEBUG
		for (int k = 1; k < route.size(); k++) { Node p = route.get(k - 1), n = route.get(k); // DEBUG
			sb.append(String.format(java.util.Locale.ROOT, "\n    #%d %s %s c%.1f h%.1f g%.1f a%d %s", k, n.step.type(), n.pos.toShortString(), n.g - p.g, heuristic(n.pos, n.air), n.g, n.air, map.dbgWhich(n.pos, n.air))); } // DEBUG
		com.vale.helperbot.HelperBot.LOGGER.info(sb.toString()); // DEBUG
	} // DEBUG

	/** For the record: estimates of nodes whose breath couldn't swim the least way there (see {@link #heuristic(BlockPos, int)}). */
	private int tooLittleAir;

	private double heuristic(BlockPos pos) {
		if (ahead != null) {
			return ahead.applyAsDouble(pos);
		}
		if (reachOnly) {
			return travel.straight(pos);
		}
		// Where else the goal may hold (see PathGoal#elsewhere): anywhere, and there's nothing to say.
		double elsewhere = goal.elsewhere(pos);
		if (elsewhere == 0) {
			return 0;
		}
		if (map == null) {
			int x0 = origin.getX() - limits.radiusXZ(), y0 = origin.getY() - limits.down(), z0 = origin.getZ() - limits.radiusXZ();
			int x1 = origin.getX() + limits.radiusXZ(), y1 = origin.getY() + limits.up(), z1 = origin.getZ() + limits.radiusXZ();
			double favor = favored == NO_ROUTE ? 1 : Budgets.Search.FAVOR_PREVIOUS;
			// The most it may be under water on a breath, as this search has it (see BlockMap#swimOk).
			double breath = air.limited() ? air.full() : Double.POSITIVE_INFINITY;
			if (keptMaps != null && level instanceof Snapshot world) {
				mapKey = new KeptMaps.Key(origin, x0, y0, z0, x1, y1, z1, target, horizontalOnly, goal.places(), mode,
						sprintSwim(), maxDrop, canBuild, favor, breath, Math.max(0, air.workTicks()));
				map = keptMaps.take(mapKey, world, inventory, favoredSet);
			}
			if (map != null) {
				mapReused = true;
				mapSettledBefore = map.settled;
				mapNanosBefore = map.nanos();
			} else {
				map = new BlockMap(level, inventory, mode, target, horizontalOnly, travel, origin, x0, y0, z0, x1, y1, z1, sprintSwim(), goal.places(),
						favored, favor, maxDrop, canBuild, breath, Math.max(0, air.workTicks()));
			}
		}
		Cells.Section s = cells.at(pos);
		if (s.estimate == null) {
			s.estimate = new double[Cells.SIZE];
			java.util.Arrays.fill(s.estimate, Double.NaN);
		}
		int i = Cells.index(pos);
		double h = s.estimate[i];
		if (Double.isNaN(h)) {
			h = Math.min(map.ticks(pos), elsewhere * map.perBlock());
			s.estimate[i] = h;
		}
		return h;
	}

	/**
	 * The estimate along a route found, against what the route really has left from each of its cells: more
	 * anywhere is an estimate over, which the search's order may not have (see BlockMap, "only ever less"),
	 * logged with where. (The checks that found the ways it was over: E2 59 ticks over a route of 23, the
	 * goal's reach not counted beyond the window; the coarse map's cell middles half a block off, and its
	 * ways by them. What's left is goals that hold further off than their reach says, and the trip
	 * estimate at the window's edge, see BUGS.md.) Only the cost map's own estimate: a search steered by
	 * something else isn't its.
	 */
	private void checkEstimate(Node end) {
		if (ahead != null || reachOnly || map == null) {
			return;
		}
		double worst = 0, said = 0, left = 0;
		BlockPos where = null;
		// Past a stop on the way (see PathGoal#done), the rest as the estimate says there: it's what the
		// estimate before it has to be no more than.
		double past = goal.done(afterRoute(end), end.pos, end.floor) ? 0 : heuristic(end.pos, end.air);
		for (Node n = end; n != null; n = n.parent) {
			double l = end.g - n.g + past, h = heuristic(n.pos, n.air);
			if (h > l * (1 + 1e-6) + 1e-6 && h - l > worst) {
				worst = h - l;
				where = n.pos;
				said = h;
				left = l;
			}
		}
		if (where != null) {
			com.vale.helperbot.HelperBot.LOGGER.warn("HCHECK estimate over by {} at {}: said {}, the route had {} left (route {} ticks from {} to {}, window {}, reach {})",
					String.format(java.util.Locale.ROOT, "%.2f", worst), where.toShortString(), String.format(java.util.Locale.ROOT, "%.2f", said),
					String.format(java.util.Locale.ROOT, "%.2f", left), String.format(java.util.Locale.ROOT, "%.1f", end.g), origin.toShortString(),
					target.toShortString(), limits.radiusXZ(), goal.reach());
		}
	}

	/**
	 * Cells gone through again: one already gone through came up cheaper later (for the TE scenes). An
	 * estimate that drops by more than a step costs from one cell to the next makes many of them.
	 */
	public int reopened() {
		return reopened;
	}

	private int reopened;

	/** Time the cost map took, in ms (for the TE scenes); 0 if there's none. */
	public double mapMillis() {
		return map == null ? 0 : (map.nanos() - mapNanosBefore) / 1e6;
	}

	/**
	 * Out of blocks on the way, a path that doesn't get there stops short of the first one laid: out
	 * on a bridge it can't finish, it would stand over the drop with nothing left to go on with. Only
	 * this path's own blocks count: that other routes of the search ran short says nothing of this
	 * one (it was cut to nothing in a house for a step up it had the blocks for, and stood there).
	 */
	private Result beforeBuilding(Result partial, int blocksLeft) {
		if (blocksLeft > 0) {
			return partial;
		}
		for (int i = 0; i < partial.steps().size(); i++) {
			if (partial.steps().get(i).place() != null) {
				return i == 0 ? Result.EMPTY : new Result(new ArrayList<>(partial.steps().subList(0, i)), false,
						new ArrayList<>(partial.ticks().subList(0, i)), new ArrayList<>(partial.air().subList(0, i)), null, null);
			}
		}
		return partial;
	}

	private static Result reconstruct(Node node, boolean reachesGoal, BlockGetter end) {
		List<BlockPos> work = node.work;
		List<PathStep> steps = new ArrayList<>();
		List<Double> ticks = new ArrayList<>();
		List<Integer> air = new ArrayList<>();
		for (Node n = node; n.step != null; n = n.parent) {
			steps.add(n.step);
			ticks.add(n.ticks);
			air.add(n.air);
		}
		Collections.reverse(steps);
		Collections.reverse(ticks);
		Collections.reverse(air);
		if (!reachesGoal && steps.size() >= Budgets.Search.CUTOFF_MIN_STEPS) {
			int keep = (int) (steps.size() * Budgets.Search.CUTOFF_KEEP);
			steps = new ArrayList<>(steps.subList(0, keep));
			ticks = new ArrayList<>(ticks.subList(0, keep));
			air = new ArrayList<>(air.subList(0, keep));
		}
		return new Result(steps, reachesGoal, ticks, air, work, reachesGoal ? end : null);
	}

	// ---- neighbours ---------------------------------------------------------------------

	/** The head is out of the water where the cell being gone through would dig from (see {@link #clearCost}). */
	private boolean digsDry;

	/** Every step out of {@code node}: each move the bot knows adds its own (see {@link Moves}). */
	private List<Candidate> neighbours(Node node) {
		List<Candidate> out = new ArrayList<>(16);
		Move.From from = stance(node);
		for (Move move : Moves.ALL) {
			move.addSteps(this, node.pos, node.floor, from, out);
		}
		return out;
	}

	/**
	 * What it can do from {@code node}, standing or afloat there: dig (and how fast), build. Sets
	 * {@link #digsDry} for it.
	 */
	private Move.From stance(Node node) {
		BlockPos p = node.pos;
		double cur = node.floor;
		// Dug by the route and flooded since: water, whatever the world it plans on still has there (see Wet).
		boolean flooded = Wet.has(node.wet, p);
		boolean feetWet = flooded || isWater(level, p);
		boolean headWet = wet(p.above(), node.wet);
		// In a protected chunk it's a ghost: it can pass through, but not dig or build from there.
		// Digging and building assume we stand on a full block (or hold still in water).
		// (On top of a fence it's standing too, half a block up: from there digging may be the only way off.)
		// On the ground of this cell: its bottom, or the top of a low block in it (a path, mud, soul
		// sand: the ground itself, see floorHeight). Only the bottom counted, so on a path at the
		// bottom of a pit it wasn't standing, couldn't dig or build, and had no first step at all.
		BlockState in = level.getBlockState(p);
		boolean empty = flooded || BlockTable.empty(in, level, p);
		double ground = empty ? p.getY() : p.getY() + BlockTable.top(in, level, p);
		boolean standing = Math.abs(cur - ground) < ON_GROUND || Math.abs(cur - p.getY()) < ON_GROUND
				|| (!feetWet && BlockTable.top(level.getBlockState(p.below()), level, p.below()) > 1 + 1e-6);
		// Where it really is, a height alone isn't a floor: sinking through water it passed whole
		// heights, within ON_GROUND of each it was "standing", and bridged out of the water over a
		// drop, against nothing, over and over till it drowned. So there it needs one under it.
		// The same in the water, where nothing the plan puts down is ever under it. (Elsewhere further
		// on, the heights are the plan's own: on what the plan stands, a block it puts down a step
		// earlier among them, which the world doesn't have yet.)
		boolean atStart = p.equals(origin) && cur == startNode.floor;
		if ((atStart || feetWet) && standing && empty) {
			BlockState under = level.getBlockState(p.below());
			double top = BlockTable.empty(under, level, p.below()) || climbable(under) ? 0 : BlockTable.top(under, level, p.below());
			standing = top >= 1 - 1e-3 || (!feetWet && top > 1 + 1e-6);
		}
		digsDry = !headWet;
		// Still in the water where it is, it may dig sideways as it always could from there (what
		// it may mine is the hand's gate's to say: see Guard); only building and digging down need the floor.
		// Mining in the water is five times slower unless it stands on something (vanilla).
		return new Move.From(feetWet && !standing ? 5 : 1, !ProtectionZones.isProtected(level, p), standing, feetWet);
	}

	/**
	 * The goal's work in place from {@code node} (see PathGoal#toClear), held to every rule a dig on
	 * the way is: allowed, not by lava, with the head out of the water when each block is mined (what's
	 * dug before it may have let the water in: see Wet), and in one breath. Not its own floor: digging
	 * that out is a way down (DigDownMove), and it would no longer stand where it reckoned to mine
	 * from. If it holds, a node for "there, with that done" goes in the open set at what it all costs,
	 * and reaching it ends the search; the route ends where it stands, and the work goes with it
	 * (Result#work) for whoever the goal is for to mine: what to mine it with and what comes out of it
	 * is theirs to say, not the route's.
	 *
	 * <p>It used to be planned by no one: the gathering task, after the route, took each block in the
	 * way as it came, judged on the world as it was then. Standing in shallow water over a buried
	 * block, it dug out its own floor as "in the way", the shaft below filled with water, and the
	 * block was out of reach (IC2).
	 */
	private void workHere(Node node, List<BlockPos> clear) {
		Move.From from = stance(node);
		if (!from.canAct() || !(from.standing() || from.afloat())) {
			return;
		}
		BlockPos p = node.pos;
		BlockPos head = p.above();
		Wet wet = node.wet;
		List<BlockPos> breaks = new ArrayList<>(clear.size() + 2);
		resetDig();
		double cost = 0;
		for (BlockPos b : clear) {
			if (b.equals(p.below()) || b.equals(p) || b.equals(head) || nearLava(b)) {
				return;
			}
			digsDry = !wet(head, wet);
			if (passable(b)) {
				// A flower, tall grass: nothing to walking, but in the way of the eye. Gone at a touch.
				BlockState state = level.getBlockState(b);
				if (!Guard.canBreak(level, b, state) || !MoveRules.mayDig(!digsDry, Guard.ofTheSea(state))) {
					return;
				}
				breaks.add(b);
				continue;
			}
			int before = breaks.size();
			double c = clearCost(b, breaks, from.digPenalty());
			if (c < 0) {
				return;
			}
			cost += c;
			for (int i = before; i < breaks.size(); i++) {
				BlockPos x = breaks.get(i);
				if (floodsWhenDug(x, wet)) {
					wet = new Wet(x, wet);
					// Water spreads into the open cell of the head beside it, and falls into it from above.
					if (x.equals(head.above()) || x.getY() == head.getY() && x.distManhattan(head) == 1) {
						wet = new Wet(head, wet);
					}
				}
			}
		}
		if (breaks.isEmpty()) {
			return;
		}
		// Its breath, as for a step that stays put and mines that (the same rules: see airAfter).
		PathStep stay = new PathStep(PathStep.Type.WAIT, p, p, List.copyOf(breaks));
		if (airAfter(node, new Candidate(stay, node.floor, cost, dugTicks()), wet) < 0) {
			return;
		}
		// The same place, the same way there, with the work done: a twin of the node.
		Node done = new Node(p, node.floor, node.g + cost, 0, node.parent, node.step, node.air);
		done.ticks = node.ticks;
		done.blocks = node.blocks;
		done.wet = node.wet;
		done.dug = node.dug;
		done.work = List.copyOf(breaks);
		open.add(done);
	}

	// ---- what moves ask of the search (see Planner) --------------------------------------

	@Override
	public BlockGetter world() {
		return level;
	}

	@Override
	public BlockPos origin() {
		return origin;
	}

	@Override
	public boolean givenUp(BlockPos pos) {
		return avoid.givenUp(pos.asLong());
	}

	@Override
	public boolean swimmable(BlockPos pos) {
		return passable(pos) || isOpenWater(level, pos);
	}

	@Override
	public boolean water(BlockPos pos) {
		return isWater(level, pos);
	}

	@Override
	public boolean support(BlockPos pos) {
		return isSupport(level, pos);
	}

	@Override
	public boolean canPlace(BlockPos pos) {
		return Placement.allowed(level, pos, Placement.Kind.BUILD);
	}

	@Override
	public void resetDig() {
		digTicks = 0;
	}

	@Override
	public double dugTicks() {
		return digTicks;
	}

	@Override
	public double walkCost() {
		return walkCost;
	}

	@Override
	public int maxDrop() {
		return maxDrop;
	}

	@Override
	public boolean canBuild() {
		return canBuild;
	}

	@Override
	public boolean sprintSwim() {
		return air.sprintBlocks() > 0;
	}

	/**
	 * Is standing in {@code onto} reached by walking up a stair, moving (dx, dz)? The block under
	 * it is a bottom-half stair rising that way: its lower half is a half step, then the top.
	 */
	public static boolean stairStep(BlockGetter level, BlockPos onto, int dx, int dz) {
		BlockState state = level.getBlockState(onto.below());
		if (!(state.getBlock() instanceof net.minecraft.world.level.block.StairBlock)
				|| state.getValue(net.minecraft.world.level.block.StairBlock.HALF) != net.minecraft.world.level.block.state.properties.Half.BOTTOM) {
			return false;
		}
		Direction up = state.getValue(net.minecraft.world.level.block.StairBlock.FACING);
		return up.getStepX() == dx && up.getStepZ() == dz;
	}

	public static boolean isWater(BlockGetter level, BlockPos pos) {
		// The block's own fluid: what every world here gives for getFluidState too (see BlockTable#water).
		return BlockTable.water(level.getBlockState(pos));
	}

	@Override
	public boolean inWindow(BlockPos pos) {
		return Math.abs(pos.getX() - origin.getX()) <= limits.radiusXZ()
				&& Math.abs(pos.getZ() - origin.getZ()) <= limits.radiusXZ()
				&& pos.getY() - origin.getY() <= limits.up()
				&& origin.getY() - pos.getY() <= limits.down();
	}

	// ---- terrain queries ----------------------------------------------------------------

	/**
	 * Height the feet rest at when standing with feet in cell {@code c}, or NaN if the bot
	 * can't stand there (no ground, no headroom, liquid, hazard, or a block it must not step on).
	 */
	public static double floorHeight(BlockGetter level, BlockPos c) {
		if (!Worlds.loaded(level, c)) {
			return Double.NaN;
		}
		BlockState state = level.getBlockState(c);
		boolean empty = BlockTable.empty(state, level, c);
		double base;
		if (empty && isWater(level, c)) {
			if (BlockTable.dangerous(state)) {
				return Double.NaN;
			}
			if (isWater(level, c.above())) {
				// Fully under water. How deep it may go is up to its air (see Air), not a fixed limit.
				return isOpenWater(level, c.above()) ? c.getY() : Double.NaN;
			}
			// Head out of the water: on the bottom of water a block deep, or swimming at the surface.
			base = surfaceFeet(level, c);
		} else if (empty) {
			double under = BlockTable.top(level.getBlockState(c.below()), level, c.below());
			if (under > 1 + 1e-6 && BlockTable.clean(state)) {
				// On top of a fence or a wall, half a block up in this cell: where it is if it dropped
				// onto one, the props of a mineshaft say. Not standable, it was stuck there for good,
				// with no first step to take. (Only got to from above: it's higher than a jump.)
				base = c.getY() + under - 1;
			} else if (!isPassable(level, c) || !isSupport(level, c.below())) {
				return Double.NaN;
			} else {
				base = c.getY();
			}
		} else {
			// A low block in the feet cell (slab, path, snow layer, carpet) is the ground itself.
			double top = BlockTable.top(state, level, c);
			if (top > 0.9375 + 1e-4 || !ground(state)) {
				return Double.NaN;
			}
			base = c.getY() + top;
		}
		// Headroom: air, or water it can be in (feet in an air pocket under water, say: a block just
		// dug out before the water flows in, where its drop lies). Breath is the air rules' business
		// (see Air), not whether it fits.
		int headTop = (int) Math.floor(base + GameFacts.PLAYER_HEIGHT - 1e-4);
		for (int y = c.getY() + 1; y <= headTop; y++) {
			BlockPos h = new BlockPos(c.getX(), y, c.getZ());
			if (!isPassable(level, h) && !isOpenWater(level, h)) {
				return Double.NaN;
			}
		}
		return base;
	}

	/** Feet height when swimming in water cell {@code c}: at the surface, or fully under. */
	public static double swimHeight(BlockGetter level, BlockPos c) {
		return isWater(level, c.above()) ? c.getY() : surfaceFeet(level, c);
	}

	/**
	 * Feet height in water cell {@code c} with the head out of it: on what's under it if that holds
	 * the feet in this cell (a full block, or a fence or wall half a block up into it), as a player
	 * stands in water a block deep, else afloat. It used to be afloat whatever was under: a little
	 * over the bottom of a shallow sea, never on the ground, it dug five times slower than planned and
	 * couldn't dig down or build from there. Under something lower (a slab, a chest) the feet are down in that cell, not this one.
	 */
	static double surfaceFeet(BlockGetter level, BlockPos c) {
		BlockState in = level.getBlockState(c);
		if (!BlockTable.empty(in, level, c)) {
			// A block in the water here (waterlogged): on it, if it's low enough to be the ground.
			double top = BlockTable.top(in, level, c);
			return top <= 0.9375 + 1e-4 && ground(in) ? c.getY() + top : c.getY() + SWIM_FLOOR;
		}
		double ground = groundUnder(level, c);
		return Double.isNaN(ground) ? c.getY() + SWIM_FLOOR : ground;
	}

	/** Where the feet rest in {@code c} on the block under it, or NaN if that doesn't reach up into it. */
	public static double groundUnder(BlockGetter level, BlockPos c) {
		BlockPos b = c.below();
		BlockState under = level.getBlockState(b);
		if (!Worlds.loaded(level, b) || BlockTable.empty(under, level, b) || !ground(under) || climbable(under)) {
			return Double.NaN;
		}
		double top = BlockTable.top(under, level, b);
		return top > 1 + 1e-6 ? c.getY() + top - 1 : top >= 1 - 1e-3 ? c.getY() : Double.NaN;
	}

	/**
	 * May be stood on: nothing that hurts or that it must not step on. Water in it is no reason: a
	 * chest in a wreck, a slab or stairs in the sea are waterlogged, and were taken for nothing to
	 * stand on while the body stood on them all the same. (Lava never fills a block.)
	 */
	static boolean ground(BlockState state) {
		if (BlockTable.clean(state)) {
			return true;
		}
		return BlockTable.water(state) && !BlockTable.dangerous(state) && !Guard.isNoStep(state);
	}

	/** Water the bot can swim through: no collision, no bubble column or other hazard. */
	public static boolean isOpenWater(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos) || !isWater(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		return BlockTable.empty(state, level, pos) && !BlockTable.dangerous(state);
	}

	public static boolean isPassable(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		if (!BlockTable.empty(state, level, pos) || !BlockTable.clean(state)) {
			return false;
		}
		// Fences and walls are 1.5 blocks tall: the one below sticks half a block up into this cell.
		BlockPos below = pos.below();
		return BlockTable.top(level.getBlockState(below), level, below) <= 1.0 + 1e-6;
	}

	/** A full-height block that can be stood on. */
	public static boolean isSupport(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		return !BlockTable.empty(state, level, pos)
				&& BlockTable.top(state, level, pos) >= 0.999
				&& BlockTable.clean(state)
				&& !climbable(state);
	}

	/**
	 * A ladder, a vine (the game's climbable tag): never a floor to stand on. A ladder's box is a
	 * block tall, so it looked like one, but it's a thin plate against the wall: the middle of the
	 * cell above it, where the plan has the feet, stands on nothing. Over the top of a long ladder in
	 * a trial chamber it fell eleven blocks down the shaft, twice, and the second time died of it.
	 *
	 * <p>A patch until climbing is a move of its own (see PERF_BACKLOG.md, docs/BUGS.md): with that,
	 * a ladder is the way up and down, and this may well have to go, or the plan will never take one.
	 */
	public static boolean climbable(BlockState state) {
		return state.is(net.minecraft.tags.BlockTags.CLIMBABLE);
	}

	@Override
	public double floor(BlockPos c) {
		Cells.Section s = cells.at(c);
		int i = Cells.index(c);
		if (s.floor == null) {
			s.floor = new long[Cells.SIZE];
		}
		long stored = s.floor[i];
		if (stored != 0) {
			return Double.longBitsToDouble(stored - 1);
		}
		double floor = floorHeight(level, c);
		if (!Double.isNaN(floor) && (nearLava(c) || avoid.closed(c.asLong()) || avoid.closed(c.above().asLong()))) {
			floor = Double.NaN;
		}
		s.floor[i] = Double.doubleToLongBits(floor) + 1;
		return floor;
	}

	@Override
	public boolean passable(BlockPos pos) {
		Cells.Section s = cells.at(pos);
		int i = Cells.index(pos);
		if (s.passable == null) {
			s.passable = new byte[Cells.SIZE];
		}
		byte cached = s.passable[i];
		if (cached == 0) {
			cached = isPassable(level, pos) && !avoid.closed(pos.asLong()) ? (byte) 1 : (byte) 2;
			s.passable[i] = cached;
		}
		return cached == 1;
	}

	/**
	 * Ticks (scaled by mode) to clear this cell, 0 if already open, or a large negative
	 * number if it may not be cleared. Adds the cell to {@code breaks} when mining is needed.
	 */
	@Override
	public double clearCost(BlockPos pos, List<BlockPos> breaks, double penalty) {
		if (passable(pos)) {
			return 0;
		}
		// The gate (see Guard#ofTheSea): a route never digs with its head under water, whatever for.
		if (!MoveRules.mayDig(!digsDry, Guard.ofTheSea(level.getBlockState(pos)))) {
			return -1e9;
		}
		if (reachOnly && !level.getBlockState(pos).is(net.minecraft.tags.BlockTags.ICE)) {
			return -1e9;
		}
		Cells.Section s = cells.at(pos);
		int cellIndex = Cells.index(pos);
		if (s.breakTicks == null) {
			s.breakTicks = new int[Cells.SIZE];
		}
		int stored = s.breakTicks[cellIndex];
		int ticks = stored == Cells.BREAK_NO ? -1 : stored - 1;
		if (stored == 0) {
			BlockState state = level.getBlockState(pos);
			// Liquids and other non-solid cells can't be mined out of the way.
			boolean allowed = Worlds.loaded(level, pos)
					&& !BlockTable.empty(state, level, pos)
					&& Guard.canBreak(level, pos, state)
					&& !BlockTable.dangerous(state);
			ticks = allowed ? BreakTimes.estimateTicks(inventory, level, pos, state) : -1;
			if (ticks == Integer.MAX_VALUE) {
				ticks = -1;
			}
			s.breakTicks[cellIndex] = ticks < 0 ? Cells.BREAK_NO : ticks + 1;
		}
		if (ticks < 0) {
			return -1e9;
		}
		breaks.add(pos);
		// Sand or gravel overhead falls into the gap, one block after another: each must be dug too.
		double fallers = 0;
		BlockPos above = pos.above();
		for (int i = 0; i < 16 && level.getBlockState(above).getBlock() instanceof FallingBlock; i++) {
			int t = BreakTimes.estimateTicks(inventory, level, above, level.getBlockState(above));
			fallers += t == Integer.MAX_VALUE ? 0 : t + Estimates.Moves.BREAK_OVERHEAD;
			above = above.above();
		}
		double real = (ticks + Estimates.Moves.BREAK_OVERHEAD + fallers) * penalty;
		digTicks += real;
		return real * mode.digCostFactor + wear(pos) + Guard.breakRiskCost(level, pos);
	}

	/** Tool wear of digging this cell (a preference, not time: see {@link BreakTimes#wearCost}). */
	private double wear(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return wearCache.computeIfAbsent(state, s -> BreakTimes.wearCost(inventory, s));
	}

	private final java.util.Map<BlockState, Double> wearCache = new java.util.HashMap<>();

	@Override
	public boolean nearLava(BlockPos feet) {
		Cells.Section s = cells.at(feet);
		int i = Cells.index(feet);
		if (s.lava == null) {
			s.lava = new byte[Cells.SIZE];
		}
		int cached = s.lava[i];
		if (cached == 0) {
			cached = 2;
			int m = mode.lavaMargin;
			// Lava a level down, beside the block underfoot, can't come up, and nothing knocks the
			// bot about: the shore of a lava pool is somewhere to walk. Beside it at its own height
			// or above, it flows in (and a cell dug out is asked about too: digging down on the shore
			// is still out). The careful mode keeps away from it all.
			int lowest = mode == Mode.SAFE ? -1 : 0;
			search:
			for (int dx = -m; dx <= m; dx++) {
				for (int dz = -m; dz <= m; dz++) {
					for (int dy = lowest; dy <= 2; dy++) {
						if (level.getFluidState(feet.offset(dx, dy, dz)).is(FluidTags.LAVA)) {
							cached = 1;
							break search;
						}
					}
				}
			}
			s.lava[i] = (byte) cached;
		}
		return cached == 1;
	}
}
