package com.vale.helperbot.path;

import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.rules.Budgets;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * What mining a block takes, before any way there is planned: will it be mined at all and in how long ({@link #work}), and what has to
 * be dug to get to it, or to anything else worth going for ({@link #wayIn}, {@link #way}). The one reckoning for the planner, choosing what to get where, and for the tasks that then
 * go and do it: with two, one plans what the other won't do. Where it could stand to mine it is {@link MineSpot}'s; what the way really
 * is, the search's.
 */
public final class MineCost {
	/** Ticks a block takes to dig, with what will be used for it; MAX_VALUE or more: it can't be. */
	@FunctionalInterface
	public interface Dig {
		double ticks(BlockPos pos, BlockState state);
	}

	private final ServerLevel level;
	private final double reach, eyeHeight;
	private final Air.Profile air;
	private final Escape escape;

	/** For {@code who}, with that breath, and the way up to air from wherever it would be. */
	public MineCost(ServerLevel level, Player who, Air.Profile air, Escape escape) {
		this.level = level;
		this.reach = MineSpot.reach(who);
		this.eyeHeight = MineSpot.standing(who).eyeHeight();
		this.air = air;
		this.escape = escape;
	}

	/**
	 * Ticks to mine {@code blocks} like the one at {@code p} from the best spot round it, {@code dig} ticks each standing; NaN: it won't,
	 * or can't. On dry land that's the digging alone; afloat it goes slower; and with the head under, which only what the sea alone has is
	 * worth (see Guard#ofTheSea), dives and breaths come with it, each block within one (see Air#divesToMine).
	 */
	public double work(BlockPos p, double dig, int blocks) {
		Vec3 center = Vec3.atCenterOf(p);
		boolean sea = Guard.ofTheSea(level.getBlockState(p)), mustSee = MineSpot.exposed(level, p), anySpot = false;
		double best = Double.NaN;
		int r = (int) Math.ceil(reach);
		for (int dy = -r - 1; dy <= r; dy++) {
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					BlockPos q = p.offset(dx, dy, dz);
					if (!MineSpot.isSpot(level, q, p, center, reach, eyeHeight, mustSee)) {
						continue;
					}
					boolean headOut = Air.breathable(level, q);
					anySpot |= headOut || MineSpot.stillWater(level, q);
					if (!headOut && !sea) {
						continue;
					}
					double slower = Air.digPenalty(level, q);
					if (headOut && slower == 1) {
						return blocks * dig;
					}
					double takes = headOut ? blocks * Air.workUnderWater(dig, slower) : Air.divesToMine(air, blocks, dig, slower, escape.ticks(q));
					if (!Double.isInfinite(takes) && !(takes >= best)) { // (infinite: not on one breath)
						best = takes;
					}
				}
			}
		}
		// Nowhere to be by it yet: buried, and digging a way there makes somewhere. Not with water beside it, which would flood that.
		return anySpot || MineSpot.nearWater(level, p) ? best : blocks * dig;
	}

	/**
	 * Ticks to get to {@code to}, for {@code who} with what's in the bag: as far as it is in a straight line, and the digging on the way
	 * (see {@link #wayIn}). What a task weighs its sources by, blocks, items lying about and mobs alike: with two reckonings, what's
	 * reckoned dearer would lose to what's further off (HU8).
	 */
	public static double way(ServerLevel level, Player who, BlockPos to, Set<Block> free) {
		return Mode.DEFAULT.ticks(who.position().distanceTo(Vec3.atBottomCenterOf(to)))
				+ wayIn(level, who.getEyePosition(), to, free, (c, state) -> BreakTimes.ticks(who.getInventory(), level, c, state));
	}

	/**
	 * Ticks of digging to get to {@code to}, on top of the walk: all that's in the way in a straight line {@code from} there, or, where
	 * there's a surface, down to it from that (a tick's step down with each), whichever is less. {@code free}: blocks that don't count,
	 * other sources, say, that will be mined anyway.
	 *
	 * <p>Asked of everything alike, next to open ground or buried: a way round through the open isn't known of here, and were it taken to
	 * be there wherever there's room beside a block, one ore would cost a walk and its neighbour in the same vein four times that.
	 * What can't be dug counts for nothing: whether there's a way past is the search's to say.
	 */
	public static double wayIn(ServerLevel level, Vec3 from, BlockPos to, Set<Block> free, Dig dig) {
		double straight = 0;
		Vec3 line = Vec3.atCenterOf(to).subtract(from);
		double length = line.length();
		Set<BlockPos> dug = new HashSet<>();
		for (double d = 0; d < length && dug.size() < Budgets.Mining.MAX_TUNNEL; d += 0.5) {
			BlockPos c = BlockPos.containing(from.add(line.scale(d / length)));
			if (!c.equals(to) && inTheWay(level, c, free) && dug.add(c)) {
				straight += digging(level, c, dig);
			}
		}
		if (straight == 0 || Worlds.hasCeiling(level)) {
			return straight;
		}
		double down = 0;
		int surface = Worlds.surfaceY(level, to.getX(), to.getZ()), blocks = 0;
		BlockPos.MutableBlockPos c = to.mutable();
		for (int y = to.getY() + 1; y < surface && down < straight && blocks < Budgets.Mining.MAX_TUNNEL; y++) {
			if (inTheWay(level, c.setY(y), free)) {
				blocks++;
				down += digging(level, c, dig) + Mode.DEFAULT.ticks(1);
			}
		}
		return Math.min(straight, down);
	}

	private static boolean inTheWay(ServerLevel level, BlockPos c, Set<Block> free) {
		BlockState state = level.getBlockState(c);
		return !BlockTable.empty(state, level, c) && !free.contains(state.getBlock());
	}

	private static double digging(ServerLevel level, BlockPos c, Dig dig) {
		BlockState state = level.getBlockState(c);
		double ticks = Guard.canBreak(level, c, state) ? dig.ticks(c, state) : 0;
		return ticks >= Integer.MAX_VALUE ? 0 : ticks;
	}
}
