package com.vale.helperbot.path;

import com.vale.helperbot.guard.InDimension;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * The world as a route leaves it where it is by then: what it dug is open, or water where that came in,
 * and what it laid is there. Asked like any other world, a block at a time. The moves go on from this
 * (see LocalPathfinder.Doings), and what's judged at a route's end (the goal: in reach, in sight, the
 * head out of the water) is judged on it. The route is those changes: walked, they're done, or it fails
 * there and is planned again from the world as it is.
 *
 * <p>Judged on the world as it was, the cells a route had just dug were still in the way, and the water
 * it let in wasn't there. Digging down beside a block of coal, its own shaft hid the coal from the
 * cell over it, and the route dug on down through the coal to stand under where it had been; and a cell
 * dug into a lake's bank was "head out of the water" for mining from (see BUGS.md, 2026-12-03).
 */
final class AfterRoute implements BlockGetter, InDimension {
	private static final BlockState OPEN = Blocks.AIR.defaultBlockState();
	private static final BlockState WATER = Blocks.WATER.defaultBlockState();

	/** The world as it is. */
	final BlockGetter world;
	/** Everything the route changed. */
	final Changes changes;
	/** Those from here back are in {@link #index}; the few since are looked through one by one. */
	private final Changes indexed;
	/** Made the first time it's asked of a column the route has been in: many worlds never are. */
	private Long2ObjectOpenHashMap<BlockState> index;

	AfterRoute(BlockGetter world, Changes changes) {
		this(world, changes, changes, null);
	}

	private AfterRoute(BlockGetter world, Changes changes, Changes indexed, Long2ObjectOpenHashMap<BlockState> index) {
		this.world = world;
		this.changes = changes;
		this.indexed = indexed;
		this.index = index;
	}

	/** This world, to go on changing: as it is if it's one a route left already (never one laid over another, see {@link #under}). */
	static AfterRoute of(BlockGetter world) {
		return world instanceof AfterRoute after ? after : new AfterRoute(world, null);
	}

	/**
	 * This world with {@code pos} dug by a bot with its feet in {@code feet}: the one place that says what that
	 * makes of it. What stands on it and falls has come down and been dug too (see {@link #topFalling}), so
	 * those cells are open; each is water where that comes in (see Air#floodsWhenDug), and so is what's open
	 * under them, and the bot's own head where the water gets to that ({@link #reaching}). Water is taken to
	 * be there at once (it takes 5 ticks a block): further along what's open sideways it isn't followed.
	 *
	 * <p>Gravel used to hang where it was over a block dug from under it, and the sea on top of it stayed up
	 * there with it: "dry, head in the air", and the bot drowned in what came down (DW1).
	 */
	AfterRoute dug(BlockPos pos, BlockPos feet) {
		return dug(pos, topFalling(this, pos), feet);
	}

	/** {@link #dug(BlockPos, BlockPos)}, the highest that comes down known ({@link #topFalling}). */
	AfterRoute dug(BlockPos pos, BlockPos top, BlockPos feet) {
		AfterRoute w = this;
		for (BlockPos c = top; c.getY() >= pos.getY(); c = c.below()) {
			w = w.with(c, LocalPathfinder.isWater(w, c) || Air.floodsOpen(w, c) ? WATER : OPEN);
		}
		return LocalPathfinder.isWater(w, pos) ? w.poured(pos).reaching(feet, pos) : w;
	}

	/** Water in {@code from} come down through what's open under it. */
	private AfterRoute poured(BlockPos from) {
		AfterRoute w = this;
		BlockPos c = from.below();
		for (int i = 0; i < Air.POCKET_HEIGHT && LocalPathfinder.isPassable(w, c); i++, c = c.below()) {
			w = w.with(c, WATER);
		}
		return w;
	}

	/**
	 * Is the head of a bot with its feet in {@code feet} under water before the last of what stands on
	 * {@code pos} and falls is dug? The water comes in behind them, over the last one while it still lies there.
	 */
	boolean floodedBefore(BlockPos pos, BlockPos feet) {
		BlockPos lies = pos;
		for (int i = 0; i < Air.POCKET_HEIGHT && runsInto(this, lies.below()); i++) {
			lies = lies.below();
		}
		return Air.headUnder(dug(pos, feet).with(lies, getBlockState(pos.above())).reaching(feet, pos), feet);
	}

	/**
	 * Water in the column of {@code by}, next to a bot with its feet in {@code feet}, come in on its head: beside
	 * it, or over it and down. As in the game, water goes sideways only where it can't go down: over open
	 * cells, or water, it doesn't (through a side opening two blocks high the head stays dry, RG7).
	 */
	private AfterRoute reaching(BlockPos feet, BlockPos by) {
		if (Math.abs(by.getX() - feet.getX()) + Math.abs(by.getZ() - feet.getZ()) != 1) {
			return this;
		}
		for (int up = 2; up >= 1; up--) {
			BlockPos c = feet.above(up), beside = new BlockPos(by.getX(), c.getY(), by.getZ());
			if (LocalPathfinder.isPassable(this, c) && LocalPathfinder.isWater(this, beside) && !runsInto(this, beside.below())) {
				return with(c, WATER).poured(c);
			}
		}
		return this;
	}

	/** Water over this cell goes down into it. */
	private static boolean runsInto(BlockGetter world, BlockPos pos) {
		return LocalPathfinder.isPassable(world, pos) || LocalPathfinder.isWater(world, pos);
	}

	/** The highest of the blocks standing on {@code pos} that come down when it's dug (sand, gravel); {@code pos} itself for none. */
	static BlockPos topFalling(BlockGetter world, BlockPos pos) {
		BlockPos top = pos;
		for (int i = 0; i < MOST_FALLING && world.getBlockState(top.above()).getBlock() instanceof FallingBlock; i++) {
			top = top.above();
		}
		return top;
	}

	/** Falling blocks one on another, looked up through at the most. */
	static final int MOST_FALLING = 16;

	AfterRoute with(BlockPos pos, BlockState state) {
		return new AfterRoute(world, new Changes(pos, state, changes), indexed, index);
	}

	/** What the route made of {@code pos}, or null if it's as it was. */
	private BlockState changed(int x, int y, int z) {
		if (changes == null || (changes.columns() & Changes.column(x, z)) == 0) {
			return null;
		}
		for (Changes c = changes; c != indexed; c = c.next()) {
			if (c.pos().getX() == x && c.pos().getY() == y && c.pos().getZ() == z) {
				return c.state();
			}
		}
		if (indexed == null) {
			return null;
		}
		if (index == null) {
			index = new Long2ObjectOpenHashMap<>();
			for (Changes c = indexed; c != null; c = c.next()) {
				index.putIfAbsent(c.pos().asLong(), c.state()); // (the latest first)
			}
		}
		return index.get(BlockPos.asLong(x, y, z));
	}

	/** The route changed a block of {@code pos}'s column, from {@code down} under it to {@code up} over it: what's known of it as it was won't do. */
	boolean changedNear(BlockPos pos, int down, int up) {
		if (!changedColumn(pos)) {
			return false;
		}
		for (int dy = -down; dy <= up; dy++) {
			if (changed(pos.getX(), pos.getY() + dy, pos.getZ()) != null) {
				return true;
			}
		}
		return false;
	}

	/** The route changed something in {@code pos}'s column (or in one that shares its bit, see Changes#columns). */
	boolean changedColumn(BlockPos pos) {
		return changes != null && (changes.columns() & Changes.column(pos.getX(), pos.getZ())) != 0;
	}

	/** The world under a view of it: what's loaded, generated, the dimension's roof are its own. */
	static BlockGetter under(BlockGetter world) {
		return world instanceof AfterRoute view ? view.world : world;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		BlockState now = changed(pos.getX(), pos.getY(), pos.getZ());
		return now != null ? now : world.getBlockState(pos);
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public BlockEntity getBlockEntity(BlockPos pos) {
		return changed(pos.getX(), pos.getY(), pos.getZ()) != null ? null : world.getBlockEntity(pos);
	}

	@Override
	public int getHeight() {
		return world.getHeight();
	}

	@Override
	public int getMinY() {
		return world.getMinY();
	}

	@Override
	public ResourceKey<Level> dimension() {
		return Worlds.dimension(world);
	}
}
