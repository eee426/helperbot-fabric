package com.vale.helperbot.task;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.path.BuildingBlocks;
import com.vale.helperbot.path.Mode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** Walk back to a player. Also the last leg of every gathering task. */
public class ComeTask implements BotTask {

	/**
	 * Within {@link Conduct.Come#ARRIVE_DISTANCE} of the player, saying so to the search (see PathGoal#reach): what's
	 * left is counted to there, not to the player's own block, 3 blocks of running over.
	 */
	private static com.vale.helperbot.path.PathGoal near(BlockPos playerPos) {
		return com.vale.helperbot.path.PathGoal.withReach((w, p, floor) -> p.closerThan(playerPos, Conduct.Come.ARRIVE_DISTANCE), Conduct.Come.ARRIVE_DISTANCE);
	}

	private final ServerPlayer player;
	private final Mode mode;
	private BlockPos lastTarget;
	private int waited;
	/** Why it can't come, as it last told them. */
	private MovementController.Why told;
	private int mishaps;

	public ComeTask(ServerPlayer player, Mode mode) {
		this.player = player;
		this.mode = mode;
	}

	@Override
	public Status tick(BotPlayer bot) {
		return followTick(bot, player, mode, this);
	}

	/**
	 * Shared "walk to player" logic; returns DONE on arrival. Follows the player as they are now,
	 * going by who they are: dying (or logging back in) makes a new player object, and the one the
	 * task was given stays behind where they died, so the bot walked back to that spot. Elsewhere
	 * (offline, another dimension) it stops: coordinates from another dimension mean nothing here.
	 */
	static Status followTick(BotPlayer bot, ServerPlayer asked, Mode mode, ComeTask state) {
		ServerPlayer player = bot.current(asked);
		if (player == null || player.level() != bot.level()) {
			bot.say(asked, "你不在这个维度或已下线，我先停下。");
			return Status.FAILED;
		}
		BlockPos playerPos = player.blockPosition();
		MovementController movement = bot.movement();
		if (bot.distanceTo(player) <= Conduct.Come.ARRIVE_DISTANCE && movement.status() != MovementController.Status.MOVING) {
			return Status.DONE;
		}
		MovementController.Why why = movement.whyFailed();
		if (why == MovementController.Why.MISHAP) {
			if (++state.mishaps >= Budgets.OutOfReach.TRIES) {
				bot.say(player, "回不去：" + movement.failReason());
				return Status.FAILED;
			}
			bot.log("去你那里的路上出了岔子（" + movement.failReason() + "），再走一次");
			state.lastTarget = null;
		} else if (why != null) {
			// No way to them, a mine under the sea, say. It doesn't dive to find out again: it stays where
			// it is, and when they've moved, or dug a way through, or given it blocks, the next look finds that by itself.
			boolean needsBlocks = why == MovementController.Why.SHORT_OF_BLOCKS;
			if (state.told != why) {
				state.told = why;
				bot.say(player, needsBlocks ? "你那里我现在过不去。搭路也许行，可我的方块不够（现有 " + BuildingBlocks.count(bot.getInventory()) + " 个）。给我一些圆石、泥土，或者你过来。"
						: "你那里我过不去。你上来，或者挖一条通路，我就过去。");
			}
			if (++state.waited < Budgets.Steps.RETRY_TICKS && state.lastTarget != null && state.lastTarget.distSqr(playerPos) <= 16
					&& !(needsBlocks && BuildingBlocks.stocked(bot.getInventory()))) {
				return Status.RUNNING;
			}
			state.waited = 0;
			state.lastTarget = null;
		}
		if (state.lastTarget == null || movement.status() == MovementController.Status.IDLE) {
			movement.goTo(near(playerPos), playerPos, mode);
			state.lastTarget = playerPos;
		} else if (state.lastTarget.distSqr(playerPos) > 16) {
			movement.redirect(near(playerPos), playerPos);
			state.lastTarget = playerPos;
		}
		return movement.status() == MovementController.Status.ARRIVED ? Status.DONE : Status.RUNNING;
	}

	@Override
	public void onEnd(BotPlayer bot, Status status) {
		if (status == Status.DONE) {
			bot.say(player, "我到了。");
		}
	}

	@Override
	public String describe() {
		return "回到 " + com.vale.helperbot.game.Players.name(player) + " 身边";
	}
}
