package com.vale.helperbot.path;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.GameFacts;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Comparator;
import java.util.PriorityQueue;

/**
 * From in lava, the quickest way out onto something dry (or into water), as a player swims it: any way through the lava, up as it
 * goes, and out on a shore no higher than the lava's own block. Apart from the planner on purpose: that never goes into lava, nor
 * past it, and from in it had no step to take (every cell round it was too near lava): it sank to the bottom and stayed there
 * (docs/data/nether-bridge-2026-12-24.txt, five of thirty trips). Whoever is in lava asks here, and nobody else (see BotPlayer#leaveLava).
 */
public final class LavaExit {
	/**
	 * What to do now, in the cell {@code from}: go on to {@code to}, more lava, or, with {@code out}, where it gets out.
	 *
	 * @param shore where it will get out
	 * @param ticks about how long all of it takes
	 */
	public record Step(BlockPos from, BlockPos to, boolean out, BlockPos shore, double ticks) {
	}

	/** A block to a body in lava: in the way (or not loaded), not in the way, lava. */
	private static final byte SHUT = 1, OPEN = 2, LAVA = 3;

	private final BlockGetter level;
	private final Long2ByteOpenHashMap cells = new Long2ByteOpenHashMap();

	private LavaExit(BlockGetter level) {
		this.level = level;
	}

	/** The way out from {@code feet}; null: none seen, within {@link Budgets.Search#LAVA_CELLS}. */
	public static Step from(BlockGetter level, BlockPos feet) {
		return new LavaExit(level).look(feet.immutable());
	}

	private record Node(BlockPos pos, double ticks, BlockPos first, boolean out) {
	}

	private Step look(BlockPos start) {
		if (kind(start) != LAVA) {
			// Beside it, a corner of the body in it: to the middle of the cell it's in.
			return Double.isNaN(LocalPathfinder.floorHeight(level, start)) ? null : new Step(start, start, true, start, 0);
		}
		PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::ticks));
		LongOpenHashSet done = new LongOpenHashSet();
		open.add(new Node(start, 0, null, false));
		while (!open.isEmpty() && done.size() < Budgets.Search.LAVA_CELLS) {
			Node at = open.poll();
			if (at.out) {
				return new Step(start, at.first, at.first.equals(at.pos), at.pos, at.ticks);
			}
			if (!done.add(at.pos.asLong())) {
				continue;
			}
			// Up as it goes across, that takes no longer. Never down: it got in from above, or was flowed over.
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					for (int dy = 1; dy >= 0 && (dy > 0 || dx != 0 || dz != 0); dy--) {
						BlockPos to = at.pos.offset(dx, dy, dz);
						boolean lava = kind(to) == LAVA;
						if (lava ? clear(at.pos, to) : (dx != 0 || dz != 0) && climbsOut(at.pos, to)) {
							if (!done.contains(to.asLong())) {
								open.add(new Node(to, at.ticks + ticks(dx, dy, dz), at.first == null ? to : at.first, !lava));
							}
							break;
						}
					}
				}
			}
		}
		return null;
	}

	/** Up and across at once, each at its own speed. */
	private static double ticks(int dx, int dy, int dz) {
		return Math.max(Math.sqrt(dx * dx + dz * dz) / GameFacts.LAVA_SPEED, dy / GameFacts.LAVA_UP_SPEED);
	}

	/** Out of the lava in {@code from} onto {@code to}, beside it: somewhere to stand, or water, no higher than the lava's block. */
	private boolean climbsOut(BlockPos from, BlockPos to) {
		if (kind(to) == OPEN && kind(to.below()) != SHUT && !LocalPathfinder.isWater(level, to)) {
			return false; // over the lava, or nothing (most cells: worth saying first)
		}
		double floor = LocalPathfinder.floorHeight(level, to);
		if (Double.isNaN(floor) || floor > from.getY() + 1 + 1e-3) {
			return false;
		}
		// Up in its own cell first, then across, between what's beside the corner if it goes that way.
		int y = (int) Math.floor(floor + 1e-3);
		return (floor <= from.getY() || fits(from.above())) && fits(new BlockPos(to.getX(), y, from.getZ())) && fits(new BlockPos(from.getX(), y, to.getZ()));
	}

	/** The body, two cells tall, gets from one cell to the next, whichever way it goes there. */
	private boolean clear(BlockPos a, BlockPos b) {
		if (a.getX() == b.getX() && a.getZ() == b.getZ() || a.getY() == b.getY() && (a.getX() == b.getX() || a.getZ() == b.getZ())) {
			return fits(b); // (straight there: nothing between)
		}
		for (BlockPos p : BlockPos.betweenClosed(a, b)) {
			if (!fits(p)) {
				return false;
			}
		}
		return true;
	}

	private boolean fits(BlockPos feet) {
		return kind(feet) != SHUT && kind(feet.above()) != SHUT;
	}

	private byte kind(BlockPos pos) {
		long key = pos.asLong();
		byte k = cells.get(key);
		if (k == 0) {
			if (!Worlds.loaded(level, pos)) {
				k = SHUT;
			} else {
				BlockState s = level.getBlockState(pos);
				k = !BlockTable.empty(s, level, pos) ? SHUT : s.getFluidState().is(FluidTags.LAVA) ? LAVA : OPEN;
			}
			cells.put(key, k);
		}
		return k;
	}
}
