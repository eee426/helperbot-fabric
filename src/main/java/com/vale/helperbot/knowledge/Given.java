package com.vale.helperbot.knowledge;

import net.minecraft.core.BlockPos;
import com.vale.helperbot.path.BreakTimes;
import com.vale.helperbot.path.MineCost;
import com.vale.helperbot.path.Mode;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * What a plan is worked out from, the same for all of it: the world, the bot and its bag, how it moves, and
 * what has already failed this order. Every part of the planner asks here; nothing is worked out here but
 * what getting to a place straight takes, with the digging in. {@link #problems} is the one thing written to: what stood in the way, for the
 * player.
 */
final class Given {
	final Mode mode;
	/** Per block across open ground, the quickest way any move goes (see Moves#acrossOpenGround). */
	final double perBlock;
	final ServerLevel level;
	final Player breaker;
	final Inventory realInventory;
	/** Items whose gathering already failed this task: don't plan to gather them again. */
	final Set<Item> noGather;
	/** Items whose hunting already failed this task: hunting them is out, gathering isn't. */
	final Set<Item> noHunt;
	final Set<Component> problems = new LinkedHashSet<>();

	Given(ServerLevel level, Player breaker, Inventory realInventory, Set<Item> noGather, Set<Item> noHunt, Mode mode) {
		this.mode = mode;
		this.perBlock = com.vale.helperbot.path.moves.Moves.acrossOpenGround(mode);
		this.level = level;
		this.breaker = breaker;
		this.realInventory = realInventory;
		this.noGather = noGather;
		this.noHunt = noHunt;
	}

	/** Getting {@code blocks} across open ground, the quickest way any move goes (walking, as it is). */
	double ticks(double blocks) {
		return blocks * perBlock;
	}

	/** Ticks from where the bot is to something that isn't to be mined itself, with what's in the bag. */
	double wayTo(BlockPos to) {
		return ticks(Math.sqrt(breaker.blockPosition().distSqr(to)))
				+ MineCost.wayIn(level, breaker.getEyePosition(), to, Set.of(), (q, state) -> BreakTimes.ticks(realInventory, level, q, state));
	}
}
