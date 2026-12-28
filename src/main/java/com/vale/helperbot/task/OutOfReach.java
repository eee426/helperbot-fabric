package com.vale.helperbot.task;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.BuildingBlocks;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.trace.Trace;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * What one order found it can't get to, and whether to go for it again: blocks and places by where they are, mobs and
 * items by which one it is. Every step of the order says here when a trip came to nothing ({@link #tripFailed}), and asks
 * here before it goes for something ({@link #covers}). What comes of it goes by why the trip failed (see MovementController.Why):
 * <ul>
 * <li>no way there: not again this order, till what the finding rested on has changed (see {@link #holds}, {@link #tooFar});</li>
 * <li>short of blocks: not till it has a full stock of them (see BuildingBlocks#stocked): from there on the movement never says so;</li>
 * <li>a mishap on the way: it may go again, {@link Budgets.OutOfReach#TRIES} trips in all.</li>
 * </ul>
 * Whether it's stuck where it stands is another matter: that shows on trips where any place would do (see {@link Stuck}).
 *
 * <p>It keeps no clock: each finding holds until that changes, whether that takes a second or an hour. Being wrong costs
 * little either way (a block skipped, or one more short dive that finds the same), so it needn't be right for ever, and it
 * ends with the order, or when it walks out of a protected area to start over. There's no wiping it to look again when
 * nothing else is left: having gone looking elsewhere, past {@link Budgets.OutOfReach#SEARCHED} it no longer holds anyway.
 */
public final class OutOfReach {
	/** Found out at {@code from}, on a full breath of {@code breath}, for all within {@code patch} blocks of it. */
	private record Finding(BlockPos pos, int patch, int breath, BlockPos from, boolean needsBlocks) {
	}

	private final List<Finding> findings = new ArrayList<>();
	/** Judged by estimate, for that block alone, wherever it stands; with the breath it had. Thousands under a sea: looked up, not gone through. */
	private final Map<BlockPos, Integer> judged = new HashMap<>();
	/** Mobs and items with no way to them: how far off each was then. */
	private final Map<UUID, Double> noWay = new HashMap<>();
	/** Mobs and items it could only get to by building. */
	private final Set<UUID> needBlocks = new HashSet<>();
	/** Trips that had a mishap, by what they were for (a BlockPos or an entity's UUID). */
	private final Map<Object, Integer> mishaps = new HashMap<>();

	// ---- said by whoever found out ----------------------------------------------------------

	/** The trip there just failed (or was stopped by something): the movement says why. */
	void tripFailed(BotPlayer bot, BlockPos to) {
		MovementController.Why why = bot.movement().whyFailed();
		if (why == MovementController.Why.NO_WAY || why == MovementController.Why.SHORT_OF_BLOCKS) {
			found(bot, to, Budgets.OutOfReach.POCKET, why == MovementController.Why.SHORT_OF_BLOCKS);
		} else {
			mishaps.merge(to.immutable(), 1, Integer::sum);
		}
		remember(bot, to, to, why);
	}

	void tripFailed(BotPlayer bot, Entity to) {
		MovementController.Why why = bot.movement().whyFailed();
		if (why == MovementController.Why.NO_WAY) {
			noWay.put(to.getUUID(), (double) bot.distanceTo(to));
		} else if (why == MovementController.Why.SHORT_OF_BLOCKS) {
			needBlocks.add(to.getUUID());
		} else {
			mishaps.merge(to.getUUID(), 1, Integer::sum);
		}
		remember(bot, to, to.blockPosition(), why);
	}

	private static void remember(BotPlayer bot, Object what, BlockPos at, MovementController.Why why) {
		Trace.remember(bot, "order.outOfReach", what, at, why + ": " + bot.movement().failReason());
	}

	/** One search for a way to any of several found none: this one and what's around it. */
	void noWay(BotPlayer bot, BlockPos to) {
		noWay(to, Air.fullBudget(bot), bot.movement().feet());
		Trace.remember(bot, "order.outOfReach", to, to, "the way to all of them found none");
	}

	/** Found out at {@code from}, on a full breath of {@code breath}. */
	public void noWay(BlockPos to, int breath, BlockPos from) {
		findings.add(new Finding(to, Budgets.OutOfReach.POCKET, breath, from, false));
	}

	/** Not this one again, however near it comes: a mob in a pocket under water, an item it stood by three times and couldn't take. */
	void never(BotPlayer bot, Entity what, String why) {
		noWay.put(what.getUUID(), 0.0);
		Trace.remember(bot, "order.outOfReach", what, what.blockPosition(), why);
	}

	/** It got there, and couldn't do it from there (it won't be dug, something it may not dig is in front): this block alone. */
	void refused(BotPlayer bot, BlockPos pos, String why) {
		found(bot, pos, 0, false);
		Trace.remember(bot, "order.outOfReach", pos, pos, why);
	}

	/** An estimate says this block can't be done on a breath of {@code breath}. */
	void judged(BlockPos pos, int breath) {
		judged.merge(pos, breath, Math::max);
	}

	private void found(BotPlayer bot, BlockPos pos, int patch, boolean needsBlocks) {
		findings.add(new Finding(pos, patch, Air.fullBudget(bot), bot.movement().feet(), needsBlocks));
	}

	// ---- asked by whoever would go ------------------------------------------------------------

	/** Not to be gone for, as things are now. */
	boolean covers(BotPlayer bot, BlockPos pos) {
		return covers(pos, Air.fullBudget(bot), bot.blockPosition(), () -> BuildingBlocks.stocked(bot.getInventory()));
	}

	/** On a full breath of {@code breath}, standing {@code here}, with a full stock of blocks or not (only counted if it comes to that). */
	public boolean covers(BlockPos pos, int breath, BlockPos here, BooleanSupplier stocked) {
		Integer estimate = judged.get(pos);
		if (estimate != null && breath <= estimate || tries(pos) >= Budgets.OutOfReach.TRIES) {
			return true;
		}
		for (Finding f : findings) {
			// (More breath than it had then, health back, say: it may do now.)
			if (breath <= f.breath && holds(f, pos, here) && !(f.needsBlocks && stocked.getAsBoolean())) {
				return true;
			}
		}
		return false;
	}

	boolean covers(BotPlayer bot, Entity what) {
		Double then = noWay.get(what.getUUID());
		return then != null && tooFar(bot.distanceTo(what), then) || tries(what.getUUID()) >= Budgets.OutOfReach.TRIES
				|| needBlocks.contains(what.getUUID()) && !BuildingBlocks.stocked(bot.getInventory());
	}

	/** Trips to it that had a mishap: of several, the one with fewer goes first. */
	int tries(Entity what) {
		return tries(what.getUUID());
	}

	private int tries(Object what) {
		return mishaps.getOrDefault(what, 0);
	}

	/** Round where it was found out, seen from round where it stood: from further off it may come at it some way it never saw. */
	private static boolean holds(Finding f, BlockPos pos, BlockPos here) {
		return Math.abs(pos.getX() - f.pos.getX()) <= f.patch && Math.abs(pos.getY() - f.pos.getY()) <= f.patch
				&& Math.abs(pos.getZ() - f.pos.getZ()) <= f.patch
				&& Math.abs(here.getX() - f.from.getX()) <= Budgets.OutOfReach.SEARCHED && Math.abs(here.getZ() - f.from.getZ()) <= Budgets.OutOfReach.SEARCHED;
	}

	/**
	 * What moves gets one more look only once it's as close as never before: at most half as far as when there was no way, and
	 * at least {@link Budgets.OutOfReach#CLOSER} blocks closer (it dug down under the sea bed, or the blaze came down). Each look
	 * that fails sets the bar there, so it gets two or three at most however it moves.
	 */
	private static boolean tooFar(double now, double then) {
		return now > then / 2 || now > then - Budgets.OutOfReach.CLOSER;
	}

	/** Forgets it all: walked out of a protected area, it tries again as if new. */
	public void clear() {
		findings.clear();
		judged.clear();
		noWay.clear();
		needBlocks.clear();
		mishaps.clear();
	}

	int size() {
		return findings.size() + judged.size();
	}
}
