package com.vale.helperbot.path;

import com.vale.helperbot.rules.Budgets;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Objects;

/**
 * Cost maps (see BlockMap) kept from one search to the next, for one bot: the next search that asks
 * the very same question of the very same world goes on with the map the last one left, what it had
 * settled already settled. A map's figures follow from its window, its target and how near the goal
 * holds of it, the moves (mode, sprint-swimming, the drop it may take, whether it may lay blocks), the
 * bag (tools, and their wear), the previous route it favours, and the blocks: kept only while every
 * one of those is the same, so a map taken from here says to the block what a new one would.
 * <p>
 * Standing still it asked the same again and again, a fresh map each time (a soak run: 804 of 1566
 * searches the same window and target as one before, 210 of its 434 seconds of cost map). Only the
 * last few are kept, they're big (a byte to a few dozen per block of the window).
 */
public final class KeptMaps {
	/** All a map's figures follow from, besides the blocks, the bag and the favoured route (see #matches). */
	record Key(BlockPos origin, int x0, int y0, int z0, int x1, int y1, int z1, BlockPos target, boolean horizontalOnly,
			   java.util.List<PathGoal.Place> places, Mode mode, boolean sprintSwim, int maxDrop, boolean canBuild, double favor, double breath, double work, long seen) {
	}

	private record Kept(Key key, Snapshot world, Inventory bag, LongOpenHashSet favored, BlockMap map, long cells) {
	}

	private final ArrayDeque<Kept> kept = new ArrayDeque<>();

	/** A map for this, if one kept was made for the same; it's taken out (a search uses it, then gives it back). */
	synchronized BlockMap take(Key key, Snapshot world, Inventory bag, LongOpenHashSet favored) {
		for (Iterator<Kept> it = kept.iterator(); it.hasNext(); ) {
			Kept k = it.next();
			if (k.key.equals(key) && k.world.sameBlocks(world) && sameBag(k.bag, bag) && Objects.equals(k.favored, favored)) {
				it.remove();
				return k.map;
			}
		}
		return null;
	}

	/** Keeps the map a search used (after it's done with it), dropping the oldest past the budget. */
	synchronized void give(Key key, Snapshot world, Inventory bag, LongOpenHashSet favored, BlockMap map, long cells) {
		kept.addFirst(new Kept(key, world, bag, favored, map, cells));
		long total = 0;
		int n = 0;
		for (Iterator<Kept> it = kept.iterator(); it.hasNext(); ) {
			Kept k = it.next();
			n++;
			total += k.cells;
			if (n > Budgets.Search.KEPT_MAPS || (n > 1 && total > Budgets.Search.KEPT_MAP_CELLS)) {
				it.remove();
			}
		}
	}

	/** Every slot the same: item, count and everything on it (enchantments, wear); and whoever carries it digs as fast (haste run out). */
	private static boolean sameBag(Inventory a, Inventory b) {
		if (!com.vale.helperbot.game.Digging.of(a).equals(com.vale.helperbot.game.Digging.of(b))) {
			return false;
		}
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			if (!ItemStack.matches(a.getItem(i), b.getItem(i))) {
				return false;
			}
		}
		return true;
	}
}
