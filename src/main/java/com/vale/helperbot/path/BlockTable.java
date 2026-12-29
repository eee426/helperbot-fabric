package com.vale.helperbot.path;

import com.vale.helperbot.HelperBot;
import com.vale.helperbot.guard.Guard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * What the pathfinder asks of a block state over and over, worked out once per state: is its
 * collision shape empty, how tall is it, which boxes is it made of (see {@link BodyBox}), and is it "clean" (no liquid, no hazard, nothing the
 * bot must not step on). Built at server start and after a data pack reload (tags may change).
 * <p>
 * Also whether it holds water, and whether it's of the sea (see Guard#ofTheSea): asked of every block
 * the searches look at, and asking the game (a fluid tag) was a seventh of their time. Each state
 * keeps its place in the table itself (see game/StateSlot): finding it by Block#getId, a hash
 * lookup, was another fifteenth.
 * <p>
 * Only states whose shape doesn't depend on where they stand are in the table: the game itself
 * caches their shape the same way. The rest (bamboo, scaffolding...) are looked at in place.
 * Rules that depend on position (protected chunks, loaded chunks, what may be dug) stay outside.
 */
public final class BlockTable {
	private static final byte KNOWN = 1;
	private static final byte EMPTY = 2;
	private static final byte CLEAN = 4;
	private static final byte DANGEROUS = 8;
	private static final byte WATER = 16;
	private static final byte SEA = 32;

	/** {@code boxes}, {@code middle}: see {@link #boxes}, {@link #middle}; states of the same shape share one. */
	private record Table(byte[] flags, double[] top, double[][] boxes, double[][] middle) {
	}

	private static volatile Table table;

	private BlockTable() {
	}

	public static void build() {
		int n = Block.BLOCK_STATE_REGISTRY.size();
		byte[] flags = new byte[n];
		double[] top = new double[n];
		double[][] boxes = new double[n][];
		double[][] middle = new double[n][];
		java.util.Map<VoxelShape, double[]> shared = new java.util.IdentityHashMap<>();
		java.util.Map<double[], double[]> middles = new java.util.IdentityHashMap<>();
		for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
			int id = Block.getId(state);
			com.vale.helperbot.game.Internals.slot(state, id);
			byte f = 0;
			if (state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
				f |= WATER;
			}
			if (Guard.ofTheSeaAsAsked(state)) {
				f |= SEA;
			}
			if (Guard.isDangerous(state)) {
				f |= DANGEROUS;
			} else if (state.getFluidState().isEmpty() && !Guard.isNoStep(state)) {
				f |= CLEAN;
			}
			if (!state.getBlock().hasDynamicShape()) {
				f |= KNOWN;
				VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
				if (shape.isEmpty()) {
					f |= EMPTY;
				} else {
					top[id] = shape.max(Direction.Axis.Y);
				}
				boxes[id] = shared.computeIfAbsent(shape, BlockTable::boxesOf);
				middle[id] = middles.computeIfAbsent(boxes[id], BodyBox::middleOf);
			}
			flags[id] = f;
		}
		table = new Table(flags, top, boxes, middle);
		if (System.getenv("HELPERBOT_SCENARIOS") != null) {
			selfCheck();
		}
	}

	/** True if the state has no collision box. */
	public static boolean empty(BlockState state, BlockGetter level, BlockPos pos) {
		Table t = table;
		if (t != null) {
			byte f = t.flags[slot(state)];
			if ((f & KNOWN) != 0) {
				return (f & EMPTY) != 0;
			}
		}
		return state.getCollisionShape(level, pos).isEmpty();
	}

	/** Top of the collision box (0 to 1.5), or 0 if it has none. */
	public static double top(BlockState state, BlockGetter level, BlockPos pos) {
		Table t = table;
		if (t != null) {
			int id = slot(state);
			if ((t.flags[id] & KNOWN) != 0) {
				return t.top[id];
			}
		}
		VoxelShape shape = state.getCollisionShape(level, pos);
		return shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
	}

	/**
	 * The boxes the block's collision shape is made of, as far into its cell as they are: six numbers each, the least x, y
	 * and z, then the most; the table's own, not to be written to. {@code feet}: how high the body's are; a few blocks go by that (powder snow, scaffolding).
	 */
	static double[] boxes(BlockGetter level, BlockPos pos, double feet) {
		BlockState state = level.getBlockState(pos);
		Table t = table;
		if (t != null) {
			double[] b = t.boxes[slot(state)];
			if (b != null) {
				return b;
			}
		}
		return boxesOf(state.getCollisionShape(level, pos, new Feet(feet)));
	}

	/** As high all over its cell, one box from side to side (a full block, a slab, a carpet): wherever over it a body is, it's held up at {@link #top}. */
	public static boolean level(BlockGetter level, BlockPos pos) {
		double[] b = boxes(level, pos, pos.getY() + 1);
		return b.length == 6 && b[0] <= 0 && b[2] <= 0 && b[3] >= 1 && b[5] >= 1;
	}

	/** Someone with the feet at that height, for the blocks that go by it: no one in particular, not sneaking, no leather boots on. */
	private record Feet(double y) implements CollisionContext {
		@Override
		public boolean isDescending() {
			return false;
		}

		@Override
		public boolean isAbove(VoxelShape shape, BlockPos pos, boolean otherwise) {
			return y > pos.getY() + shape.max(Direction.Axis.Y) - 1e-5; // (as the game has it for an entity)
		}

		@Override
		public boolean isHoldingItem(Item item) {
			return false;
		}

		@Override
		public boolean alwaysCollideWithFluid() {
			return false;
		}

		@Override
		public boolean canStandOnFluid(FluidState above, FluidState fluid) {
			return false;
		}

		@Override
		public VoxelShape getCollisionShape(BlockState state, CollisionGetter level, BlockPos pos) {
			return state.getCollisionShape(level, pos, this);
		}
	}

	/** What of the block there the body meets over the middle of its cell, as BodyBox#middleOf has it. {@code feet} as in {@link #boxes}. */
	static double[] middle(BlockState state, BlockGetter level, BlockPos pos, double feet) {
		Table t = table;
		if (t != null) {
			double[] m = t.middle[slot(state)];
			if (m != null) {
				return m;
			}
		}
		return BodyBox.middleOf(boxes(level, pos, feet));
	}

	private static double[] boxesOf(VoxelShape shape) {
		double[] boxes = new double[shape.toAabbs().size() * 6];
		int[] i = {0};
		shape.forAllBoxes((x0, y0, z0, x1, y1, z1) -> {
			for (double d : new double[] {x0, y0, z0, x1, y1, z1}) {
				boxes[i[0]++] = d;
			}
		});
		return boxes;
	}

	/** No liquid, nothing that hurts, nothing the bot must not step on (see {@link Guard}). */
	public static boolean clean(BlockState state) {
		Table t = table;
		if (t != null) {
			return (t.flags[slot(state)] & CLEAN) != 0;
		}
		return state.getFluidState().isEmpty() && !Guard.isDangerous(state) && !Guard.isNoStep(state);
	}

	/** Is there water in this cell? By the block's own fluid: what every world here gives for getFluidState too. */
	public static boolean water(BlockGetter level, BlockPos pos) {
		return water(level.getBlockState(pos));
	}

	/** Holds water: its fluid is of the water tag. */
	public static boolean water(BlockState state) {
		Table t = table;
		if (t != null) {
			return (t.flags[slot(state)] & WATER) != 0;
		}
		return state.getFluidState().is(net.minecraft.tags.FluidTags.WATER);
	}

	/** See Guard#ofTheSea. */
	public static boolean ofTheSea(BlockState state) {
		Table t = table;
		if (t != null) {
			return (t.flags[slot(state)] & SEA) != 0;
		}
		return Guard.ofTheSeaAsAsked(state);
	}

	/** The state's place in the table (see game/StateSlot); Block#getId if it has none yet. */
	private static int slot(BlockState state) {
		int i = com.vale.helperbot.game.Internals.slot(state);
		return i >= 0 ? i : Block.getId(state);
	}

	public static boolean dangerous(BlockState state) {
		Table t = table;
		if (t != null) {
			return (t.flags[slot(state)] & DANGEROUS) != 0;
		}
		return Guard.isDangerous(state);
	}

	/**
	 * Test runs only: the table must agree with asking the block directly, at a position other
	 * than the one it was built at (catches shapes that move with position after all).
	 */
	private static void selfCheck() {
		BlockPos far = new BlockPos(12345, 64, -6789);
		int wrong = 0;
		for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
			VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, far);
			double realTop = shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
			boolean realClean = state.getFluidState().isEmpty() && !Guard.isDangerous(state) && !Guard.isNoStep(state);
			if (empty(state, EmptyBlockGetter.INSTANCE, far) != shape.isEmpty()
					|| Math.abs(top(state, EmptyBlockGetter.INSTANCE, far) - realTop) > 1e-6
					|| clean(state) != realClean
					|| dangerous(state) != Guard.isDangerous(state)
					|| water(state) != state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)
					|| ofTheSea(state) != Guard.ofTheSeaAsAsked(state)
					|| com.vale.helperbot.game.Internals.slot(state) != Block.getId(state)) {
				wrong++;
				HelperBot.LOGGER.warn("BlockTable disagrees with the block itself: {}", state);
			}
		}
		HelperBot.LOGGER.info("BlockTable self-check: {} states, {} wrong", Block.BLOCK_STATE_REGISTRY.size(), wrong);
	}
}
