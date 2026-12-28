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
import com.vale.helperbot.knowledge.BlockScanner;
import com.vale.helperbot.knowledge.CraftPlanner;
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
 * bottle): the nearest one in what's loaded, or, with none around, further off (see Expedition). It
 * stands beside it, never in it or on it (lava, powder snow), with it in sight, and uses the
 * container on it the way a player does.
 */
final class ScoopStep {

	private enum Stage {
		FIND, AWAY, GOTO
	}

	private final ServerPlayer requester;
	private final Interactions.Way way;
	private final int count;
	private final Mode mode;
	private final Map<Item, Explorer> explorers;
	/** What this step remembers (see Memory.Scooping). */
	private final Memory.Scooping memory = new Memory.Scooping();
	private Stage stage = Stage.FIND;
	private BlockPos target;
	/** Looking further off, once there's none around. */
	private Expedition away;
	private int awayTicks;
	private int before = -1;
	private String failure;

	ScoopStep(ServerPlayer requester, Interactions.Way way, int count, Mode mode, Map<Item, Explorer> explorers) {
		this.requester = requester;
		this.way = way;
		this.count = count;
		this.mode = mode;
		this.explorers = explorers;
	}

	String failure() {
		return failure;
	}

	Component describe() {
		return Component.literal("装 ").append(CraftPlanner.name(way.result())).append(stage == Stage.AWAY ? "（" + away.describe() + "）" : target != null ? "（去 " + target.toShortString() + "）" : "");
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
			return fail("背包里没有" + CraftPlanner.name(way.input()).getString());
		}
		if (memory.rejected.size() >= Budgets.Scoop.MAX_TRIES) {
			return fail("试了 " + Budgets.Scoop.MAX_TRIES + " 处都装不到" + CraftPlanner.name(way.result()).getString());
		}
		return switch (stage) {
			case FIND -> find(bot);
			case AWAY -> away(bot);
			case GOTO -> approach(bot);
		};
	}

	private boolean usable(ServerLevel level, BlockPos p, BlockState state) {
		return way.at().contains(state.getBlock()) && (state.getFluidState().isEmpty() || state.getFluidState().isSource())
				&& !memory.rejected.contains(p) && !ProtectionZones.isProtected(level, p) && MineSpot.exposed(level, p);
	}

	private BlockPos scan(BotPlayer bot, int chunks) {
		ServerLevel level = bot.level();
		List<BlockPos> found = BlockScanner.find(level, bot.blockPosition(), chunks,
				state -> way.at().contains(state.getBlock()), p -> usable(level, p, level.getBlockState(p)), 1);
		return found.isEmpty() ? null : found.get(0);
	}

	private BotTask.Status find(BotPlayer bot) {
		target = scan(bot, Budgets.Scoop.SCAN_CHUNKS);
		if (target != null) {
			startApproach(bot);
			return BotTask.Status.RUNNING;
		}
		if (away == null) {
			ServerLevel level = bot.level();
			away = new Expedition(requester, level, mode, new Expedition.Quarry(way.result(), "能装" + CraftPlanner.name(way.result()).getString() + "的地方",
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
			target = scan(bot, Budgets.Scoop.SCAN_CHUNKS);
			if (target != null) {
				startApproach(bot);
				return BotTask.Status.RUNNING;
			}
			away.seen(bot, Budgets.Scoop.SCAN_CHUNKS * 16);
		}
		return went(bot, away.tick(bot));
	}

	private BotTask.Status went(BotPlayer bot, Expedition.Result result) {
		switch (result) {
			case LOOK -> stage = Stage.FIND;
			case LOOK_WIDE -> {
				target = scan(bot, Budgets.Explore.WIDE_SCAN_CHUNKS);
				if (target == null) {
					return fail(away.failure());
				}
				startApproach(bot);
			}
			case FAILED -> {
				return fail(away.failure());
			}
			default -> {
			}
		}
		return BotTask.Status.RUNNING;
	}

	/**
	 * Beside it, in reach and in sight, head out of the water; never standing in or on what it's
	 * after (lava, powder snow) or in any lava.
	 */
	private void startApproach(BotPlayer bot) {
		BlockPos t = target;
		Set<Block> at = way.at();
		// In reach as for mining it (vanilla's buckets and bottles reach as far as a hand mines, see
		// Item#getPlayerPOVHitResult): it was half a block short of that, for no reason it said.
		var reach = MineSpot.reachGoal(t, MineSpot.reach(bot), MineSpot.standing(bot).eyeHeight(), true, true, 0);
		bot.movement().goTo(PathGoal.and(reach, (w, p, floor) -> !at.contains(w.getBlockState(p).getBlock()) && !at.contains(w.getBlockState(p.below()).getBlock())
				&& !w.getFluidState(p).is(net.minecraft.tags.FluidTags.LAVA) && !w.getFluidState(p.below()).is(net.minecraft.tags.FluidTags.LAVA)
				&& !com.vale.helperbot.path.Air.headUnder(w, p)), t, mode);
		stage = Stage.GOTO;
	}

	private BotTask.Status approach(BotPlayer bot) {
		MovementController.Status status = bot.movement().status();
		if (status == MovementController.Status.ARRIVED) {
			return fill(bot);
		}
		if ((status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) && Stuck.here(bot)) {
			return fail(Stuck.say(bot.movement().failReason()));
		}
		if (status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) {
			bot.log("去 " + target.toShortString() + " 的路走不通（" + bot.movement().failReason() + "），换一处");
			com.vale.helperbot.trace.Trace.remember(bot, "scooping.rejected", way.input(), target, "no way: " + bot.movement().failReason());
			memory.rejected.add(target);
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
		if (hit == null || !usable(level, hit, level.getBlockState(hit))) {
			bot.log("对不准 " + target.toShortString() + "（被挡住了），换一处");
			com.vale.helperbot.trace.Trace.remember(bot, "scooping.rejected", way.input(), target, "can't aim at it, hit " + hit);
			memory.rejected.add(target);
			stage = Stage.FIND;
			return BotTask.Status.RUNNING;
		}
		int slot = bot.getInventory().findSlotMatchingItem(new ItemStack(way.input()));
		int had = bot.getInventory().countItem(way.result());
		bot.movement().hands().selectSlot(slot);
		Hand.use(bot);
		if (bot.getInventory().countItem(way.result()) <= had) {
			bot.log("在 " + target.toShortString() + " 没装到，换一处");
			com.vale.helperbot.trace.Trace.remember(bot, "scooping.rejected", way.input(), target, "filled nothing");
			memory.rejected.add(target);
		}
		stage = Stage.FIND;
		return BotTask.Status.RUNNING;
	}

	private BotTask.Status fail(String why) {
		failure = why;
		return BotTask.Status.FAILED;
	}
}
