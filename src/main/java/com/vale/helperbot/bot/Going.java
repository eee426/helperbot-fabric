package com.vale.helperbot.bot;

import com.vale.helperbot.guard.ZoneExit;
import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.path.PathJob;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

import java.util.List;

/**
 * All the movement is at: where to and how, the way in hand, and the looking for one. Whoever takes the body for something more
 * urgent (see MovementController#borrow) puts it by whole and gives it back whole, so the task never sees it was taken; what's new
 * of a movement's state goes in here, and is put by with the rest. (Each used to keep a list of its own of what to put by, and
 * what one left out was started again from nothing every time: WB4, WB5.) What the body is doing this moment, half way
 * through a step, isn't put by: it starts the step again.
 */
final class Going {
	MovementController.Status status = MovementController.Status.IDLE;
	/** Why the last trip failed. */
	String failReason = "";
	PathGoal goal;
	BlockPos target;
	Mode mode;
	/** The target's height is unknown (see MovementController#goTo). */
	boolean horizontalOnly;
	/** See {@link MovementController#goTo}: it knows the place, and sees all the way there. */
	boolean locked;
	/** See {@link MovementController#follow}. */
	boolean tracking;
	/** What it will do on arrival, in ticks (see MovementController#workAtGoal). */
	double goalWork;
	/** Set while getting out of a protected area is the whole point (see MovementController#leaveZone). */
	ZoneExit leaving;
	/** This way's counts and memories: a new goal, a new one. */
	Memory.Trip trip = new Memory.Trip();
	/** Up for a breath: the way ignores the air, any way up will do (see MovementController#headForAir). */
	boolean forAir;
	/**
	 * Then, with no air as near as a breath is good for: how long it lives (see Air#life), and the way up is looked for as far as
	 * that. Hurt, a breath is good for less, and 45 blocks down in open sea there was "no way up" (W78). 0: a breath will do.
	 */
	double life;

	// ---- the way in hand

	/** Null: none yet. */
	Route route;
	/** What the plan left to mine from where it arrived (see MovementController#work). */
	List<BlockPos> work;
	boolean replanRequested;
	/** No way but perhaps by building, with too few blocks for it (see MovementController#wantsBlocks). */
	boolean wantsBlocks;
	/**
	 * What's left to walk of the most recent route towards the current goal: favoured when planning again. (What it had walked was
	 * too: back was always half price, and from a stretch's end it turned round, over and over, PP2.)
	 */
	final LongOpenHashSet toWalk = new LongOpenHashSet();

	// ---- looking for one (see RouteSearch)

	/** The search running in the background, if any. */
	PathJob search;
	/** Where it set off from, at what height, and on what breath. */
	BlockPos searchFrom;
	double searchFloor;
	int searchBreath;
	int searchedAt;
	/** Search windows in use (see LocalPathfinder#levels), and which of them it is. */
	LocalPathfinder.Limits[] levels = LocalPathfinder.LEVELS;
	int searchLevel;
	/** It's a whole search (see RouteSearch#startLocked), this far past the bot and the target to the sides. */
	boolean lockedSearch;
	int lockedMargin;
	/** It's through a protected area (see RouteSearch#startZoneSearch). */
	boolean zoneSearch;
	/** It's for the way back onto the route in hand: where it can be gone on with (see Route#joins). Null: it isn't. */
	java.util.Map<BlockPos, Integer> joins;
	/** How many nodes the last whole search took, both times if it looked twice (their most: Memory.Trip#lockNodes). */
	int searchedNodes;
	/** The next stretch, planned while walking the current one. */
	PathJob lookahead;
	/** A search asked from a place, if one is out: the movement waits on it, as on any (see RouteSearch.Question). */
	RouteSearch.Question question;
	/** Set while it's yet to know if there's a way to these (see MovementController#findWay); then where the way comes out, and the world as it leaves it there. */
	List<BlockPos> wayTargets;
	BlockPos wayEnd;
	BlockGetter wayWorld;
	/** The search that digs has had its say (see RouteSearch#endWay). */
	boolean wayDug;
	/** It was a whole search that sent it waiting for blocks, not one of the small windows (see MovementController#noBlocksAround). */
	boolean wholeForBlocks;
	/** The last search that found nothing turned steps down for want of air (see MovementController#onNoPath). */
	boolean noPathForAir;
	/** The planner found nowhere to go on the air left: the breathing layer should take over. */
	boolean airRequested;

	Going(Mode mode) {
		this.mode = mode;
	}

	/** Going nowhere, what the last trip came to still there to be asked. */
	Going stopped() {
		Going none = new Going(mode);
		none.failReason = failReason;
		none.searchedNodes = searchedNodes;
		none.wayEnd = wayEnd;
		none.wayWorld = wayWorld;
		none.wayDug = wayDug;
		return none;
	}
}
