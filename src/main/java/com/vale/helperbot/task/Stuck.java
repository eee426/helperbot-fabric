package com.vale.helperbot.task;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.rules.Budgets;
import net.minecraft.core.BlockPos;

/**
 * Stuck where it stands: asked of the trips on which any place would do (a structure, a place to explore, a far
 * biome, room for a station). Three pools shut in bedrock, one after another, say nothing of the spot it stands on (TF3): what
 * a trip to one certain thing comes to is {@link OutOfReach}'s. A trip that never got going
 * (see MovementController#failedWhereItSetOff) may be the place it was going to, out of reach; three
 * in a row from the same spot, it's the spot. Once was taken for stuck at first (structures only): a
 * structure sealed off failed the whole order. Not checked at all for the rest, it went on to the next
 * place from a flooded pocket it couldn't leave, 410 times in 22 minutes (soak corner-glow24, job 01).
 */
final class Stuck {
	private Stuck() {
	}

	/**
	 * Call once for each trip that ended without getting there (it counts): whether it's stuck where it
	 * stands. Away from the spot of the last one that never got going, the count starts over, however it
	 * got away (an arrival, a chase, a trip that failed far off).
	 */
	static boolean here(BotPlayer bot) {
		// Counted for the order (see Memory.Order): a new order starts from nothing. A step run on its own,
		// outside an order (a test's), has none to count in.
		if (!bot.movement().failedWhereItSetOff() || !(bot.getTask() instanceof AcquireTask order)) {
			return false;
		}
		Memory.Order m = order.memory();
		BlockPos at = bot.blockPosition();
		m.stuckTimes = m.stuckAt != null && at.distManhattan(m.stuckAt) < Budgets.Movement.STUCK_BLOCKS ? m.stuckTimes + 1 : 1;
		m.stuckAt = at;
		return m.stuckTimes >= Budgets.Movement.STUCK_TRIPS;
	}

	/** What it says then, {@code why} the movement's reason. */
	static String say(String why) {
		return "被困在这里了，哪个方向都走不出去（" + why + "）。给我一些能垫路的方块（圆石、泥土、地狱岩、黑石……），或者帮我挖开一条路";
	}
}
