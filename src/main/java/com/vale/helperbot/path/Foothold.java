package com.vale.helperbot.path;

import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Can the bot be in this cell, and how high are its feet there: the one place that says, for the search, the
 * estimates, the way up to air and the body alike. Asked of any world, the real one, a copy, or one a route has
 * changed (see AfterRoute), as it is there and then; it remembers nothing.
 *
 * <p>Only what answers that goes in here, however many ask it. What a kind of block is, wherever it stands, is
 * {@link BlockTable}'s (is it water, is it empty); whether the chunk's there and how high the land is, {@link Worlds}';
 * what may be dug, {@link Guard}'s; breath, {@link Air}'s; how a step goes from one cell to the next, MoveRules'. What a search knows besides (cells it steers round, lava
 * near by) it adds itself (see LocalPathfinder#floor, #passable).
 */
public final class Foothold {
	private Foothold() {
	}

	/** Within this above a floor it is on it: the one measure, for the body (see Body#isGrounded) and the search alike. */
	public static final double ON_GROUND = 0.03;
	/** Feet height above the cell bottom when floating at a water surface. */
	private static final double SWIM_FLOOR = 0.1;
	/** Not in that cell yet, but the water it will swim in is on its way (see {@link #footing}). */
	public static final double WATER_COMING = Double.POSITIVE_INFINITY;

	/**
	 * Height the feet rest at when standing with feet in cell {@code c}, or NaN if the bot
	 * can't stand there (no ground, no headroom, liquid, hazard, or a block it must not step on).
	 * BlockMap#floorIn has a short form of it, of the blocks the cost map has read already: change both.
	 */
	public static double floorHeight(BlockGetter level, BlockPos c) {
		if (!Worlds.loaded(level, c)) {
			return Double.NaN;
		}
		BlockState state = level.getBlockState(c);
		boolean empty = BlockTable.empty(state, level, c);
		double base;
		if (empty && BlockTable.water(level, c)) {
			if (BlockTable.dangerous(state)) {
				return Double.NaN;
			}
			if (Air.headUnder(level, c)) {
				// Fully under water. How deep it may go is up to its air (see Air), not a fixed limit.
				return isOpenWater(level, c.above()) ? c.getY() : Double.NaN;
			}
			// Head out of the water: on the bottom of water a block deep, or swimming at the surface.
			base = surfaceFeet(level, c);
		} else if (empty) {
			double under = BlockTable.top(level.getBlockState(c.below()), level, c.below());
			if (under > 1 + 1e-6 && BlockTable.clean(state)) {
				// On top of a fence or a wall, half a block up in this cell: where it is if it dropped
				// onto one, the props of a mineshaft say. Not standable, it was stuck there for good,
				// with no first step to take. (Only got to from above: it's higher than a jump.)
				base = c.getY() + under - 1;
			} else if (!isPassable(level, c) || !isSupport(level, c.below())) {
				return Double.NaN;
			} else {
				base = c.getY();
			}
		} else {
			// A low block in the feet cell (slab, path, snow layer, carpet) is the ground itself.
			if (!low(state, level, c)) {
				return Double.NaN;
			}
			base = c.getY() + BlockTable.top(state, level, c);
		}
		// Headroom: air, or water it can be in (feet in an air pocket under water, say: a block just
		// dug out before the water flows in, where its drop lies). Breath is the air rules' business
		// (see Air), not whether it fits.
		int headTop = (int) Math.floor(base + GameFacts.PLAYER_HEIGHT - 1e-4);
		for (int y = c.getY() + 1; y <= headTop; y++) {
			BlockPos h = new BlockPos(c.getX(), y, c.getZ());
			if (!isPassable(level, h) && !isOpenWater(level, h)) {
				return Double.NaN;
			}
		}
		return base;
	}

	/**
	 * How high the feet go in cell {@code c}, standing or swimming, as the world is now; NaN: they can't, there's
	 * nothing there to be on or in; {@link #WATER_COMING}: they can't yet. The one place whoever walks a route asks
	 * that of a cell it leads to: a route has the water a dig lets in there at once (see AfterRoute#dug), in the game
	 * it takes 5 ticks a block, and it's on its way by what the route went by (Air#floodsOpen). Asked apart, each
	 * place took the cell for gone, and the route was planned again (RC7, RC8).
	 */
	public static double footing(BlockGetter level, BlockPos c) {
		double floor = floorHeight(level, c);
		if (Double.isNaN(floor) && isOpenWater(level, c)) {
			floor = swimHeight(level, c); // (nowhere to stand up in, but water: swum through all the same)
		}
		return Double.isNaN(floor) && isPassable(level, c) && Air.floodsOpen(level, c) ? WATER_COMING : floor;
	}

	/** Feet height when swimming in water cell {@code c}: at the surface, or fully under. */
	public static double swimHeight(BlockGetter level, BlockPos c) {
		return Air.headUnder(level, c) ? c.getY() : surfaceFeet(level, c);
	}

	/**
	 * Feet height in water cell {@code c} with the head out of it: on what's under it if that holds
	 * the feet in this cell (a full block, or a fence or wall half a block up into it), as a player
	 * stands in water a block deep, else afloat. It used to be afloat whatever was under: a little
	 * over the bottom of a shallow sea, never on the ground, it dug five times slower than planned and
	 * couldn't dig down or build from there. Under something lower (a slab, a chest) the feet are down in that cell, not this one.
	 */
	static double surfaceFeet(BlockGetter level, BlockPos c) {
		BlockState in = level.getBlockState(c);
		if (!BlockTable.empty(in, level, c)) {
			// A block in the water here (waterlogged): on it, if it's low enough to be the ground.
			return c.getY() + (low(in, level, c) ? BlockTable.top(in, level, c) : SWIM_FLOOR);
		}
		double ground = groundUnder(level, c);
		return Double.isNaN(ground) ? c.getY() + SWIM_FLOOR : ground;
	}

	/** Where the feet rest in {@code c} on the block under it, or NaN if that doesn't reach up into it. */
	static double groundUnder(BlockGetter level, BlockPos c) {
		BlockPos b = c.below();
		BlockState under = level.getBlockState(b);
		if (!Worlds.loaded(level, b) || BlockTable.empty(under, level, b) || !ground(under) || climbable(under)) {
			return Double.NaN;
		}
		double top = BlockTable.top(under, level, b);
		return top > 1 + 1e-6 ? c.getY() + top - 1 : top >= 1 - 1e-3 ? c.getY() : Double.NaN;
	}

	/**
	 * May be stood on: nothing that hurts or that it must not step on. Water in it is no reason: a
	 * chest in a wreck, a slab or stairs in the sea are waterlogged, and were taken for nothing to
	 * stand on while the body stood on them all the same. (Lava never fills a block.)
	 */
	static boolean ground(BlockState state) {
		if (BlockTable.clean(state)) {
			return true;
		}
		return BlockTable.water(state) && !BlockTable.dangerous(state) && !Guard.isNoStep(state);
	}

	/** Of a block that isn't empty: stood on with the feet in its own cell, low enough (a slab, a path, a chest) and ground. */
	static boolean low(BlockState state, BlockGetter level, BlockPos pos) {
		return BlockTable.top(state, level, pos) <= 0.9375 + 1e-4 && ground(state);
	}

	/** Water the bot can swim through: no collision, no bubble column or other hazard. */
	public static boolean isOpenWater(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos) || !BlockTable.water(level, pos)) {
			return false;
		}
		return openWater(level.getBlockState(pos), level, pos);
	}

	/** {@link #isOpenWater} of water that's loaded, its state in hand. */
	static boolean openWater(BlockState state, BlockGetter level, BlockPos pos) {
		return BlockTable.empty(state, level, pos) && !BlockTable.dangerous(state);
	}

	/** The bot can be in it: open, or water it can swim. The one place a cell is asked that. */
	public static boolean canBeIn(BlockGetter level, BlockPos pos) {
		return isPassable(level, pos) || isOpenWater(level, pos);
	}

	/** Feet may be in this cell: no collision, no liquid, nothing harmful, and nothing sticking up into it from below. */
	public static boolean isPassable(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		if (!BlockTable.empty(state, level, pos)) {
			return false; // (most often; the one below needn't be read)
		}
		BlockPos below = pos.below();
		return passable(state, level, pos, level.getBlockState(below), below);
	}

	/** {@link #isPassable} of a block that's loaded, its state and that of the one below in hand: for whoever reads them by the column. */
	static boolean passable(BlockState state, BlockGetter level, BlockPos pos, BlockState under, BlockPos below) {
		// Fences and walls are 1.5 blocks tall: the one below sticks half a block up into this cell.
		return BlockTable.empty(state, level, pos) && BlockTable.clean(state) && BlockTable.top(under, level, below) <= 1.0 + 1e-6;
	}

	/** A full-height block that can be stood on. */
	public static boolean isSupport(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		return !BlockTable.empty(state, level, pos)
				&& BlockTable.top(state, level, pos) >= 0.999
				&& BlockTable.clean(state)
				&& !climbable(state);
	}

	/**
	 * A ladder, a vine (the game's climbable tag): never a floor to stand on. A ladder's box is a
	 * block tall, so it looked like one, but it's a thin plate against the wall: the middle of the
	 * cell above it, where the plan has the feet, stands on nothing. Over the top of a long ladder in
	 * a trial chamber it fell eleven blocks down the shaft, twice, and the second time died of it.
	 *
	 * <p>A patch until climbing is a move of its own (see PERF_BACKLOG.md, docs/BUGS.md): with that,
	 * a ladder is the way up and down, and this may well have to go, or the plan will never take one.
	 */
	static boolean climbable(BlockState state) {
		return state.is(net.minecraft.tags.BlockTags.CLIMBABLE);
	}
}
