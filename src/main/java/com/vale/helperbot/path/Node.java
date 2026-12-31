package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * One way of reaching a cell (see {@link LocalPathfinder#arrive}). While it waits in the open set a cheaper way there
 * updates it in place (see {@link NodeHeap}); once expanded it is fixed, since later nodes
 * point back to it, and a cheaper way after that makes a new node.
 */
final class Node {
	final BlockPos pos;
	double floor;
	double g;
	double f;
	Node parent;
	PathStep step;
	/** Air budget left on arrival here (see {@link Air}). */
	int air;
	/** No longer than this back up to air from here: the soonest way, or the way it came (see {@link LocalPathfinder#wayBack}). */
	double back;
	/** With the head under: where this dive went under (null if the search set off under water). */
	Node dive;
	/**
	 * How long the head has been under water here, ticks, at the least (see {@link LocalPathfinder#underAfter}); 0 with it
	 * out, or with no limit on the breath.
	 */
	double under;
	/** Real ticks of the step that led here. */
	double ticks;
	/** The next of its cell's (see {@link LocalPathfinder#kept}). */
	Node also;
	/** A better one came along: not gone on from. */
	boolean dropped;
	/** What's left from here is only known to be no less than f says (see {@link LocalPathfinder#heuristic(BlockPos, double, double)}). */
	boolean atLeast;
	/** Position in the open set, or -1 when not in it. */
	int heapIndex = -1;
	/** Building blocks left when it gets here: a route can't lay more than it has. */
	int blocks;
	/** Health landings may still cost it from here on (see Mode#spareHealth): a route can't lose more than it has. */
	int spare;
	/** What this route has changed of the world (see {@link LocalPathfinder.Doings}). */
	Changes changes;
	/** There, with what it went there for done (see {@link LocalPathfinder#arrived}): reaching it is the end. */
	boolean done;
	/** The work in place the goal asked for from here first, checked (see {@link LocalPathfinder#workHere}); null if none. */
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
	void after(Candidate c, AfterRoute world, int blocks, int spare, double back, double under) {
		this.ticks = c.ticks();
		this.blocks = blocks;
		this.spare = spare;
		this.changes = world.changes;
		this.back = back;
		this.dive = back == 0 ? null : parent.back > 0 ? parent.dive : this;
		this.under = under;
	}
}
