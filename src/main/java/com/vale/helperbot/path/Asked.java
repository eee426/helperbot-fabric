package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;

/**
 * What a search was asked: everything whether there's a way follows from. Asked twice the very same, it comes to the
 * same, so a search that found nothing is worth another look only if something is different now (see
 * MovementController#lookedEnough). Left out: the route it favours, which way it likes and not whether there is one, and what the
 * trip has seen (see Seen), which only ever takes ways out away.
 *
 * @param floor  how high it stands in {@code from}
 * @param spare  health landings may cost it (see Mode#spareHealth)
 * @param bag    tools and blocks, a copy (see Digging#copyBag)
 * @param air    under water no two are the same: the breath runs on
 * @param closed cells it was steering round for a while (see Avoided)
 * @param looked all it looked at, if it went through all it could get to and nowhere came to the edge of what it sees (the end
 *               of a bridge, a few blocks left): from anywhere in there it gets nowhere else, whatever changes further off. Null: it
 *               may have been cut short, and all of the copy counts. In the Nether the lava runs somewhere all the time, or a
 *               chunk comes in: with all 64 blocks round to be the same, no two looks ever were
 */
public record Asked(PathGoal goal, Snapshot world, LocalPathfinder.Limits limits, BlockPos from, double floor, Inventory bag, int spare,
					Air.Profile air, Avoided closed, Box looked) {
	/** The cells between these two. */
	public record Box(BlockPos from, BlockPos to) {
	}

	Asked looked(Box all) {
		return new Asked(goal, world, limits, from, floor, bag, spare, air, closed, all);
	}

	/** Not with cells to steer round for a while: they open again, by themselves. */
	public boolean same(Asked now) {
		return goal == now.goal && limits.equals(now.limits) && from.equals(now.from) && floor == now.floor && spare == now.spare && air.equals(now.air)
				&& closed.closed().isEmpty() && now.closed.closed().isEmpty() && KeptMaps.sameBag(bag, now.bag)
				&& (looked == null ? world.sameBlocks(now.world) : world.sameBlocks(now.world, looked.from, looked.to));
	}
}
