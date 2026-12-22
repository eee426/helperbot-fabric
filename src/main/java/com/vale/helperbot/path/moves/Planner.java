package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.LocalPathfinder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

import java.util.List;

/**
 * What a {@link Move} may ask of the search it plans for: the world as the search sees it (a copy
 * when it runs in the background), the search window, and the per-search memory of each cell
 * (standable, passable, cost to dig). Implemented by {@link LocalPathfinder}.
 */
public interface Planner {
	BlockGetter world();

	BlockPos origin();

	LocalPathfinder.Limits limits();

	/** Feet may be in this cell (no collision, no liquid, nothing harmful), as far as this search knows. */
	boolean passable(BlockPos pos);

	/** Feet height when standing in this cell, or NaN if it can't stand there. */
	double floor(BlockPos pos);

	/**
	 * A step into this cell took far too long or kept failing a moment ago (see Avoided): for now
	 * nothing digs its way into it either. Walking and swimming keep out of it by {@link #passable}
	 * and {@link #floor}; a cell with a block in it is neither, so the moves that dig ask this.
	 */
	boolean givenUp(BlockPos pos);

	/** Passable, or open water it can swim through. */
	boolean swimmable(BlockPos pos);

	boolean water(BlockPos pos);

	/** A full block to stand on. */
	boolean support(BlockPos pos);

	/** Lava within the mode's margin of these feet. */
	boolean nearLava(BlockPos feet);

	/** May the bot put a block here (rules, protection)? */
	boolean canPlace(BlockPos pos);

	/**
	 * Cost to clear this cell: 0 if already open, negative if it may not be cleared. Cells to mine
	 * are added to {@code breaks}; the real mining time adds up in {@link #dugTicks()}. Asked in the order
	 * they're mined: everything asked after it is of the world with that dug, whatever fell or ran in with
	 * it (see AfterRoute#dug), the next to clear too, until {@link #newStep}.
	 */
	double clearCost(BlockPos pos, List<BlockPos> breaks, double penalty);

	/** Tell it a step from here, one thing after another (see Recipe). Till it's added, what's asked is of the world as far as it's been told. */
	Recipe recipe();

	/** Another step from the same place: nothing dug yet, no mining time (see {@link #clearCost}). */
	void newStep();

	double dugTicks();

	/** Ticks per block walking, at this mode's speed. */
	double walkCost();

	/** Highest drop onto solid ground allowed now (limited by health). */
	int maxDrop();

	/** Open rules and something to build with: bridges and pillars are possible. */
	boolean canBuild();

	/** It may sprint-swim where fully under water (see GameFacts#SPRINT_SWIM_SPEED): food enough, a mode that sprints. */
	boolean sprintSwim();
}
