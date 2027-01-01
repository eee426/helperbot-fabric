package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * A goal made from another ({@link PathGoal#and}, {@link PathGoal#withReach}...): whatever it doesn't say otherwise is
 * as that one has it. Each such goal used to pass all of it on by hand, and one that left something out (its reach,
 * the work in place) said it had none.
 */
abstract class GoalLike implements PathGoal {
	private final PathGoal goal;

	GoalLike(PathGoal goal) {
		this.goal = goal;
	}

	@Override
	public boolean test(BlockGetter world, BlockPos feet, double floor) {
		return goal.test(world, feet, floor);
	}

	@Override
	public boolean done(BlockGetter world, BlockPos feet, double floor) {
		return goal.done(world, feet, floor);
	}

	@Override
	public List<Clearing> toClear(BlockGetter world, BlockPos feet, double floor) {
		return goal.toClear(world, feet, floor);
	}

	@Override
	public double extraWork(BlockGetter world, BlockPos feet, double floor) {
		return goal.extraWork(world, feet, floor);
	}

	@Override
	public InReach inReach() {
		return goal.inReach();
	}

	@Override
	public double reach() {
		return goal.reach();
	}

	@Override
	public double elsewhere(BlockPos feet) {
		return goal.elsewhere(feet);
	}

	@Override
	public Vec3 measuredFrom() {
		return goal.measuredFrom();
	}

	@Override
	public List<Place> places() {
		return goal.places();
	}
}
