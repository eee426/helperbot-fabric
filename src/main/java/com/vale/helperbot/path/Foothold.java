package com.vale.helperbot.path;

import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Can the bot be in this cell, and how high are its feet there (and which of them is its body in now): the one place that says,
 * for the search, the estimates, the way up to air and the body alike. Asked of any world, the real one, a copy, or one a route has
 * changed (see AfterRoute), as it is there and then; it remembers nothing.
 *
 * <p>Only what answers that goes in here, however many ask it. What a kind of block is, wherever it stands, is
 * {@link BlockTable}'s (is it water, is it empty); whether the chunk's there and how high the land is, {@link Worlds}';
 * what may be dug, {@link Guard}'s; breath, {@link Air}'s; how a step goes from one cell to the next, OnFoot's and MoveRules'. What a search knows besides (cells it steers round, lava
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
		if (empty && BlockTable.water(state)) {
			if (BlockTable.dangerous(state)) {
				return Double.NaN;
			}
			if (Air.headUnder(level, c)) {
				// Fully under water. How deep it may go is up to its air (see Air), not a fixed limit.
				return isOpenWater(level, c.above()) ? c.getY() : Double.NaN;
			}
			// Head out of the water: on the bottom of water a block deep, or swimming at the surface.
			base = atSurface(c, groundIn(level, c));
		} else if (empty) {
			base = BlockTable.clean(state) ? groundIn(level, c) : Double.NaN;
		} else {
			// On the block in the cell itself, a low one (a slab, a path, a carpet). One it would only stand beside (a ladder, a
			// cake half eaten) isn't gone into: from which side there's a way in past it isn't known here.
			base = low(state, level, c) ? groundIn(level, c) : Double.NaN;
			if (base != c.getY() + BlockTable.top(state, level, c)) {
				return Double.NaN;
			}
		}
		if (Double.isNaN(base)) {
			return Double.NaN;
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

	/**
	 * {@link #floorHeight} for the body itself, its middle over this point, not that of a cell: how high its feet come to rest on dry
	 * ground, come from a height of {@code y} no more than {@code up} up (a step, or a jump) and {@code down} down; NaN: nothing there to stand on, no room, or
	 * it would be in something wet or harmful.
	 */
	public static double feetAt(BlockGetter level, double x, double z, double y, double up, double down) {
		for (int cy = (int) Math.floor(y + up + BodyBox.NEXT_CELL), last = (int) Math.floor(y - down + BodyBox.NEXT_CELL); cy >= last; cy--) {
			double feet = BodyBox.rest(level, BlockPos.containing(x, cy, z), x, z, Foothold::ground);
			if (feet <= y + up + 1e-6) { // (NaN: not in this cell)
				return feet >= y - down - 1e-6 && cleanRound(level, x, feet, z) ? feet : Double.NaN;
			}
		}
		return Double.NaN;
	}

	/** No liquid, nothing that hurts or that it must not be in, in any cell the body is in, its feet at this point. */
	private static boolean cleanRound(BlockGetter level, double x, double y, double z) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (int by = (int) Math.floor(y + BodyBox.NEXT_CELL); by < y + GameFacts.PLAYER_HEIGHT - 1e-4; by++) {
			for (int bx = BodyBox.first(x); bx <= BodyBox.last(x); bx++) {
				for (int bz = BodyBox.first(z); bz <= BodyBox.last(z); bz++) {
					if (!BlockTable.clean(level.getBlockState(at.set(bx, by, bz)))) {
						return false;
					}
				}
			}
		}
		return true;
	}

	/** Feet height when swimming in water cell {@code c}: at the surface, or fully under. */
	public static double swimHeight(BlockGetter level, BlockPos c) {
		return Air.headUnder(level, c) ? c.getY() : atSurface(c, groundIn(level, c));
	}

	/** The same for the body itself, over this point of the cell, not its middle: beside a fence, say, on the bottom there (DG3). */
	public static double swimHeight(BlockGetter level, BlockPos c, double x, double z) {
		return Air.headUnder(level, c) ? c.getY() : atSurface(c, BodyBox.rest(level, c, x, z, Foothold::ground));
	}

	/**
	 * Feet height in water cell {@code c} with the head out of it: on the ground there, as a player stands in water a
	 * block deep, else afloat. Afloat over a bottom it could stand on, it would dig five times slower than planned, and
	 * couldn't dig down or build from there.
	 */
	private static double atSurface(BlockPos c, double ground) {
		return Double.isNaN(ground) ? c.getY() + SWIM_FLOOR : ground;
	}

	/** The cell the body is in, and how high its feet are once in the middle of it: what a plan from where it is sets off with. */
	public record Spot(BlockPos cell, double feet) {
	}

	/**
	 * Which cell the body itself is in, its feet at this point. Standing on something: of those it's over, if only partly, and may
	 * be in (see {@link #floorHeight}), the one whose ground is nearest to the height of its feet, no more than a step up or down,
	 * with room to go to the middle there; the nearest, if that's the same. Falling or afloat: the nearest with room. None: the one its feet are over.
	 *
	 * <p>So beside a fence it's in the next cell, as no step can set off from the middle of the fence's; on the low half of a stair,
	 * on top of it; and on the edge of a cliff in the cell of the block it stands on: going to the middle of the other, it would fall.
	 */
	public static Spot spot(BlockGetter level, double x, double y, double z) {
		int cy = (int) Math.floor(y + BodyBox.NEXT_CELL);
		boolean held = BodyBox.stands(level, x, y, z);
		int lowest = held ? (int) Math.floor(y - GameFacts.STEP_HEIGHT) : cy, highest = held ? (int) Math.floor(y + GameFacts.STEP_HEIGHT) : cy;
		Spot best = null;
		double least = GameFacts.STEP_HEIGHT, nearest = Double.POSITIVE_INFINITY;
		for (int bx = BodyBox.first(x); bx <= BodyBox.last(x); bx++) {
			for (int bz = BodyBox.first(z); bz <= BodyBox.last(z); bz++) {
				double dx = bx + 0.5 - x, dz = bz + 0.5 - z, far = dx * dx + dz * dz;
				for (int by = lowest; by <= highest; by++) {
					BlockPos c = new BlockPos(bx, by, bz);
					double feet = !held ? y : Double.isNaN(floorHeight(level, c)) ? Double.NaN : groundIn(level, c), step = Math.abs(feet - y);
					if ((step < least || step == least && far < nearest) && BodyBox.fits(level, bx + 0.5, Math.max(y, feet), bz + 0.5)) {
						least = step;
						nearest = far;
						best = new Spot(c, feet);
					}
				}
			}
		}
		return best == null ? new Spot(BlockPos.containing(x, cy, z), y) : best;
	}

	/**
	 * How high the feet are on the ground in cell {@code c}, dry or in water: where the body comes to rest there (see
	 * {@link BodyBox#rest}), if that's on something it may stand on (see {@link #ground}); NaN: nothing there holds it. If
	 * there's room for the head is still to be asked.
	 */
	static double groundIn(BlockGetter level, BlockPos c) {
		BlockPos below = c.below();
		BlockState in = level.getBlockState(c), under = level.getBlockState(below);
		double rest = BodyBox.legsRest(level, c, in, below, under);
		if (Double.isNaN(rest)) {
			return rest;
		}
		boolean onOwn = !BlockTable.empty(in, level, c) && rest == c.getY() + BlockTable.top(in, level, c);
		return ground(onOwn ? in : under) ? rest : Double.NaN;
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

	/** The block there is a floor to the cell over it: it reaches up to it, and may be stood on. */
	public static boolean isSupport(BlockGetter level, BlockPos pos) {
		if (!Worlds.loaded(level, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		return BodyBox.fillsUp(state, level, pos) && ground(state);
	}
}
