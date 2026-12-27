package com.vale.helperbot.path;

import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.moves.MoveRules;
import com.vale.helperbot.path.moves.MoveTimes;
import net.minecraft.world.level.BlockGetter;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.guard.Placement;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.path.moves.Move;
import com.vale.helperbot.path.moves.Moves;
import com.vale.helperbot.path.moves.Recipe;
import com.vale.helperbot.path.moves.Stroke;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
public final class LocalPathfinder {
	/** Search window around the bot and how many nodes may be expanded in it. */
	public record Limits(int radiusXZ, int up, int down, int maxNodes) {
		/** The same window, but at least {@code blocks} each way. */
		public Limits holding(int blocks) {
			return new Limits(Math.max(radiusXZ, blocks), Math.max(up, blocks), Math.max(down, blocks), maxNodes);
		}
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
	/**
	 * A {@link #reachOnly} search goes on from whatever has the most air left, a tick of air outweighing
	 * any cost. So a cell first comes up with the best it will get, and is gone through once: going
	 * by cost, a wide sea took seven goes at each cell, each with a little more air than the last.
	 */
	private static final double MOST_AIR_FIRST = 1e6;
	/** What's off the heights it was given comes after all the rest, whatever the air (see {@link #between}). */
	private static final double OFF_LAST = 1e10;
	private int lowest = Integer.MIN_VALUE, highest = Integer.MAX_VALUE;

	/**
	 * A {@link #reachOnly} search goes through what's between these heights first, and the rest only if there's no
	 * way there. It takes the first it comes to with the most air, however far: let over the hills behind it from
	 * the start, it went to a kelp 68 s off with one 27 s away (W75).
	 */
	public LocalPathfinder between(int lowest, int highest) {
		this.lowest = lowest;
		this.highest = highest;
		return this;
	}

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
	 * {@code expect}: what the plan takes the world to be at the end of each step (see {@link Expect}).
	 */
	public record Result(List<PathStep> steps, boolean reachesGoal, List<Double> ticks, List<Integer> air, List<BlockPos> work, BlockGetter end,
						 List<Expect> expect) {
		static final Result EMPTY = new Result(List.of(), false, List.of(), List.of(), null, null, List.of());
	}

	/**
	 * What the plan takes the world to be once a step is done, as the route has changed it (see AfterRoute): the
	 * head out of the water there or not (Air#breathable), and the blocks it dug that it takes to be dry. For
	 * the movement to hold against what it finds (see MovementController#checkStep): where the two differ, the
	 * plan didn't know the world, as when it dug into gravel with the sea over it.
	 */
	public record Expect(boolean headOut, List<BlockPos> dry) {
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
	static final boolean CHECK_ESTIMATE = System.getenv("HELPERBOT_HCHECK") != null;

	/**
	 * One way of reaching a cell (see {@link #arrive}). While it waits in the open set a cheaper way there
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
		/** No longer than this back up to air from here: the soonest way, or the way it came (see {@link #wayBack}). */
		double back;
		/** With the head under: where this dive went under (null if the search set off under water), and the way since, in ticks as the way-up table has it. */
		Node dive;
		double since;
		/** Real ticks of the step that led here. */
		double ticks;
		/** The next of its cell's (see {@link #kept}). */
		Node also;
		/** A better one came along: not gone on from. */
		boolean dropped;
		/** What's left from here is only known to be no less than f says (see {@link #heuristic(BlockPos, double, double)}). */
		boolean atLeast;
		/** Position in the open set, or -1 when not in it. */
		int heapIndex = -1;
		/** Building blocks left when it gets here: a route can't lay more than it has. */
		int blocks;
		/** What this route has changed of the world (see {@link Doings}). */
		Changes changes;
		/** There, with what it went there for done (see {@link #arrived}): reaching it is the end. */
		boolean done;
		/** The work in place the goal asked for from here first, checked (see {@link #workHere}); null if none. */
		List<BlockPos> work;

		Node(BlockPos pos, double floor, double g, double h, Node parent, PathStep step, int air) {
			this.pos = pos;
			set(floor, g, h, parent, step, air);
		}

		void set(double floor, double g, double h, Node parent, PathStep step, int air) {
			this.floor = floor;
			this.g = g;
			this.f = g + h;
			this.parent = parent;
			this.step = step;
			this.air = air;
		}

		/** The rest of what the step that led here makes of it. */
		void after(Candidate c, AfterRoute world, int blocks, double back, double moved) {
			this.ticks = c.ticks();
			this.blocks = blocks;
			this.changes = world.changes;
			this.back = back;
			boolean under = !Air.breathable(world, pos);
			boolean sameDive = under && parent.back > 0;
			this.dive = sameDive ? parent.dive : under ? this : null;
			this.since = sameDive ? parent.since + moved : 0;
		}
	}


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
	 * re-planned anyway, so these searches lean towards the target more than the rest and stop early
	 * (see below).
	 */
	private final boolean partial;
	/** How much what's left counts for over what it's estimated at (see {@link Budgets.Search#HEURISTIC_WEIGHT}). */
	private final double heuristicWeight;
	/**
	 * Goes through the window to the end, however far: no stopping at its edge. If the
	 * goal isn't in it, the path ends at the cell that was best by {@link #ahead}. For places that
	 * can't be dug through, where the way that looks best is what ends in a dead end.
	 */
	private final boolean whole;
	/** What's left to go from a cell, if the caller knows better than the distance to the target. */
	private final ToDoubleFunction<BlockPos> ahead;
	/**
	 * Can it get there at all, with the way as it is: it digs and builds nothing, and of the routes to a cell only the one with the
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

	/** See {@link #forAir}. */
	private boolean forAir, digOut;

	/**
	 * After a breath, wherever it is: what's left from a cell is its way up, by the same table that let it come down here
	 * (see Escape). With no estimate at all (see PathGoal#anywhere) it went out every way alike, and 40 blocks down in
	 * the open sea it had used up its nodes before it got to the top (AF11).
	 *
	 * @param digOut there's no swimming out: it may dig with its head under water, slowly, whichever way gets it to air soonest
	 */
	public LocalPathfinder forAir(boolean digOut) {
		forAir = true;
		this.digOut = digOut;
		return this;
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
		this.slowerUnder = 1 / com.vale.helperbot.game.Digging.of(inventory).under();
		this.level = level;
		this.inventory = inventory;
		this.mode = mode;
		this.maxDrop = maxDrop;
		this.origin = start;
		this.target = target;
		this.horizontalOnly = horizontalOnly;
		this.limits = limits;
		this.goal = goal;
		this.walkCost = 1.0 / mode.speed(air.sprintBlocks());
		this.before = new AfterRoute(level, null);
		this.here = before;
		this.laid = BuildingBlocks.next(inventory);
		this.canBuild = !reachOnly && BuildingBlocks.count(inventory) > 0;
		this.partial = !whole && (horizontalOnly
				? Math.max(Math.abs(target.getX() - start.getX()), Math.abs(target.getZ() - start.getZ())) > limits.radiusXZ()
				: !inWindow(target));
		this.heuristicWeight = partial ? Budgets.Search.PARTIAL_HEURISTIC_WEIGHT : Budgets.Search.HEURISTIC_WEIGHT;
		this.travel = new TravelEstimate(level, inventory, mode, target, horizontalOnly, goal.reach());

		// The breath it really has: where it needs more before going under, the plan says so (see breathe).
		int startAir = air.now();
		// (Its way up and its estimate on the first step, on the searches' thread: see #prime.)
		startNode = new Node(start, startFloor, 0, 0, null, null, startAir);
		startNode.blocks = BuildingBlocks.count(inventory);
		open.add(startNode);
		keep(start, startNode);
		closest = startNode;
		java.util.Arrays.fill(bestPartial, startNode);
	}

	/**
	 * On the first step: the start's way up, and its estimate, now there's a map for it (see {@link #map}). (The way up was
	 * asked when the search was made, on the server's thread, and with a table of its own, thrown away after.)
	 */
	private void prime() {
		startNode.back = Air.breathable(level, origin) ? 0 : escape.ticks(origin);
		double h = heuristic(origin);
		startNode.f = heuristic(startNode) * heuristicWeight;
		closestH = h;
		java.util.Arrays.fill(bestPartialValue, closestH);
	}

	private boolean primed;
	/** The most any node that came up was reckoned at: what a way has to be under to matter now. */
	private double front;
	/** How much further the map is worked out for a node that came up with only a least, ticks: a step or two. */
	private static final double MORE = 10;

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
			if (node.done) {
				if (airForWork(node)) {
					return finish(node);
				}
				continue;
			}
			if (node.dropped) {
				continue;
			}
			// What's left from it was only known to be more than it took to wait: now a bit more of it.
			front = Math.max(front, node.f);
			if (node.atLeast) {
				double left = heuristic(node.pos, under(node), (front - node.g) / heuristicWeight + MORE);
				node.atLeast = atLeast;
				if (node.g + left * heuristicWeight > node.f) {
					node.f = node.g + left * heuristicWeight;
					open.add(node);
					continue;
				}
			}
			if (goal.test(afterRoute(node), node.pos, node.floor) && airForWork(node)) {
				// (The flood only asks if it can get there at all.)
				double extra = reachOnly ? 0 : goal.extraWork(afterRoute(node), node.pos, node.floor);
				if (extra <= 0) {
					return finish(node);
				}
				open.add(arrived(node, extra, null)); // there may be a better place to do it from yet
			}
			expanded++;
			if (traceCells != null) {
				traceCells.add(node.pos.asLong());
				if (isWater(worldAt(node), node.pos.above())) {
					expandedWet++;
				}
				if (node.step != null && node.step.digs()) {
					expandedDug++;
				}
			}
			double h = reachOnly ? heuristic(node.pos) : (node.f - node.g) / heuristicWeight;
			boolean mayEnd = mayEndAt(node);
			if (mayEnd && h < closestH) {
				closestH = h;
				closest = node;
			}
			if (seen != null) {
				gotTo.put(node.pos.asLong(), h);
				byAir |= node.back == 0;
				if (byUnloaded(node.pos)) {
					ends.add(node.pos.asLong());
				}
			}
			for (int i = 0; i < Budgets.Search.PARTIAL_WEIGHTS.length; i++) {
				double v = h + node.g / Budgets.Search.PARTIAL_WEIGHTS[i];
				if (mayEnd && v < bestPartialValue[i] - 0.01) {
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
			Candidate breath = breathe(node);
			if (breath != null) {
				steps.add(breath);
			}
			if (!reachOnly) {
				List<BlockPos> clear = goal.toClear(afterRoute(node), node.pos, node.floor);
				if (clear != null && !clear.isEmpty()) {
					workHere(node, clear); // (the last to ask of the world here: it mines in it)
				}
			}
			for (Candidate c : steps) {
				// The window is the search's bound, and the cost map's (see BlockMap): a step ends in it, whatever
				// move it's from. Each move checked a cell of its own, and the stair dug up or down checked the
				// one ahead and ended a block over or under it, outside: there the estimate was the trip
				// estimate's, over (W64).
				if (!inWindow(c.step().to())) {
					pastASide |= pastASide(c.step().to());
					if (seen != null) {
						ends.add(node.pos.asLong());
					}
					continue;
				}
				AfterRoute after = c.after();
				int airLeft = airAfter(node, c);
				double back = backAfter;
				if (airLeft < 0) {
					if (seen != null) {
						shortOfAir.add(node.pos.asLong());
					}
					continue; // couldn't get back up from there in time
				}
				int blocks = node.blocks - (c.step().lays() ? 1 : 0);
				if (blocks < 0) {
					blocksShort++; // none left to lay
					continue;
				}
				long key = c.step().to().asLong();
				double g = node.g + c.cost() * (favored.test(key) ? Budgets.Search.FAVOR_PREVIOUS : 1);
				arrive(node, c, after, g, airLeft, blocks, back);
			}
		}
		Node end = partialEnd();
		result = end == startNode ? Result.EMPTY : reconstruct(end, false, null);
		resultCost = end.g;
		// What walking the steps it hands back gains: they may stop short of the node they were made
		// for (its last tenth, and once the bridge it hadn't the blocks to finish). Measured at that node, a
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
		if (CHECK_ESTIMATE && !everyArrival) {
			checkNothingMissed();
		}
		return true;
	}

	/** The way there is found, ending at {@code node}. */
	private boolean finish(Node node) {
		result = reconstruct(node, true, afterRoute(node));
		resultCost = node.g;
		if (CHECK_ESTIMATE) {
			checkEstimate(node);
		}
		progress = (heuristic(origin) - heuristic(node.pos)) / walkCost;
		return true;
	}

	/** The same place by the same way as {@code node}, with what it went there for done, at {@code cost} more. */
	private static Node arrived(Node node, double cost, List<BlockPos> work) {
		Node end = new Node(node.pos, node.floor, node.g + cost, 0, node.parent, node.step, node.air);
		end.ticks = node.ticks;
		end.blocks = node.blocks;
		end.changes = node.changes;
		end.back = node.back;
		end.done = true;
		end.work = work;
		return end;
	}

	/**
	 * May a path that doesn't reach the goal end here? Not out on a block it has just laid, over whatever it's
	 * bridging, unless it sees no further and has blocks to go on with. Asked before the end is picked: it used
	 * to be picked first, the last few blocks laid out over a lava sea (near, and cheap), and then cut back to
	 * before the first of them for ending there, which was nothing; the way round, 60 blocks nearer, had been found
	 * and was never looked at, and the bot gave up at the end of its bridge (PP4).
	 */
	private boolean mayEndAt(Node node) {
		return node.step == null || !node.step.lays() || node.blocks > 0 && atEdgeOfSight(node.pos);
	}

	/**
	 * Going on laying from here, the next block may be past what it sees: the window, or what's loaded. Across or up,
	 * as that's where laying goes: at the bottom of the window it had dug down 16, laid one block out from there and stood on it (RB4).
	 */
	private boolean atEdgeOfSight(BlockPos pos) {
		for (Direction d : Direction.values()) {
			BlockPos next = pos.relative(d);
			if (d != Direction.DOWN && (!inWindow(next) || !Worlds.loaded(level, next))) {
				return true;
			}
		}
		return false;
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
	 * are the same cell again with more air (see #arrive).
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
		if (seen != null) {
			m.put("waysOut", seen.waysOut());
			m.put("nothingLeft", seen.nothingLeft());
		}
		if (traceCells != null) {
			m.put("cells", traceCells.size());
			m.put("wetNodes", expandedWet);
			m.put("dugNodes", expandedDug);
			m.put("mapMs", map == null ? 0 : (map.nanos() - mapNanosBefore) / 1_000_000);
			m.put("mapSettled", map == null ? 0 : map.settled - mapSettledBefore);
			m.put("mapReused", mapReused);
		}
		if (result != null) {
			m.put("reaches", result.reachesGoal());
			m.put("steps", result.steps().size());
			if (!result.steps().isEmpty()) {
				m.put("end", result.steps().get(result.steps().size() - 1).to());
				m.put("cost", resultCost);
				List<Object> path = new ArrayList<>();
				for (PathStep st : result.steps().subList(0, Math.min(result.steps().size(), 300))) {
					path.add(List.of(st.name(), st.to()));
				}
				m.put("path", path);
			}
		}
		return m;
	}

	/**
	 * The answer is no, inside the window (there may be a way round outside: see {@link #moreToTheSides}): the target was
	 * in it, and it went through every cell it could get to, breaths included, without coming to the goal. A partial path out of such a search leads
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

	private boolean pastASide;

	private boolean pastASide(BlockPos pos) {
		return Math.abs(pos.getX() - origin.getX()) > limits.radiusXZ() || Math.abs(pos.getZ() - origin.getZ()) > limits.radiusXZ();
	}

	/**
	 * From somewhere it got to it could have gone on past a side of the window: a way round out there it hasn't seen. If it
	 * found none and this is false, there's none, however wide it looks.
	 */
	public boolean moreToTheSides() {
		return pastASide;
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

	/** The start's estimate with the breath it sets off with (see #heuristic(Node)): for the ruler scenes (TE). */
	public double startEstimate() {
		return heuristic(startNode);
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
			if (airAfter(startNode, c) < 0) {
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

	/** The world as no route has touched it yet, asked the same way. */
	private final AfterRoute before;
	/**
	 * The world the moves go on from: as the route to the node being gone through leaves it (see
	 * {@link #neighbours}). What the search keeps of each cell ({@link Cells}) is of the world before,
	 * and holds wherever the route hasn't changed what it was worked out from.
	 */
	private AfterRoute here;
	/** What it lays (see BuildingBlocks#next). */
	private final BlockState laid;
	private AfterRoute lastWorld;

	/** The world as the route to {@code node} leaves it. */
	private AfterRoute worldAt(Node node) {
		if (node.changes == null) {
			return before;
		}
		if (lastWorld == null || lastWorld.changes != node.changes) {
			lastWorld = new AfterRoute(level, node.changes);
		}
		return lastWorld;
	}

	/** The world as the route to {@code node} leaves it, for its goal: the world itself if it changed nothing. */
	private BlockGetter afterRoute(Node node) {
		return node.changes == null ? level : worldAt(node);
	}

	/**
	 * The way up worked out with what's {@code kept} by whoever asks for this bot (see Escape.Kept): what an
	 * earlier search worked out from the same blocks isn't worked out again, nor what anyone read read again.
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

	/**
	 * Goes by what the trip's searches have got to so far, and has it to add to that (see {@link Seen}, {@link #tellSeen}): for one
	 * that only goes part of the way. (With the target in the window, or gone through whole, it sees for itself.)
	 */
	public LocalPathfinder seeing(Seen seen) {
		if (partial) {
			this.seen = seen;
			gotTo = new it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap();
			ends = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
			shortOfAir = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		}
		return this;
	}

	private Seen seen;
	/** Blocks it got to, with what's left from each, and those of them it could have gone on from, past the window or what's loaded. */
	private it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap gotTo;
	private it.unimi.dsi.fastutil.longs.LongOpenHashSet ends;
	/** Blocks it couldn't go on from and still get back up in time; and whether it came by anywhere it could breathe. */
	private it.unimi.dsi.fastutil.longs.LongOpenHashSet shortOfAir;
	private boolean byAir;

	/**
	 * Done: what it got to goes with what the others did. Where the breath ended is as far as it goes if it came by air on
	 * the way (the plan breathes there, see {@link #breathe}: a full breath goes no further); if not, there may be more to
	 * see from there another time. It went through all there was if nothing was left to look at, and nothing else
	 * turned down that may do later: for want of blocks, too deep a drop for the health it has now, blocks it's
	 * steering round for a while (see {@link Avoided}).
	 */
	public void tellSeen() {
		if (seen != null && result != null && !result.reachesGoal()) {
			if (!byAir) {
				ends.addAll(shortOfAir);
			}
			seen.add(gotTo, ends, open.isEmpty() && blocksShort == 0 && avoid.closed().isEmpty() && maxDrop >= mode.maxDrop);
		}
	}

	/**
	 * Everything it looked at, once it's done, if that's all there is to get to from where it set off: nothing was left to look at, and
	 * nowhere it got to was at the edge of the window or of what's loaded. Null if there may be more (see {@link Asked}).
	 */
	Asked.Box looked() {
		if (gotTo == null || gotTo.isEmpty() || !open.isEmpty() || !ends.isEmpty()) {
			return null;
		}
		int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
		for (long p : gotTo.keySet()) {
			int x = BlockPos.getX(p), y = BlockPos.getY(p), z = BlockPos.getZ(p);
			x0 = Math.min(x0, x);
			y0 = Math.min(y0, y);
			z0 = Math.min(z0, z);
			x1 = Math.max(x1, x);
			y1 = Math.max(y1, y);
			z1 = Math.max(z1, z);
		}
		// What a step from a cell asks of lies this far off it: beside it (as the copy's own margin has it, see Snapshot#around),
		// what falls or runs down into a dig (see Flood), and what it might drop to.
		int beside = 4;
		return new Asked.Box(new BlockPos(x0 - beside, y0 - beside - mode.maxDrop, z0 - beside), new BlockPos(x1 + beside, y1 + beside + Air.FLOODS_FROM, z1 + beside));
	}

	/** Next to a chunk, or a section, that isn't loaded: what's there hasn't been seen. */
	private boolean byUnloaded(BlockPos p) {
		int x = p.getX() & 15, y = p.getY() & 15, z = p.getZ() & 15;
		return x == 0 && !Worlds.loaded(level, p.west()) || x == 15 && !Worlds.loaded(level, p.east())
				|| z == 0 && !Worlds.loaded(level, p.north()) || z == 15 && !Worlds.loaded(level, p.south())
				|| y == 0 && p.getY() > level.getMinY() && !Worlds.loaded(level, p.below())
				|| y == 15 && p.getY() < level.getMaxY() && !Worlds.loaded(level, p.above());
	}

	private KeptMaps keptMaps;
	private it.unimi.dsi.fastutil.longs.LongOpenHashSet favoredSet;
	private KeptMaps.Key mapKey;
	/** The map came from the last search of the same (see KeptMaps); what it had settled and spent by then. */
	private boolean mapReused;
	private int mapSettledBefore;
	private long mapNanosBefore;

	/** Done with the map, and the table of the way up: kept for the next search (see #reusing, #keeping). Not after a search that failed. */
	public void keepMap() {
		escape.keep();
		if (keptMaps != null && mapKey != null && map != null && level instanceof Snapshot world) {
			long cells = (long) (mapKey.x1() - mapKey.x0() + 1) * (mapKey.y1() - mapKey.y0() + 1) * (mapKey.z1() - mapKey.z0() + 1);
			keptMaps.give(mapKey, world, inventory, favoredSet, map, cells);
		}
	}

	/** Ticks to air from {@code feet} in the world a route leaves: by what's there, and what it opened itself. */
	private double wayUp(AfterRoute world, BlockPos feet) {
		if (world.changes == null) {
			return escape.ticks(feet);
		}
		if (Air.breathable(world, feet)) {
			return 0;
		}
		double ticks = waysUpIn(world).ticks(feet);
		if (CHECK_ESTIMATE && ++waysUpAsked % CHECK_WAY_UP == 0) {
			checkWayUp(world, feet, ticks);
		}
		return ticks;
	}

	/** No way up is sooner than this (see EscapeAfter#atLeast): what it's asked for first, as it's to hand. */
	private double wayUpAtLeast(AfterRoute world, BlockPos feet) {
		return world.changes == null ? escape.ticks(feet) : waysUpIn(world).atLeast(feet);
	}

	private EscapeAfter waysUpIn(AfterRoute world) {
		if (waysUp.size() >= Budgets.Escape.ROUTES) {
			waysUp.clear();
		}
		return waysUp.computeIfAbsent(world.changes, c -> new EscapeAfter(escape, world));
	}

	/** Per route's changes (the very same ones: routes that go on without another share them): see {@link EscapeAfter}. */
	private final java.util.Map<Changes, EscapeAfter> waysUp = new java.util.IdentityHashMap<>();
	private int waysUpAsked;
	private static final int CHECK_WAY_UP = 4999;

	/**
	 * With the estimate check on: the way up brought up to date, against one made whole for that world (it
	 * may be no longer), and against the water gone through from there, a block at a time (nor sooner).
	 */
	private void checkWayUp(AfterRoute world, BlockPos feet, double ticks) {
		double whole = new Escape(new AfterRoute(level, world.changes), inventory, air).ticks(feet);
		double through = EscapeAfter.goneThrough(world, feet, air.sprintBlocks() > 0, ticks);
		if (ticks > whole + 0.01 || ticks < through - 0.01) {
			com.vale.helperbot.HelperBot.LOGGER.warn("HCHECK way up from {}: {} brought up to date, {} made whole, {} gone through", feet.toShortString(), ticks, whole, through);
		}
	}

	/**
	 * How long it takes at the most back up to air after {@code step}: the way it came, one move more than
	 * from where it set off. Sprinted where it may be if the food lasts for any way a breath does, as the
	 * table has it (see Escape#along), else at the plain speed. Infinite if the step isn't one that can be
	 * gone back, or changed the world, but for an opening dug from where it can still breathe. Enough breath for that is enough, and the soonest way out needn't be
	 * looked for (a lid of ice over a whole sea: every hole dug in it had the water round it gone through,
	 * as deep as each dive, W67).
	 */
	private double wayBack(Node from, PathStep step, AfterRoute after) {
		BlockPos a = step.from(), b = step.to();
		int across = Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ()), up = Math.abs(a.getY() - b.getY());
		boolean there = after.changes == from.changes || from.back == 0 && Air.breathable(after, a);
		if (!there || !roomToSwim(after, a) || !roomToSwim(after, b) || up > 1 && (across > 0 || up > 2 || !roomToSwim(after, a.below()))) {
			return Double.POSITIVE_INFINITY; // (two down: through the floor, see DigDownMove)
		}
		return from.back + byTable(step, after, air.sprintBlocks() >= air.full() * GameFacts.UNDER_WATER_TOP_SPEED);
	}

	/** Ticks of a step under water by the swim's moves, as the way-up table has them (see Stroke), sprinted with the head in water at both ends. */
	private static double byTable(PathStep step, AfterRoute world, boolean sprints) {
		BlockPos a = step.from(), b = step.to();
		return com.vale.helperbot.path.moves.Stroke.between(a.getX() - b.getX(), a.getY() - b.getY(), a.getZ() - b.getZ(),
				sprints && Air.submerged(world, a) && Air.submerged(world, b));
	}

	private static boolean roomToSwim(BlockGetter world, BlockPos feet) {
		return canBeIn(world, feet) && canBeIn(world, feet.above());
	}

	/** The way back up the last {@link #airAfter} reckoned with (see Node#back). */
	private double backAfter;

	/**
	 * Air budget left after taking this step, or -1 if the step isn't allowed: with the head under
	 * water at the end of it, there must still be enough to get back up from there (see
	 * {@link Air#reserve}). Ending with the head in air is a fresh breath.
	 */
	private int airAfter(Node from, Candidate c) {
		BlockPos to = c.step().to();
		AfterRoute after = c.after();
		if (!air.limited()) {
			return 0;
		}
		backAfter = 0;
		// (What it does first where it stands has its own breath: see Doings.)
		double had = c.breath(), going = c.ticks() - c.inPlace();
		if (Air.breathable(after, to)) {
			// Head out of the water: the breath comes back as it goes, at vanilla's pace, not all at once.
			return (int) Math.min(air.full(), had + air.refill() * going);
		}
		// Charged with the real time the step takes, not its cost (which includes preferences).
		int left = (int) (had - Math.ceil(going));
		// Kept all through the step, not just at its end: mining first, it stays where it set off
		// meanwhile, maybe further from air than where it ends up (a long dig down there ran out of
		// breath half way through, by the start's reckoning, on a step that ended fine).
		double way = after.changes == null ? Double.POSITIVE_INFINITY : wayBack(from, c.step(), after); // (the shared table's are to hand)
		if (!Air.enough(left, way, Conduct.Diving.PLAN_SLACK) && Air.enough(left, wayUpAtLeast(after, to), Conduct.Diving.PLAN_SLACK)) {
			way = wayUp(after, to);
		}
		backAfter = way;
		if (c.step().digs()) {
			way = Math.max(way, wayUp(worldAt(from), from.pos));
		}
		if (!Air.enough(left, way, Conduct.Diving.PLAN_SLACK)) {
			airRejected++;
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
		if (!air.limited() || node.air >= air.full() || !Air.breathable(here, node.pos) || !passable(node.pos.above())) {
			return null;
		}
		double ticks = Math.ceil((air.full() - node.air) / air.refill());
		return new Candidate(new PathStep(node.pos, node.pos, new Doing(Doing.Kind.BREATHE, node.pos, ticks, null)), node.floor, ticks, ticks, 0, node.air, here);
	}

	/**
	 * What it does on arrival takes breath too (see {@link Air.Profile#workTicks}): a goal that
	 * doesn't leave that isn't one, and the search goes on. This is what says if prey is too deep:
	 * how deep it lies says nothing of how long the way is from where the bot is.
	 */
	private boolean airForWork(Node node) {
		return !air.limited() || air.workTicks() <= 0 || Air.breathable(worldAt(node), node.pos)
				|| Air.enough(node.air, wayUp(worldAt(node), node.pos), air.workTicks() + Conduct.Diving.PLAN_SLACK);
	}

	/**
	 * A way of reaching the cell step {@code c} ends in: gone on from, unless one there is already as soon and
	 * has as much air, or it's of no use. It is if it's the soonest, or has the most air there is by the way it
	 * went under (see {@link #mostThereIs}): where the soonest has the air to go on, it's the better, and where
	 * it hasn't, the other has all that can be had. What's in between is never needed to get somewhere.
	 * What can be lost is time (the most air may have been kept by going along the top, slower).
	 *
	 * <p>In water no route has touched that's two a cell; each opening a route has dug may add one. It used to
	 * be two for each of 13 steps of air, and a cell of the open sea was gone through some 15 times: every
	 * bit less time costs a bit more air there, sprinting under water, so each was the best of its step,
	 * and a million nodes went on the top of the sea (SWIM_LIMIT 11.8).
	 */
	private void arrive(Node from, Candidate c, AfterRoute after, double g, int airLeft, int blocks, double back) {
		BlockPos to = c.step().to();
		boolean soonest = true;
		for (Node n = kept(to); n != null; n = n.also) {
			// (The flood goes by the air alone: it only asks if it can get there.)
			boolean asSoon = n.g <= g || reachOnly;
			if (asSoon && n.air >= airLeft) {
				return;
			}
			soonest &= !asSoon;
		}
		if (!soonest && !reachOnly && !everyArrival && !mostThereIs(from, c, after, airLeft)) {
			return;
		}
		double moved = byTable(c.step(), after, air.sprintBlocks() > 0);
		// (As Node#after has it, and #under.)
		double under = from.back == 0 || Air.breathable(after, to) ? 0 : from.dive != null ? from.since + moved : air.full() - airLeft;
		double toGoal = heuristic(to, under, (front - g) / heuristicWeight);
		boolean more = atLeast;
		// Those it's better than: one still waiting is this one now, just cheaper.
		Node next = null, left = null;
		for (Node n = kept(to), also; n != null; n = also) {
			also = n.also;
			if (n.air > airLeft || n.g < g && !reachOnly) {
				n.also = left;
				left = n;
			} else if (next == null && n.heapIndex >= 0 && !reachOnly && g + toGoal * heuristicWeight <= n.f) {
				next = n;
			} else {
				n.dropped = true;
				if (n.heapIndex < 0) {
					reopened++; // gone through already, and now a better way there
				}
			}
		}
		if (next != null) {
			next.set(c.floor(), g, toGoal * heuristicWeight, from, c.step(), airLeft);
			next.after(c, after, blocks, back, moved);
			open.decreased(next);
		} else {
			next = new Node(to, c.floor(), g, toGoal * heuristicWeight, from, c.step(), airLeft);
			next.after(c, after, blocks, back, moved);
			if (reachOnly) {
				next.f += (air.full() - airLeft) * MOST_AIR_FIRST + (to.getY() < lowest || to.getY() > highest ? OFF_LAST : 0);
			}
			open.add(next);
		}
		next.atLeast = more;
		next.also = left;
		keep(to, next);
	}

	/** The ways of reaching a cell gone on from so far, one to the {@link Node#also next}; null for none. */
	private Node kept(BlockPos pos) {
		Node[] nodes = cells.at(pos).nodes;
		return nodes == null ? null : nodes[Cells.index(pos)];
	}

	private void keep(BlockPos pos, Node first) {
		Cells.Section s = cells.at(pos);
		if (s.nodes == null) {
			s.nodes = new Node[Cells.SIZE];
		}
		s.nodes[Cells.index(pos)] = first;
	}

	/**
	 * Is this the most air anyone can have where the step ends? Head out, that's a full breath. Under water
	 * nothing is dug, so the water a dive goes through is what it is, and each tick of it costs one of air:
	 * the most is a full breath less the way from the nearest air, gone straight. In doubt it is: one gone
	 * on from for nothing costs time, one left out may be the way.
	 */
	private boolean mostThereIs(Node from, Candidate c, AfterRoute after, int airLeft) {
		BlockPos to = c.step().to();
		if (Air.breathable(after, to)) {
			return airLeft >= air.full();
		}
		if (from.back == 0) {
			return from.air >= air.full(); // going under
		}
		Node dive = from.dive;
		if (dive == null || dive.parent.air < air.full()) {
			return false;
		}
		// Not if there's nearer air than it came from, by the table every route shares, nor, through an opening
		// of the route's own (which that doesn't have), if it could have come straighter from where it went under.
		double came = from.since + byTable(c.step(), after, air.sprintBlocks() > 0) - 0.01;
		return came <= escape.ticks(to) - dive.back && (after.changes == null || came <= escape.straight(to, dive.pos));
	}

	/** Goes on from every way of reaching a cell that has more air than those before it: for {@link #checkNothingMissed}. */
	private boolean everyArrival;

	private static final int CHECK_AGAIN = 300_000;

	/** With the estimate check on: a search that found no way, again with no way of reaching a cell left out for its air. */
	private void checkNothingMissed() {
		// (Not the largest: gone through twice, the hunt waiting for one gives up meanwhile, HU2.)
		if (reachOnly || partial || expanded > CHECK_AGAIN || !air.limited() || airRejected == 0) {
			return;
		}
		LocalPathfinder all = new LocalPathfinder(level, inventory, mode, maxDrop, origin, startNode.floor, goal, target, horizontalOnly, limits,
				avoid, air, favored, whole, ahead, false);
		all.everyArrival = true;
		while (!all.step(Long.MAX_VALUE / 2)) {
			// to the end
		}
		if (all.result.reachesGoal()) {
			com.vale.helperbot.HelperBot.LOGGER.warn("HCHECK missed: no way from {} to {} in {} nodes, but one of {} steps, cost {}, going on from every way of reaching a cell",
					origin.toShortString(), target.toShortString(), expanded, all.result.steps().size(), all.resultCost);
		}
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
			Node[] nodes;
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

	/** The estimate for a node: from its cell, by how long it has been under. */
	private double heuristic(Node n) {
		return heuristic(n.pos, under(n), Double.POSITIVE_INFINITY);
	}

	/** How long it has been under water at {@code n}, ticks, at the least (see Node#since); 0 with its head out. */
	private double under(Node n) {
		return n.back == 0 ? 0 : n.dive != null ? n.since : air.full() - n.air;
	}

	/**
	 * The estimate for a cell, on a full breath where it went under. See {@link #heuristic(BlockPos, double, double)}.
	 */
	private double heuristic(BlockPos pos) {
		return heuristic(pos, 0, Double.POSITIVE_INFINITY);
	}

	/** The last estimate was only a least (see BlockMap#atLeast). */
	private boolean atLeast;

	/**
	 * What's left from a cell for a node that's been under water {@code under} ticks there. Over {@code enough}
	 * it need only be a least ({@link #atLeast}): the node is asked about again when it comes up.
	 */
	private double heuristic(BlockPos pos, double under, double enough) {
		atLeast = false;
		if (ahead != null) {
			return ahead.applyAsDouble(pos);
		}
		if (reachOnly) {
			return travel.straight(pos);
		}
		if (forAir) {
			double up = escape.ticks(pos);
			// (No way up that it knows of: nothing to say. Digging, there may be a sooner one than it knows, but then it has just
			// come to nothing by the ones it knows, and a way out is what counts.)
			return Double.isInfinite(up) ? 0 : up;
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
			// The most it may be under water on a breath, as this search has it (see BlockMap#offer).
			double breath = air.limited() && air.full() < Air.UNLIMITED ? air.full() : Double.POSITIVE_INFINITY;
			if (keptMaps != null && level instanceof Snapshot world) {
				mapKey = new KeptMaps.Key(origin, x0, y0, z0, x1, y1, z1, target, horizontalOnly, goal.places(), mode,
						sprintSwim(), maxDrop, canBuild, favor, breath, Math.max(0, air.workTicks()), seen == null ? 0 : seen.version());
				map = keptMaps.take(mapKey, world, inventory, favoredSet);
			}
			if (map != null) {
				mapReused = true;
				mapSettledBefore = map.settled;
				mapNanosBefore = map.nanos();
				map.by(escape);
			} else {
				map = new BlockMap(level, inventory, mode, target, horizontalOnly, travel, origin, x0, y0, z0, x1, y1, z1, sprintSwim(), goal.places(),
						favored, favor, maxDrop, canBuild, breath, Math.max(0, air.workTicks()), seen, escape);
			}
		}
		double h = map.ticks(pos, under, enough), other = elsewhere * map.perBlock();
		atLeast = map.atLeast && h < other;
		return Math.min(h, other);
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
		double past = goal.done(afterRoute(end), end.pos, end.floor) ? 0 : heuristic(end);
		for (Node n = end; n != null; n = n.parent) {
			double l = end.g - n.g + past, h = heuristic(n);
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
	 * With the estimate check on: a step against what the cost map says of it, block by block ({@code via}, if it
	 * goes through one). More is the two readings of its recipe not saying the same (see moves/AtLeast), or
	 * something of the step the estimate doesn't see, and takes for better than it is. Only in the world as it
	 * was, which is all the map knows.
	 */
	private void checkStep(Candidate c, BlockPos via) {
		if (map == null || there.changes != null || ahead != null || reachOnly || overs >= 3) {
			return;
		}
		BlockPos a = c.step().from(), to = c.step().to();
		List<BlockPos> cells = new ArrayList<>();
		cells.add(a);
		if (via != null) {
			cells.add(via);
		} else if (to.getX() != a.getX() || to.getZ() != a.getZ()) {
			for (int y = a.getY() - 1; y > to.getY(); y--) {
				cells.add(new BlockPos(to.getX(), y, to.getZ())); // (falling)
			}
		}
		cells.add(to);
		double said = 0;
		for (int i = 1; i < cells.size(); i++) {
			said += map.step(cells.get(i - 1), cells.get(i));
		}
		if (said > c.cost() * (1 + 1e-6) + 1e-6) {
			overs++;
			com.vale.helperbot.HelperBot.LOGGER.warn("HCHECK step over: {} from {} by {}: said {}, it takes {}, digs {}", c.step().name(), a.toShortString(),
					cells.subList(1, cells.size()), String.format(java.util.Locale.ROOT, "%.2f", said), String.format(java.util.Locale.ROOT, "%.2f", c.cost()), c.step().toBreak());
		}
	}

	private int overs;

	/**
	 * Cells gone through again: one already gone through came up cheaper later (for the TE scenes). An
	 * estimate that drops by more than a step costs from one cell to the next makes many of them.
	 */
	public int reopened() {
		return reopened;
	}

	private int reopened;

	/** Ways the cost map kept for the blocks under water (for the RG scenes); 0 if there's none. */
	public int mapWays() {
		return map == null ? 0 : map.ways();
	}

	/** Time the cost map took, in ms (for the TE scenes); 0 if there's none. */
	public double mapMillis() {
		return map == null ? 0 : (map.nanos() - mapNanosBefore) / 1e6;
	}

	private Result reconstruct(Node node, boolean reachesGoal, BlockGetter end) {
		List<BlockPos> work = node.work;
		List<PathStep> steps = new ArrayList<>();
		List<Double> ticks = new ArrayList<>();
		List<Integer> air = new ArrayList<>();
		List<Expect> expect = new ArrayList<>();
		for (Node n = node; n.step != null; n = n.parent) {
			steps.add(n.step);
			ticks.add(n.ticks);
			air.add(n.air);
			AfterRoute world = worldAt(n);
			List<BlockPos> dry = new ArrayList<>();
			for (BlockPos b : n.step.toBreak()) {
				if (!isWater(world, b)) {
					dry.add(b);
				}
			}
			expect.add(new Expect(Air.breathable(world, n.pos), dry));
		}
		Collections.reverse(steps);
		Collections.reverse(ticks);
		Collections.reverse(air);
		Collections.reverse(expect);
		if (!reachesGoal && steps.size() >= Budgets.Search.CUTOFF_MIN_STEPS) {
			int keep = (int) (steps.size() * Budgets.Search.CUTOFF_KEEP);
			while (keep < steps.size() && steps.get(keep - 1).lays()) {
				keep++; // (not half way over a bridge: see #mayEndAt)
			}
			steps = new ArrayList<>(steps.subList(0, keep));
			ticks = new ArrayList<>(ticks.subList(0, keep));
			air = new ArrayList<>(air.subList(0, keep));
			expect = new ArrayList<>(expect.subList(0, keep));
		}
		return new Result(steps, reachesGoal, ticks, air, work, reachesGoal ? end : null, expect);
	}

	// ---- neighbours ---------------------------------------------------------------------

	/** The node whose steps are being worked out, and the world there. */
	private Node at;
	private AfterRoute there;
	/** There: the feet in water, the head out of it, and how much slower it digs (see Air#digPenalty). */
	private boolean wetThere, dryThere;
	private double slower;
	/** There: not in a protected chunk (in one it's a ghost, it may go through but not dig or build), and firm on its feet. */
	private boolean mayActThere, firmThere;

	/** Every step out of {@code node}: each move the bot knows tells its own (see {@link Moves}). */
	private List<Candidate> neighbours(Node node) {
		stance(node);
		doings.out = new ArrayList<>(16);
		for (Move move : Moves.ALL) {
			move.tell(doings, node.pos);
		}
		return doings.out;
	}

	/**
	 * A step's doings gone through in order, each in the world the one before left ({@link #here}): the one
	 * place that says whether they can be done, what they take and what comes of them (see Recipe). The moves
	 * used to go on from the world as it was, all but the water a dig had let in under the bot's own feet: a
	 * floor the route had dug out was still there to stand on, its own tunnel was rock to dig again. One, used
	 * again for each step.
	 */
	private final class Doings implements Recipe {
		/** The steps told that can be done. */
		private List<Candidate> out;
		/** What's done so far, the last of it (see Doing). */
		private Doing last;
		/** It dug something. */
		private boolean dug;
		/** Where it has got to, and its feet's height there. */
		private BlockPos pos;
		private double floor;
		private double cost, ticks, inPlace, breath;
		/** The head is out of the water where it sets off, by now. */
		private boolean dry;
		/** Something in it can't be done: the rest needn't be looked at. */
		private boolean refused;
		/** The cell it goes through on the way, if it does; for the check against the estimate. */
		private BlockPos via;

		@Override
		public boolean mayDig() {
			return mayActThere && (firmThere || wetThere);
		}

		@Override
		public boolean mayDigDown() {
			return mayActThere && firmThere;
		}

		@Override
		public boolean digsOut() {
			return digOut;
		}

		@Override
		public boolean mayBuild() {
			return mayActThere && firmThere && canBuild;
		}

		@Override
		public boolean inWater() {
			return wetThere || isWater(there, at.pos.above());
		}

		@Override
		public Recipe step() {
			return start();
		}

		@Override
		public Recipe open(BlockPos c) {
			refused = refused || !passable(c);
			return this;
		}

		@Override
		public Recipe water(BlockPos c) {
			refused = refused || !isWater(here, c);
			return this;
		}

		@Override
		public Recipe noWater(BlockPos c) {
			refused = refused || isWater(here, c);
			return this;
		}

		@Override
		public Recipe floor(BlockPos c) {
			refused = refused || Double.isNaN(LocalPathfinder.this.floor(c));
			return this;
		}

		@Override
		public Recipe noFloor(BlockPos c) {
			refused = refused || !Double.isNaN(LocalPathfinder.this.floor(c));
			return this;
		}

		@Override
		public Recipe safe(BlockPos c) {
			refused = refused || nearLava(c);
			return this;
		}

		@Override
		public Recipe onto(BlockPos c) {
			refused = refused || !isSupport(here, c.below()) || nearLava(c);
			return this;
		}

		private Doings start() {
			here = there;
			last = null;
			dug = false;
			pos = at.pos;
			floor = at.floor;
			cost = ticks = inPlace = 0;
			breath = Math.max(0, at.air);
			dry = dryThere;
			refused = false;
			via = null;
			return this;
		}

		/** So long where it sets off, its head out of the water or not. */
		private void stay(double t, boolean breathes) {
			ticks += t;
			breath = breathes ? Math.min(air.full(), breath + air.refill() * t) : breath - t;
			inPlace = ticks;
		}

		@Override
		public Recipe through(BlockPos c) {
			via = c;
			return by(c);
		}

		/** (Not by, through or into a cell a step into it just kept failing: whatever moves there, see Avoided.) */
		@Override
		public Recipe by(BlockPos c) {
			refused = refused || avoid.givenUp(c.asLong());
			return this;
		}

		private void did(Doing.Kind kind, BlockPos b, double t) {
			last = new Doing(kind, b, t, last);
		}

		/** Goes there, by {@code how}. */
		private Recipe go(Doing.Kind how, BlockPos to, double toFloor, double t) {
			did(how, how == Doing.Kind.PILLAR ? pos : to, t);
			pos = to;
			floor = toFloor;
			cost += t;
			ticks += t;
			return this;
		}

		/**
		 * If it may be dug, it's dug, and the next is judged by the world that leaves. A step's blocks used to
		 * be judged all by where it stood before the first, and with the water let in by that one, the rest
		 * were refused half way (DW2). The gate (see Guard#ofTheSea): not with the head under water, but to get out of where it's shut in.
		 */
		@Override
		public Recipe dig(BlockPos b) {
			if (refused || passable(b) || here != there && isWater(here, b) && !isWater(there, b)) {
				return this; // (open, or was before this step let the water in)
			}
			BlockState state = here.getBlockState(b);
			int mine = reachOnly || !MoveRules.mayDig(!dry, Guard.ofTheSea(state), digOut) ? -1 : breakTicks(b);
			BlockPos top = mine < 0 ? b : AfterRoute.topFalling(here, b);
			if (mine < 0 || !digOut && !top.equals(b) && here.floodedBefore(b, at.pos)) {
				refused = true; // (or the rest of what comes down would be dug with the head under)
				return this;
			}
			// Sand or gravel overhead falls into the gap, one block after another: each must be dug too.
			double slow = dry ? slower : slower * slowerUnder;
			double t = slow == 1 ? mine : mining(here, b, state, slow), wear = wear(b);
			for (BlockPos c = b.above(); c.getY() <= top.getY(); c = c.above()) {
				int more = mining(here, c, here.getBlockState(c), slow);
				t += more == Integer.MAX_VALUE ? 0 : more;
				wear += wear(c);
			}
			cost += t * mode.digCostFactor + wear + Guard.breakRiskCost(here, b);
			stay(t, at.back == 0 && dry);
			gone(b, top, t);
			return this;
		}

		/** {@code b} is out, and what stood on it up to {@code top}. */
		private void gone(BlockPos b, BlockPos top, double t) {
			did(Doing.Kind.DIG, b, t);
			dug = true;
			here = here.dug(b, top, at.pos);
			dry = !Air.headUnder(here, at.pos);
		}

		@Override
		public Recipe lay(BlockPos b) {
			if (refused || !Placement.allowed(here, b, Placement.Kind.BUILD)) {
				refused = true;
				return this;
			}
			stay(MoveTimes.LAY, at.back == 0 && dry);
			cost += MoveTimes.LAY;
			did(Doing.Kind.LAY, b, MoveTimes.LAY);
			return laid(b);
		}

		private Recipe laid(BlockPos b) {
			cost += Estimates.Moves.BLOCK_USED;
			here = here.with(b, laid);
			return this;
		}

		@Override
		public Recipe awaitWater() {
			if (refused) {
				return this;
			}
			double t = 0;
			if (!wetThere) {
				// Into the cell dug over the head, the head's, the feet's; it moves the tick it's there.
				double toHead = 2 * GameFacts.WATER_FLOWS - 1;
				stay(toHead, true);
				stay(GameFacts.WATER_FLOWS, false);
				t = toHead + GameFacts.WATER_FLOWS;
				cost += t;
			}
			did(Doing.Kind.AWAIT_WATER, pos, t);
			return this;
		}

		/**
		 * The first floor down that column. (Of the whole window down: onto something hard no further than it may
		 * drop, into water as far as it likes.)
		 */
		@Override
		public Recipe onFoot(int dx, int dz) {
			BlockPos p = at.pos, col = p.offset(dx, 0, dz);
			boolean diagonal = dx != 0 && dz != 0;
			if (diagonal && !(columnOpen(p.offset(dx, 0, 0)) && columnOpen(p.offset(0, 0, dz)))) {
				refused = true;
				return this;
			}
			boolean entryClear = columnOpen(col);
			for (int y = (int) Math.floor(floor + GameFacts.JUMP_HEIGHT); y >= origin.getY() - limits.down(); y--) {
				BlockPos c = new BlockPos(col.getX(), y, col.getZ());
				double f = LocalPathfinder.this.floor(c);
				if (!Double.isNaN(f)) {
					double dy = f - floor;
					boolean up = dy > GameFacts.STEP_HEIGHT, down = dy < -GameFacts.STEP_HEIGHT;
					if (dy > GameFacts.JUMP_HEIGHT || down && !entryClear || diagonal && (up || down)
							|| !MoveRules.mayDrop(-dy, isWater(here, c), maxDrop)
							|| up && !headroom(climbsStair(here, c, dx, dz, dy) ? dy : GameFacts.JUMP_HEIGHT)) {
						break;
					}
					return walk(c, f);
				}
				if (y <= p.getY() && !passable(c)) {
					break;
				}
			}
			refused = true;
			return this;
		}

		/**
		 * Room over the head to rise so far where it stands. Going up a stair from its low side is two half steps,
		 * no jump: headroom for standing up a block higher is enough. Anything else is jumped, and a jump arcs
		 * higher than the ledge. (Stairs used to count as a jump too, so under a low ceiling, a cellar staircase
		 * say, it could walk down but never back up.)
		 */
		private boolean headroom(double rises) {
			BlockPos p = at.pos;
			int headTop = (int) Math.floor(floor + rises + GameFacts.PLAYER_HEIGHT - 1e-4);
			for (int y = p.getY() + 1; y <= headTop; y++) {
				if (!passable(new BlockPos(p.getX(), y, p.getZ()))) {
					return false;
				}
			}
			return true;
		}

		/** Room to walk past or in: this cell and the one over it, open (water isn't). */
		private boolean columnOpen(BlockPos pos) {
			return passable(pos) && passable(pos.above());
		}

		@Override
		public Recipe walk(BlockPos to) {
			return refused ? this : walk(to, to.getY());
		}

		private Recipe walk(BlockPos to, double toFloor) {
			int dx = to.getX() - pos.getX(), dz = to.getZ() - pos.getZ();
			double across = across(to), dy = toFloor - floor, t = dx != 0 && dz != 0 ? across * ROOT2 : across;
			if (dy < -GameFacts.STEP_HEIGHT && wetThere) {
				// Starting in water it goes down at swimming speed, not like a fall: charged as a fall, every block
				// down under water was planned 7 ticks short, and deep down the breath ran out before the plan's.
				t += Air.swimTicks(0, -dy, 0);
			} else if (dy <= GameFacts.STEP_HEIGHT || !climbsStair(here, to, dx, dz, dy)) {
				t += MoveTimes.rise(dy, across);
			}
			// Water breaks the fall, so only solid landings pay for damage: what it's loath to, not time.
			cost += MoveRules.landing(-dy, isWater(here, to));
			return go(Doing.Kind.WALK, to, toFloor, t);
		}

		/** A block across on foot, the first half in this cell and the second in the next. Into water that was there before it's all charged as a swim, as the estimate has it. */
		private double across(BlockPos to) {
			if (wetThere || isWater(there, to)) {
				return MoveRules.acrossOnFoot(true, walkCost);
			}
			return here != there && isWater(here, to) ? (walkCost + MoveRules.acrossOnFoot(true, walkCost)) / 2 : walkCost;
		}

		@Override
		public Recipe swim(Stroke s) {
			BlockPos c = s.from(at.pos);
			double f;
			if (!isWater(here, c) || !s.pastCorners(at.pos, swimmable) || Double.isNaN(f = LocalPathfinder.this.floor(c))) {
				refused = true;
				return this;
			}
			return swim(c, f);
		}

		@Override
		public Recipe swimUp(BlockPos to) {
			return refused ? this : swim(to, swimHeight(here, to));
		}

		private Recipe swim(BlockPos to, double toFloor) {
			boolean under = here == there ? wetThere && !dryThere : Air.submerged(here, pos);
			boolean sprint = under && MoveRules.sprintSwims(sprintSwim(), true, Air.submerged(here, to));
			return go(Doing.Kind.SWIM, to, toFloor, Stroke.ticks(to.getX() - pos.getX(), to.getY() - pos.getY(), to.getZ() - pos.getZ(), sprint));
		}

		@Override
		public Recipe fall(BlockPos to) {
			if (refused) {
				return this;
			}
			double toFloor = isWater(here, to) ? swimHeight(here, to) : to.getY(), block = Air.swimTicks(0, 1, 0), t;
			// In water it goes down at swimming speed, not like a fall; and so through what was ice. Into water
			// it's there once it's in, but for a block of it to stand in, down on its bottom.
			boolean ice = Air.melts(there, via != null ? via : to), wet = isWater(there, to);
			if (wetThere) {
				t = Air.swimTicks(0, floor - toFloor, 0);
			} else {
				t = ice ? 1 + (via != null ? block : 0) : MoveTimes.down(wet ? floor - to.getY() - 1 : floor - toFloor);
				t += (wet || ice && via == null) && Air.standsIn(here, to) ? block : 0;
			}
			return go(Doing.Kind.FALL, to, toFloor, t);
		}

		@Override
		public Recipe pillar() {
			// (Not in water, what a dig has let in by now neither.)
			if (refused || isWater(here, pos) || !Placement.allowed(here, pos, Placement.Kind.BUILD)) {
				refused = true;
				return this;
			}
			laid(pos);
			return go(Doing.Kind.PILLAR, pos.above(), pos.getY() + 1, MoveTimes.PILLAR);
		}

		@Override
		public void add() {
			if (!refused && !avoid.givenUp(pos.asLong())) {
				Candidate c = sum();
				out.add(c);
				if (CHECK_ESTIMATE) {
					checkStep(c, via);
				}
			}
			here = there;
		}

		@Override
		public void addDug() {
			refused |= !dug;
			add();
		}

		private Candidate sum() {
			return new Candidate(new PathStep(at.pos, pos, last), floor, cost, ticks, inPlace, breath, here);
		}
	}

	private static final double ROOT2 = Math.sqrt(2);
	private final Doings doings = new Doings();
	private final Predicate<BlockPos> swimmable = c -> passable(c) || isOpenWater(here, c); // (#canBeIn, less what it's steering round)

	/**
	 * What it can do from {@code node}, standing or afloat there: dig, build. What's asked from now on is of
	 * the world there ({@link #here}).
	 */
	private void stance(Node node) {
		at = node;
		here = there = worldAt(node);
		dryThere = !Air.headUnder(there, node.pos);
		BlockPos p = node.pos;
		double cur = node.floor;
		boolean feetWet = isWater(here, p);
		// In a protected chunk it's a ghost: it can pass through, but not dig or build from there.
		// Digging and building assume we stand on a full block (or hold still in water).
		// (On top of a fence it's standing too, half a block up: from there digging may be the only way off.)
		// On the ground of this cell: its bottom, or the top of a low block in it (a path, mud, soul
		// sand: the ground itself, see floorHeight). Only the bottom counted, so on a path at the
		// bottom of a pit it wasn't standing, couldn't dig or build, and had no first step at all.
		BlockState in = here.getBlockState(p);
		boolean empty = BlockTable.empty(in, here, p);
		double ground = empty ? p.getY() : p.getY() + BlockTable.top(in, here, p);
		boolean standing = Math.abs(cur - ground) < ON_GROUND || Math.abs(cur - p.getY()) < ON_GROUND
				|| (!feetWet && BlockTable.top(here.getBlockState(p.below()), here, p.below()) > 1 + 1e-6);
		// A height alone isn't a floor, there must be one under it: sinking through water it passed whole
		// heights, within ON_GROUND of each it was "standing", and bridged out of the water over a
		// drop, against nothing, over and over till it drowned.
		if (standing && empty) {
			BlockState under = here.getBlockState(p.below());
			double top = BlockTable.empty(under, here, p.below()) || climbable(under) ? 0 : BlockTable.top(under, here, p.below());
			standing = top >= 1 - 1e-3 || (!feetWet && top > 1 + 1e-6);
		}
		// Still in the water where it is, it may dig sideways as it always could from there (what
		// it may mine is the hand's gate's to say: see Guard); only building and digging down need the floor.
		wetThere = feetWet;
		slower = Air.digPenalty(here, p, cur);
		mayActThere = !ProtectionZones.isProtected(level, p);
		firmThere = standing;
	}

	/**
	 * The goal's work in place from {@code node} (see PathGoal#toClear), held to every rule a dig on
	 * the way is (see {@link Doings#dig}): allowed, not by lava, with the head out of the water when each block
	 * is mined, and in one breath. Not its own floor: digging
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
		stance(node);
		if (!doings.mayDig()) {
			return;
		}
		BlockPos p = node.pos;
		Doings work = doings.start();
		for (BlockPos b : clear) {
			if (b.equals(p.below()) || b.equals(p) || b.equals(p.above()) || nearLava(b)) {
				return;
			}
			if (passable(b)) {
				// A flower, tall grass: nothing to walking, but in the way of the eye. Gone at a touch.
				BlockState state = here.getBlockState(b);
				if (!Guard.canBreak(here, b, state) || !MoveRules.mayDig(!work.dry, Guard.ofTheSea(state), digOut)) {
					return;
				}
				work.gone(b, b, 0);
			}
			work.dig(b);
			if (work.refused) {
				return;
			}
		}
		// Its breath, as for a step that stays put and mines that (the same rules: see airAfter).
		Candidate done = work.sum();
		if (!work.dug || airAfter(node, done) < 0) {
			return;
		}
		open.add(arrived(node, done.cost() + goal.extraWork(here, p, node.floor), done.step().toBreak()));
	}

	/** It may sprint-swim where fully under water (see GameFacts#SPRINT_SWIM_SPEED): food enough, a mode that sprints. */
	private boolean sprintSwim() {
		return air.sprintBlocks() > 0;
	}

	/**
	 * Is standing in {@code onto} reached by walking up a stair, moving (dx, dz)? The block under
	 * it is a bottom-half stair rising that way: its lower half is a half step, then the top.
	 */
	/** Up onto that by its half steps, no jump: {@code dy} up, going ({@code dx}, {@code dz}) (see Doings#headroom). */
	public static boolean climbsStair(BlockGetter level, BlockPos onto, int dx, int dz, double dy) {
		return dy <= 1 + 1e-3 && stairStep(level, onto, dx, dz);
	}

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

	private boolean inWindow(BlockPos pos) {
		return !pastASide(pos) && pos.getY() - origin.getY() <= limits.up()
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
			if (Air.headUnder(level, c)) {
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
			if (!low(state, level, c)) {
				return Double.NaN;
			}
			base = c.getY() + BlockTable.top(state, level, c);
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

	/** Not in that cell yet, but the water it will swim in is on its way (see {@link #footing}). */
	public static final double WATER_COMING = Double.POSITIVE_INFINITY;

	/**
	 * How high the feet go in cell {@code c}, standing or swimming, as the world is now; NaN: they can't, there's
	 * nothing there to be on or in; {@link #WATER_COMING}: they can't yet. The one place whoever walks a route asks
	 * that of a cell it leads to: a route has the water a dig lets in there at once (see AfterRoute#dug), in the game
	 * it takes 5 ticks a block, and it's on its way by what the route went by (Air#floodsOpen). Asked apart, each
	 * place took the cell for gone, and the route was planned again (RC7, RC8).
	 */
	public static double footing(BlockGetter level, BlockPos c) {
		double floor = floorHeight(level, c);
		if (Double.isNaN(floor) && isOpenWater(level, c)) {
			floor = swimHeight(level, c); // (nowhere to stand up in, but water: swum through all the same)
		}
		return Double.isNaN(floor) && isPassable(level, c) && Air.floodsOpen(level, c) ? WATER_COMING : floor;
	}

	/** Feet height when swimming in water cell {@code c}: at the surface, or fully under. */
	public static double swimHeight(BlockGetter level, BlockPos c) {
		return Air.headUnder(level, c) ? c.getY() : surfaceFeet(level, c);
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
			return c.getY() + (low(in, level, c) ? BlockTable.top(in, level, c) : SWIM_FLOOR);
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

	/** Of a block that isn't empty: stood on with the feet in its own cell, low enough (a slab, a path, a chest) and ground. */
	static boolean low(BlockState state, BlockGetter level, BlockPos pos) {
		return BlockTable.top(state, level, pos) <= 0.9375 + 1e-4 && ground(state);
	}

	/** Water the bot can swim through: no collision, no bubble column or other hazard. */
	public static boolean isOpenWater(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos) || !isWater(level, pos)) {
			return false;
		}
		return openWater(level.getBlockState(pos), level, pos);
	}

	/** {@link #isOpenWater} of water that's loaded, its state in hand. */
	static boolean openWater(BlockState state, BlockGetter level, BlockPos pos) {
		return BlockTable.empty(state, level, pos) && !BlockTable.dangerous(state);
	}

	/** The bot can be in it: open, or water it can swim. The one place a cell is asked that. */
	public static boolean canBeIn(BlockGetter level, BlockPos pos) {
		return isPassable(level, pos) || isOpenWater(level, pos);
	}

	public static boolean isPassable(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		if (!BlockTable.empty(state, level, pos)) {
			return false; // (most often; the one below needn't be read)
		}
		BlockPos below = pos.below();
		return passable(state, level, pos, level.getBlockState(below), below);
	}

	/** {@link #isPassable} of a block that's loaded, its state and that of the one below in hand: for whoever reads them by the column. */
	static boolean passable(BlockState state, BlockGetter level, BlockPos pos, BlockState under, BlockPos below) {
		// Fences and walls are 1.5 blocks tall: the one below sticks half a block up into this cell.
		return BlockTable.empty(state, level, pos) && BlockTable.clean(state) && BlockTable.top(under, level, below) <= 1.0 + 1e-6;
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

	/** Feet height when standing in this cell, or NaN if it can't stand there, as far as this search knows. */
	private double floor(BlockPos c) {
		if (here.changedNear(c, 1, 2)) {
			return floorIn(here, c); // (all the blocks floorHeight reads: what's under it to the head's, on a low block)
		}
		Cells.Section s = cells.at(c);
		int i = Cells.index(c);
		if (s.floor == null) {
			s.floor = new long[Cells.SIZE];
		}
		long stored = s.floor[i];
		if (stored != 0) {
			return Double.longBitsToDouble(stored - 1);
		}
		double floor = floorIn(level, c);
		s.floor[i] = Double.doubleToLongBits(floor) + 1;
		return floor;
	}

	private double floorIn(BlockGetter world, BlockPos c) {
		double floor = floorHeight(world, c);
		return !Double.isNaN(floor) && (nearLava(c) || avoid.closed(c.asLong()) || avoid.closed(c.above().asLong())) ? Double.NaN : floor;
	}

	/** Feet may be in this cell (no collision, no liquid, nothing harmful), as far as this search knows. */
	private boolean passable(BlockPos pos) {
		if (here.changedNear(pos, 1, 0)) {
			return isPassable(here, pos) && !avoid.closed(pos.asLong());
		}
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

	/** Ticks to mine this cell's block with the best tool, or -1 if it may not be. */
	private int breakTicks(BlockPos pos) {
		if (here.changedNear(pos, 0, 0)) {
			return breakTicksIn(here, pos);
		}
		Cells.Section s = cells.at(pos);
		int i = Cells.index(pos);
		if (s.breakTicks == null) {
			s.breakTicks = new int[Cells.SIZE];
		}
		int stored = s.breakTicks[i];
		if (stored == 0) {
			int ticks = breakTicksIn(level, pos);
			stored = ticks < 0 ? Cells.BREAK_NO : ticks + 1;
			s.breakTicks[i] = stored;
		}
		return stored == Cells.BREAK_NO ? -1 : stored - 1;
	}

	private int breakTicksIn(BlockGetter world, BlockPos pos) {
		BlockState state = world.getBlockState(pos);
		// Liquids and other non-solid cells can't be mined out of the way.
		boolean allowed = Worlds.loaded(world, pos)
				&& !BlockTable.empty(state, world, pos)
				&& Guard.canBreak(world, pos, state)
				&& !BlockTable.dangerous(state);
		int ticks = allowed ? mining(world, pos, state, 1) : -1;
		return ticks == Integer.MAX_VALUE ? -1 : ticks;
	}

	/** Ticks to mine a block like this, where digging goes {@code slower} times slower (see BreakTimes#ticks): worked out once a kind. */
	private int mining(BlockGetter world, BlockPos pos, BlockState state, double slower) {
		return mineTimes.computeIfAbsent(slower, k -> new java.util.IdentityHashMap<>()).computeIfAbsent(state, s -> BreakTimes.ticks(inventory, world, pos, s, slower));
	}

	/** By how much slower: standing, afloat (see {@link #stance}), and either with the head under (see {@link #slowerUnder}). */
	private final java.util.Map<Double, java.util.Map<BlockState, Integer>> mineTimes = new java.util.HashMap<>();
	/** How many times slower it digs with its eyes in water (see Digging#under). */
	private final double slowerUnder;

	/** Tool wear of digging this cell (a preference, not time: see {@link BreakTimes#wearCost}). */
	private double wear(BlockPos pos) {
		BlockState state = here.getBlockState(pos);
		return wearCache.computeIfAbsent(state, s -> BreakTimes.wearCost(inventory, s));
	}

	private final java.util.Map<BlockState, Double> wearCache = new java.util.HashMap<>();

	/** Lava within the mode's margin of these feet. */
	private boolean nearLava(BlockPos feet) {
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
