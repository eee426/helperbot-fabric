package com.vale.helperbot.task;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.game.Rays;
import com.vale.helperbot.game.Hand;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.game.BiomeHints;
import com.vale.helperbot.game.Interactions;
import com.vale.helperbot.path.MineSpot;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fills {@code count} containers at what they're used on (a lava source, powder snow, water for a
 * bottle): the one of those around that it gets to soonest (see WhichOne#soonest), or, with none around, further off (see Expedition). It
 * stands beside it, never in it or on it (lava, powder snow), with it in sight, and uses the
 * container on it the way a player does.
 */
final class ScoopStep {

	private enum Stage {
		FIND, AWAY, SOONEST, GOTO
	}

	private final ServerPlayer requester;
	private final Interactions.Way way;
	private final int count;
	private final Mode mode;
	private final Map<Item, Explorer> explorers;
	/** The order's: what it can't get to. */
	private final OutOfReach unreachable;
	private final WhichOne which;
	/** What this step remembers (see Memory.Scooping). */
	private final Memory.Scooping memory = new Memory.Scooping();
	private Stage stage = Stage.FIND;
	private BlockPos target;
	/** Those it's looking for a way to, or has looked for one (see goToSoonest). */
	private WhichOne.WayTo<WhichOne.Source<BlockPos>> soonest;
	/** Looking further off, once there's none around. */
	private Expedition away;
	private int awayTicks;
	private int before = -1;
	private String failure;

	ScoopStep(ServerPlayer requester, Interactions.Way way, int count, Mode mode, Map<Item, Explorer> explorers, OutOfReach unreachable) {
		this.requester = requester;
		this.way = way;
		this.count = count;
		this.mode = mode;
		this.explorers = explorers;
		this.unreachable = unreachable;
		this.which = new WhichOne(unreachable);
	}

	String failure() {
		return failure;
	}

	Component describe() {
		return Component.literal("装 ").append(way.result().getName()).append(stage == Stage.AWAY ? "（" + away.describe() + "）" : target != null ? "（去 " + target.toShortString() + "）" : "");
	}

	BotTask.Status tick(BotPlayer bot) {
		int have = bot.getInventory().countItem(way.result());
		if (before < 0) {
			before = have;
		}
		if (have - before >= count) {
			bot.movement().stop();
			return BotTask.Status.DONE;
		}
		if (bot.getInventory().findSlotMatchingItem(new ItemStack(way.input())) < 0) {
			return fail("背包里没有" + way.input().getName().getString());
		}
		if (memory.inVain >= Budgets.Scoop.MAX_TRIES) {
			return fail("试了 " + Budgets.Scoop.MAX_TRIES + " 次都装不到" + way.result().getName().getString());
		}
		return switch (stage) {
			case FIND -> find(bot);
			case AWAY -> away(bot);
			case SOONEST -> soonest(bot);
			case GOTO -> approach(bot);
		};
	}

	private boolean usable(ServerLevel level, BlockPos p, BlockState state) {
		return way.at().contains(state.getBlock()) && (state.getFluidState().isEmpty() || state.getFluidState().isSource())
				&& !memory.rejected.contains(p) && !ProtectionZones.isProtected(level, p) && MineSpot.exposed(level, p);
	}

	private List<BlockPos> scan(BotPlayer bot, int chunks) {
		ServerLevel level = bot.level();
		return which.blocks(bot, chunks, state -> way.at().contains(state.getBlock()), p -> usable(level, p, level.getBlockState(p)), Budgets.Steps.SOONEST_OF);
	}

	private BotTask.Status find(BotPlayer bot) {
		List<BlockPos> around = scan(bot, Budgets.Scoop.SCAN_CHUNKS);
		if (!around.isEmpty()) {
			return goToSoonest(bot, around);
		}
		if (away == null) {
			ServerLevel level = bot.level();
			away = new Expedition(requester, level, mode, new Expedition.Quarry(way.result(), "能装" + way.result().getName().getString() + "的地方",
					new HashMap<>(BiomeHints.perChunk(level, way.at())), BiomeHints.layerFor(level, way.at()), !water(), Budgets.Scoop.SCAN_CHUNKS * 16), explorers);
		}
		stage = Stage.AWAY;
		awayTicks = 0;
		return went(bot, away.further(bot, count, true, false));
	}

	/** What it's used on is water (a bucket or a bottle of it): the sea is where to go, not what to keep out of. */
	private boolean water() {
		return way.at().stream().allMatch(b -> b.defaultBlockState().getFluidState().is(net.minecraft.tags.FluidTags.WATER));
	}

	private BotTask.Status away(BotPlayer bot) {
		if (++awayTicks % Budgets.Scoop.TRAVEL_SCAN_INTERVAL == 0 && away.going()) {
			List<BlockPos> around = scan(bot, Budgets.Scoop.SCAN_CHUNKS);
			if (!around.isEmpty()) {
				return goToSoonest(bot, around);
			}
			away.seen(bot, Budgets.Scoop.SCAN_CHUNKS * 16);
		}
		return went(bot, away.tick(bot));
	}

	private BotTask.Status went(BotPlayer bot, Expedition.Result result) {
		switch (result) {
			case LOOK -> stage = Stage.FIND;
			case LOOK_WIDE -> {
				List<BlockPos> wide = scan(bot, Budgets.Explore.WIDE_SCAN_CHUNKS);
				return wide.isEmpty() ? fail(away.failure()) : goToSoonest(bot, wide);
			}
			case FAILED -> {
				return fail(away.failure());
			}
			default -> {
			}
		}
		return BotTask.Status.RUNNING;
	}

	/** Off to the one of those it gets to soonest (see WhichOne#soonest): filling takes the same at each, so the way there decides. */
	private BotTask.Status goToSoonest(BotPlayer bot, List<BlockPos> around) {
		com.vale.helperbot.trace.Trace.event(bot, "scoop.soonest", "item", way.result(), "targets", around);
		target = null;
		soonest = WhichOne.soonest(bot, around, p -> spot(bot, p), p -> p, p -> 0, List.of(), 1, mode);
		stage = Stage.SOONEST;
		return BotTask.Status.RUNNING;
	}

	private BotTask.Status soonest(BotPlayer bot) {
		if (bot.movement().findingWay()) {
			return BotTask.Status.RUNNING;
		}
		ServerLevel level = bot.level();
		WhichOne.Source<BlockPos> reached = soonest.reached(s -> usable(level, s.one(), level.getBlockState(s.one())));
		com.vale.helperbot.trace.Trace.event(bot, "scoop.soonest.end", "end", bot.movement().wayEnd(), "chosen", reached == null ? null : reached.one());
		if (reached != null) {
			target = reached.one();
			soonest.settle(reached);
			stage = Stage.GOTO;
			return approach(bot); // (within reach as it stood, it's there already)
		}
		if (soonest.reached(s -> true) == null) { // (else the one it gets to is gone meanwhile)
			bot.log("这 " + which.noWayTo(bot, soonest) + " 处能装" + way.result().getName().getString() + "的都到不了（" + bot.movement().failReason() + "）");
			memory.inVain++;
		}
		bot.movement().stop();
		stage = Stage.FIND;
		return BotTask.Status.RUNNING;
	}

	/**
	 * Where {@code t} can be filled at from: beside it, in reach and in sight, head out of the water; never standing in or on what it's
	 * after (lava, powder snow) or in any lava.
	 */
	private PathGoal spot(BotPlayer bot, BlockPos t) {
		Set<Block> at = way.at();
		// In reach as for mining it (vanilla's buckets and bottles reach as far as a hand mines, see
		// Item#getPlayerPOVHitResult).
		var reach = MineSpot.reachGoal(t, MineSpot.reach(bot), MineSpot.standing(bot).eyeHeight(), true, true, 0);
		return PathGoal.and(reach, (w, p, floor) -> !at.contains(w.getBlockState(p).getBlock()) && !at.contains(w.getBlockState(p.below()).getBlock())
				&& !w.getFluidState(p).is(net.minecraft.tags.FluidTags.LAVA) && !w.getFluidState(p.below()).is(net.minecraft.tags.FluidTags.LAVA)
				&& !com.vale.helperbot.path.Air.headUnder(w, p));
	}

	private BotTask.Status approach(BotPlayer bot) {
		MovementController.Status status = bot.movement().status();
		if (status == MovementController.Status.ARRIVED) {
			return fill(bot);
		}
		if (status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) {
			bot.log("去 " + target.toShortString() + " 的路走不通（" + bot.movement().failReason() + "），换一处");
			unreachable.tripFailed(bot, target);
			memory.inVain++;
			stage = Stage.FIND;
		}
		return BotTask.Status.RUNNING;
	}

	private BotTask.Status fill(BotPlayer bot) {
		ServerLevel level = bot.level();
		bot.movement().stop();
		Vec3 aim = Vec3.atCenterOf(target);
		bot.movement().hands().lookAt(aim);
		Vec3 eye = bot.getEyePosition();
		Vec3 end = eye.add(aim.subtract(eye).normalize().scale(bot.blockInteractionRange()));
		BlockPos hit = Rays.firstBlockOrSource(level, eye, end, bot);
		// Any one of them the container would hit will do (the one next to it, say).
		if (hit == null || unreachable.covers(bot, hit) || !usable(level, hit, level.getBlockState(hit))) {
			bot.log("对不准 " + target.toShortString() + "（被挡住了），换一处");
			reject(bot, "can't aim at it, hit " + hit);
			return BotTask.Status.RUNNING;
		}
		int slot = bot.getInventory().findSlotMatchingItem(new ItemStack(way.input()));
		int had = bot.getInventory().countItem(way.result());
		bot.movement().hands().selectSlot(slot);
		Hand.use(bot);
		if (bot.getInventory().countItem(way.result()) <= had) {
			bot.log("在 " + target.toShortString() + " 没装到，换一处");
			reject(bot, "filled nothing");
		}
		stage = Stage.FIND;
		return BotTask.Status.RUNNING;
	}

	/** It got there and it's no good: another. */
	private void reject(BotPlayer bot, String why) {
		com.vale.helperbot.trace.Trace.remember(bot, "scooping.rejected", way.input(), target, why);
		memory.rejected.add(target);
		memory.inVain++;
		stage = Stage.FIND;
	}

	private BotTask.Status fail(String why) {
		failure = why;
		return BotTask.Status.FAILED;
	}
}
