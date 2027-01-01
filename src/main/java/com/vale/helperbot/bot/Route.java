package com.vale.helperbot.bot;

import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Doing;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The way in hand: what the planner found (see LocalPathfinder.Result, that says what each list is), what it was planned for,
 * and how far along it the bot is. A new plan makes a new one; only where it's at, and the goal once settled on one of
 * several (see MovementController#settle), change in it.
 */
final class Route {
	final List<PathStep> steps;
	final List<Double> ticks;
	final List<Integer> air;
	final List<Integer> hurt;
	final List<LocalPathfinder.Expect> expect;
	/** Left to mine from its end for the goal to hold, in that order; null: nothing. */
	final List<BlockPos> work;
	/** It gets to {@link #goal}; if not, it's a stretch of the way. */
	final boolean reachesGoal;
	/** It's a search through a protected area's: what it should be, not something to second-guess. */
	final boolean zone;
	/** Ticks all of it takes, as planned, the way back onto it included. */
	final double planned;
	/** Where it sets off from: with no step to it, where it ends as well. */
	private final BlockPos from;
	/** The goal it was planned for (a new one keeps the old route to go on with till a new one comes: see MovementController#retarget). */
	PathGoal goal;
	/** The step it's on. */
	int index;

	Route(LocalPathfinder.Result found, BlockPos from, PathGoal goal, boolean zone) {
		this(found.steps(), found.ticks(), found.air(), found.hurt(), found.expect(), found.work(), found.reachesGoal(), from, goal, zone,
				found.ticks().stream().mapToDouble(Double::doubleValue).sum());
	}

	private Route(List<PathStep> steps, List<Double> ticks, List<Integer> air, List<Integer> hurt, List<LocalPathfinder.Expect> expect,
				  List<BlockPos> work, boolean reachesGoal, BlockPos from, PathGoal goal, boolean zone, double planned) {
		this.steps = steps;
		this.ticks = ticks;
		this.air = air;
		this.hurt = hurt;
		this.expect = expect;
		this.work = work;
		this.reachesGoal = reachesGoal;
		this.from = from;
		this.goal = goal;
		this.zone = zone;
		this.planned = planned;
	}

	/** Every step of it done. */
	boolean over() {
		return index >= steps.size();
	}

	/** The step it's on; null: {@link #over}. */
	PathStep step() {
		return over() ? null : steps.get(index);
	}

	BlockPos end() {
		return steps.isEmpty() ? from : steps.get(steps.size() - 1).to();
	}

	/** Where it should be standing now, between two steps. */
	BlockPos at() {
		return over() ? end() : step().from();
	}

	/** Ticks from the start of step {@code from} to the start of step {@code to}. */
	double ticks(int from, int to) {
		double t = 0;
		for (int i = from; i < to; i++) {
			t += ticks.get(i);
		}
		return t;
	}

	/** What's left of it takes so much health, landing. */
	int hurtAhead() {
		int all = 0;
		for (int i = index; i < hurt.size(); i++) {
			all += hurt.get(i);
		}
		return all;
	}

	/**
	 * Off it, where it can be gone on with: each cell a step still to come sets off from, and that step (the end's comes after the
	 * last). No further than the next step that has something to dig, lay or wait for yet: those after it count on that. Of a
	 * cell passed twice, the later.
	 */
	Map<BlockPos, Integer> joins(BlockGetter world) {
		Map<BlockPos, Integer> at = new LinkedHashMap<>();
		for (int i = index; i < steps.size(); i++) {
			PathStep step = steps.get(i);
			at.put(step.from(), i);
			if (!onlyGoing(world, step)) {
				return at;
			}
		}
		at.put(end(), steps.size());
		return at;
	}

	/** Nothing to do in it but go there: what it digs is out, what it lays is there. */
	private static boolean onlyGoing(BlockGetter world, PathStep step) {
		for (Doing d : step.doings()) {
			boolean done = switch (d.kind()) {
				case DIG -> Foothold.canBeIn(world, d.at());
				case LAY, PILLAR -> !BlockTable.empty(world.getBlockState(d.at()), world, d.at());
				case WALK, SWIM, FALL -> true;
				case AWAIT_WATER, BREATHE -> false;
			};
			if (!done) {
				return false;
			}
		}
		return true;
	}

	/** The way back onto it, then on along it from step {@code from}. */
	Route after(LocalPathfinder.Result back, int from) {
		return new Route(joined(back.steps(), steps, from), joined(back.ticks(), ticks, from), joined(back.air(), air, from), joined(back.hurt(), hurt, from),
				joined(back.expect(), expect, from), work, reachesGoal, this.from, goal, zone,
				planned + back.ticks().stream().mapToDouble(Double::doubleValue).sum());
	}

	private static <T> List<T> joined(List<T> first, List<T> then, int from) {
		List<T> all = new ArrayList<>(first);
		all.addAll(then.subList(from, then.size()));
		return all;
	}
}
