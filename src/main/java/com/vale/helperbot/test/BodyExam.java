package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.BodyBox;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Holds {@link BodyBox} against the game's own collisions: every block state there is, in the cell the body is in and in the
 * one under it, with others at random round it, the body anywhere in it. The questions are asked of a few cells made
 * up for them, by the very code the game moves an entity with, so there are a great many of them; none of them goes by a list of cases.
 */
final class BodyExam {
	/** What was asked, and answered otherwise than the game does. */
	static final class Marks {
		int asked, wrong;
		/** Blocks whose shape reaches out of its own cell sideways or down (see {@link BodyBox}): not asked about. */
		final java.util.Set<String> reachOut = new java.util.TreeSet<>();
		/** Those taken for flat, though there's a hole in their top (see #holeInTop): not asked about in the middle of a cell. */
		final java.util.Set<String> holes = new java.util.TreeSet<>();
		/** By kind of question: how many wrong, and one of them. */
		final Map<String, Integer> kinds = new TreeMap<>();
		final Map<String, String> first = new TreeMap<>();
	}

	private static final int SIDE = 5, HEIGHT = 6;
	/** The cell the questions are about, in the middle of the made-up ones. */
	private static final BlockPos CELL = new BlockPos(2, 2, 2);
	private static final BlockState AIR = Blocks.AIR.defaultBlockState(), STONE = Blocks.STONE.defaultBlockState();

	private final Cells cells;
	private final BotPlayer bot;
	private final Random random = new Random(1);
	private final Marks marks = new Marks();
	private BlockState about;

	private BodyExam(BotPlayer bot) {
		this.bot = bot;
		this.cells = new Cells(bot.level());
	}

	/** {@code each}: worlds made up round each block state, in either place. */
	static Marks run(BotPlayer bot, int each) {
		BodyExam exam = new BodyExam(bot);
		double x = bot.getX(), y = bot.getY(), z = bot.getZ();
		for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
			if (reachesOut(state)) {
				exam.marks.reachOut.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
				continue;
			}
			exam.about = state;
			for (int i = 0; i < 2 * each; i++) {
				exam.cells.fill(exam.random);
				exam.cells.set(i % 2 == 0 ? CELL : CELL.below(), state);
				exam.ask();
			}
		}
		bot.setPos(x, y, z);
		return exam.marks;
	}

	private static boolean reachesOut(BlockState state) {
		VoxelShape shape = state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		return !shape.isEmpty() && (shape.min(Direction.Axis.X) < 0 || shape.min(Direction.Axis.Y) < 0 || shape.min(Direction.Axis.Z) < 0
				|| shape.max(Direction.Axis.X) > 1 || shape.max(Direction.Axis.Z) > 1);
	}

	private void ask() {
		double x = CELL.getX() + random.nextDouble(), z = CELL.getZ() + random.nextDouble();
		double landed = drop(x, z);
		same("rest", landed, BodyBox.rest(cells, CELL, x, z, s -> true), x, landed, z);
		double middle = drop(CELL.getX() + 0.5, CELL.getZ() + 0.5);
		same("rest in the middle", middle, BodyBox.rest(cells, CELL, CELL.getX() + 0.5, CELL.getZ() + 0.5, s -> true), CELL.getX() + 0.5, middle, CELL.getZ() + 0.5);
		// Where it came down, if it did; else anywhere.
		double y = Double.isNaN(landed) || random.nextInt(4) == 0 ? CELL.getY() + random.nextDouble() : landed;
		boolean fits = free(x, y, z);
		same("fits", fits, BodyBox.fits(cells, x, y, z), x, y, z);
		same("stands", held(x, y, z), BodyBox.stands(cells, x, y, z), x, y, z);
		if (fits) {
			askSpot(x, y, z);
		}
		if (!holeInTop(CELL) && !holeInTop(CELL.below())) {
			askTable();
		}
	}

	/** What a plan goes by, in the middle of the cell: the table, of the cell and the one below it, so there's nothing over them now. */
	private void askTable() {
		cells.clearFrom(CELL.getY() + 1);
		double x = CELL.getX() + 0.5, z = CELL.getZ() + 0.5, rest = drop(x, z);
		same("rest by the table", rest, BodyBox.legsRest(cells, CELL, cells.getBlockState(CELL), CELL.below(), cells.getBlockState(CELL.below())), x, rest, z);
		double y = Double.isNaN(rest) || random.nextInt(4) == 0 ? CELL.getY() + random.nextDouble() : rest;
		if (free(x, y, z)) {
			same("stands by the table", held(x, y, z), BodyBox.stands(cells, CELL, y), x, y, z);
		}
	}

	/**
	 * The game knows of no cell a body counts as being in: the rule (see Foothold#spot), gone through here by trying every
	 * cell, with "is there room" and "how far up or down" asked of the game. (Whether it may stand on that kind
	 * of block is Foothold's to say, not the game's.)
	 */
	private void askSpot(double x, double y, double z) {
		BlockPos right = BlockPos.containing(x, y + 0.01, z);
		boolean held = held(x, y, z), found = false;
		double feet = y, nearest = Double.POSITIVE_INFINITY, least = GameFacts.STEP_HEIGHT;
		for (int bx = 0; bx < SIDE; bx++) {
			for (int bz = 0; bz < SIDE; bz++) {
				if (Math.abs(bx + 0.5 - x) >= 0.5 + GameFacts.PLAYER_WIDTH / 2 || Math.abs(bz + 0.5 - z) >= 0.5 + GameFacts.PLAYER_WIDTH / 2) {
					continue;
				}
				double there = held ? stepTo(bx + 0.5, y, bz + 0.5) : free(bx + 0.5, y, bz + 0.5) ? y : Double.NaN;
				if (Double.isNaN(there)) {
					continue;
				}
				BlockPos c = new BlockPos(bx, (int) Math.floor(there + 0.01), bz);
				if (held && (holeInTop(c) || holeInTop(c.below()))) {
					return;
				}
				double far = Math.hypot(bx + 0.5 - x, bz + 0.5 - z), step = Math.abs(there - y);
				if ((step < least - 1e-6 || step < least + 1e-6 && far < nearest) && (!held || !Double.isNaN(Foothold.floorHeight(cells, c)))) {
					found = true;
					nearest = far;
					least = step;
					right = c;
					feet = there;
				}
			}
		}
		Foothold.Spot said = Foothold.spot(cells, x, y, z);
		same(!found ? "cell, none to be in" : held ? "cell" : "cell, in the air", right, said.cell(), x, y, z);
		same("feet in the middle of the cell", feet, said.feet(), x, y, z);
	}

	/** The game's: how high the feet are there, from this height a step up at most, then as far down as it goes; NaN: no room. */
	private double stepTo(double x, double y, double z) {
		for (int i = (int) (GameFacts.STEP_HEIGHT * 100); i >= 0; i--) {
			if (free(x, y + i / 100.0, z)) {
				return below(x, y + i / 100.0, z);
			}
		}
		return Double.NaN;
	}

	/**
	 * The block there is taken for flat on top in the middle of a cell, though the body would sink in if it stopped there (see
	 * BodyBox#middleOf): by the game, held as high as its top half a tick's walk off the middle, whichever way, and not in it.
	 */
	private boolean holeInTop(BlockPos pos) {
		VoxelShape shape = cells.getBlockState(pos).getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		if (shape.isEmpty()) {
			return false;
		}
		double top = shape.max(Direction.Axis.Y), step = GameFacts.WALK_SPEED / 2;
		boolean hole = !on(shape, top, 0, 0) && on(shape, top, step, 0) && on(shape, top, -step, 0) && on(shape, top, 0, step) && on(shape, top, 0, -step);
		if (hole) {
			marks.holes.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(cells.getBlockState(pos).getBlock()).getPath());
		}
		return hole;
	}

	private static boolean on(VoxelShape shape, double top, double dx, double dz) {
		return Shapes.joinIsNotEmpty(shape, Shapes.create(box(0.5 + dx, top - Foothold.ON_GROUND, 0.5 + dz)), net.minecraft.world.phys.shapes.BooleanOp.AND);
	}

	/** The game's: nothing in the way of the bot's box there. (It is put there: a few shapes go by where whoever asks is.) */
	private boolean free(double x, double y, double z) {
		bot.setPos(x, y, z);
		return cells.noBlockCollision(bot, box(x, y, z));
	}

	/** The game's: something is right under the bot, standing there. */
	private boolean held(double x, double y, double z) {
		bot.setPos(x, y, z);
		return !cells.noBlockCollision(bot, box(x, y - Foothold.ON_GROUND, z));
	}

	/** The game's: let go as high in the cell as it fits, how high its feet come to rest; NaN if they don't in this cell. */
	private double drop(double x, double z) {
		for (int i = 98; i >= 0; i--) {
			double from = CELL.getY() + i / 100.0;
			if (free(x, from, z)) {
				double y = below(x, from, z);
				return y >= CELL.getY() - 0.01 && held(x, y, z) ? y : Double.NaN;
			}
		}
		return Double.NaN;
	}

	/** The game's: how far down it gets from there, up to a block and a half. */
	private double below(double x, double from, double z) {
		bot.setPos(x, from, z);
		List<VoxelShape> below = new ArrayList<>();
		cells.getBlockCollisions(bot, box(x, from, z).expandTowards(0, -1.5, 0)).forEach(below::add);
		return from + Shapes.collide(Direction.Axis.Y, box(x, from, z), below, -1.5);
	}

	private static AABB box(double x, double y, double z) {
		double half = GameFacts.PLAYER_WIDTH / 2;
		return new AABB(x - half, y, z - half, x + half, y + GameFacts.PLAYER_HEIGHT, z + half);
	}

	private void same(String kind, Object right, Object said, double x, double y, double z) {
		marks.asked++;
		if (right.equals(said) || right instanceof Double a && said instanceof Double b && Math.abs(a - b) < 1e-6) {
			return;
		}
		marks.wrong++;
		marks.kinds.merge(kind, 1, Integer::sum);
		marks.first.putIfAbsent(kind + " " + about.getBlock().getClass().getSimpleName(), String.format(java.util.Locale.ROOT, "at %.3f %.3f %.3f the game says %s, not %s, about %s; round it: %s", x, y, z, right, said, about, cells.round()));
	}

	// ---- the bot itself, standing there ----------------------------------------------------

	/**
	 * One way for the bot to be somewhere: a block in its cell (the next one to the west is open), one under it, water or
	 * not, and where in the cell it's put, a little over what it should come down on.
	 */
	private record Pose(String name, BlockState in, BlockState under, double x, double y, boolean wet) {
	}

	private static BlockState wet(Block block) {
		return block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true);
	}

	private static List<Pose> poses() {
		BlockState water = Blocks.WATER.defaultBlockState(), fence = Blocks.OAK_FENCE.defaultBlockState(), slab = Blocks.OAK_SLAB.defaultBlockState();
		BlockState stairs = Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
		BlockState wetStairs = stairs.setValue(BlockStateProperties.WATERLOGGED, true), ladder = Blocks.LADDER.defaultBlockState();
		BlockState flap = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP);
		return List.of(
				new Pose("实心地面", AIR, STONE, 0.5, 0.2, false), new Pose("半砖上", slab, STONE, 0.5, 0.6, false), new Pose("栅栏顶", AIR, fence, 0.5, 0.6, false),
				new Pose("贴着栅栏", fence, STONE, 0.05, 0.2, false), new Pose("楼梯矮半边", stairs, STONE, 0.15, 0.6, false), new Pose("楼梯顶", AIR, stairs, 0.5, 0.2, false),
				new Pose("玻璃板顶", AIR, Blocks.GLASS_PANE.defaultBlockState(), 0.5, 0.2, false), new Pose("关着的活板门上", AIR, flap, 0.5, 0.2, false),
				new Pose("开着的活板门上", AIR, flap.setValue(BlockStateProperties.OPEN, true), 0.5, 0.2, false), new Pose("岩浆块上", AIR, Blocks.MAGMA_BLOCK.defaultBlockState(), 0.5, 0.2, false),
				new Pose("漏斗上", AIR, Blocks.HOPPER.defaultBlockState(), 0.5, 0.2, false), new Pose("炼药锅上", AIR, Blocks.CAULDRON.defaultBlockState(), 0.5, 0.2, false),
				new Pose("堆肥桶上", AIR, Blocks.COMPOSTER.defaultBlockState(), 0.5, 0.2, false), new Pose("炼药锅边上", AIR, Blocks.CAULDRON.defaultBlockState(), 0.3, 0.2, false),
				new Pose("梯子那格里", ladder, STONE, 0.5, 0.2, false), new Pose("梯子顶上", AIR, ladder, 0.5, 0.2, false), new Pose("开着的门里", Blocks.OAK_DOOR.defaultBlockState(), STONE, 0.5, 0.2, false),
				new Pose("锁链顶上", AIR, Blocks.IRON_CHAIN.defaultBlockState(), 0.5, 0.2, false), new Pose("铃铛上", AIR, Blocks.BELL.defaultBlockState(), 0.5, 0.2, false),
				new Pose("讲台那格里", Blocks.LECTERN.defaultBlockState(), STONE, 0.5, 0.95, false), new Pose("脚手架上", AIR, Blocks.SCAFFOLDING.defaultBlockState(), 0.5, 0.2, false),
				new Pose("细雪上", AIR, Blocks.POWDER_SNOW.defaultBlockState(), 0.5, 0.2, false), new Pose("灵魂沙上", Blocks.SOUL_SAND.defaultBlockState(), STONE, 0.5, 0.95, false),
				new Pose("水 实心底", water, STONE, 0.5, 0.2, true), new Pose("水 半砖，下面实心", wet(Blocks.OAK_SLAB), STONE, 0.5, 0.7, true), new Pose("水 半砖，下面是水", wet(Blocks.OAK_SLAB), water, 0.5, 0.7, true),
				new Pose("水 箱子上", wet(Blocks.CHEST), STONE, 0.5, 0.95, true), new Pose("水 箱子上，下面是水", wet(Blocks.CHEST), water, 0.5, 0.95, true), new Pose("水 栅栏顶", water, wet(Blocks.OAK_FENCE), 0.5, 0.6, true),
				new Pose("水 贴着栅栏，有底", wet(Blocks.OAK_FENCE), STONE, 0.05, 0.3, true), new Pose("水 贴着栅栏，没底", wet(Blocks.OAK_FENCE), water, 0.05, 0.3, true),
				new Pose("水 楼梯矮半边，有底", wetStairs, STONE, 0.15, 0.6, true), new Pose("水 楼梯矮半边，没底", wetStairs, water, 0.15, 0.6, true), new Pose("水 楼梯顶", water, wetStairs, 0.5, 0.2, true),
				new Pose("水 玻璃板顶", water, wet(Blocks.GLASS_PANE), 0.5, 0.2, true), new Pose("水 关着的活板门上", water, flap.setValue(BlockStateProperties.WATERLOGGED, true), 0.5, 0.2, true),
				new Pose("水 灵魂沙上", water, Blocks.SOUL_SAND.defaultBlockState(), 0.5, 0.2, true), new Pose("水 没底", water, water, 0.5, 0.2, true),
				new Pose("水 梯子顶上", water, wet(Blocks.LADDER), 0.5, 0.2, true), new Pose("水 树叶上", water, wet(Blocks.OAK_LEAVES), 0.5, 0.2, true));
	}

	/** Ticks the bot gets to come to rest in each. */
	private static final int SETTLE = 12;
	private final static List<String> wrongPoses = new ArrayList<>();

	private static BlockPos place(Arena a, int i) {
		return a.at(i % 7 * 4 - 12, 20, i / 7 * 4 - 12);
	}

	static void buildPoses(Arena a) {
		wrongPoses.clear();
		List<Pose> poses = poses();
		for (int i = 0; i < poses.size(); i++) {
			Pose p = poses.get(i);
			BlockPos c = place(a, i);
			for (BlockPos open : BlockPos.betweenClosed(c.west(), c.above(2))) {
				a.level.setBlock(open, open.getY() == c.getY() && p.wet ? Blocks.WATER.defaultBlockState() : AIR, 18);
			}
			// (As they are, not turned to what's round them: a door half, a ladder with no wall.)
			a.level.setBlock(c.below(), p.under, 18);
			a.level.setBlock(c, p.in, 18);
		}
	}

	/** Puts the bot in one after another and compares, once it has come to rest; what's to say when all are done, null till then. */
	static String tickPoses(Arena a, BotPlayer bot, int tick) {
		List<Pose> poses = poses();
		int i = tick / SETTLE;
		if (i > 0 && tick % SETTLE == 0) {
			compare(a, bot, poses.get(i - 1), place(a, i - 1));
		}
		if (i == poses.size()) {
			return poses.size() + " 种站法，对不上的 " + wrongPoses.size() + (wrongPoses.isEmpty() ? "" : "：" + wrongPoses);
		}
		if (tick % SETTLE == 0) {
			BlockPos c = place(a, i);
			bot.teleportTo(a.level, c.getX() + poses.get(i).x, c.getY() + poses.get(i).y, c.getZ() + 0.5, java.util.Set.of(), 0, 0, true);
		}
		return null;
	}

	private static void compare(Arena a, BotPlayer bot, Pose pose, BlockPos c) {
		double x = bot.getX(), y = bot.getY(), z = bot.getZ();
		boolean stands = BodyBox.stands(a.level, x, y, z);
		double rest = BodyBox.rest(a.level, BlockPos.containing(x, y + 0.01, z), x, z, s -> true);
		Foothold.Spot spot = Foothold.spot(a.level, x, y, z);
		BlockPos cell = spot.cell();
		boolean right = stands == bot.onGround() && (!stands || Math.abs(rest - y) < 1e-3) && BodyBox.fits(a.level, cell.getX() + 0.5, spot.feet(), cell.getZ() + 0.5);
		com.vale.helperbot.HelperBot.LOGGER.info("BB2 {} {}: over its cell {}, {}; said {}, rests at {}, in cell {}", right ? "right" : "WRONG", pose.name,
				String.format(java.util.Locale.ROOT, "%.3f", y - c.getY()), bot.onGround() ? "on the ground" : "not on the ground", stands, String.format(java.util.Locale.ROOT, "%.3f", rest - c.getY()),
				cell.subtract(c).toShortString());
		if (!right) {
			wrongPoses.add(pose.name);
		}
	}

	// ---- cells made up ---------------------------------------------------------------------

	/** A few cells of a world, for the game's collision code to look at. */
	private static final class Cells implements CollisionGetter {
		private final BlockState[] states = new BlockState[SIDE * SIDE * HEIGHT];
		private final CollisionGetter real;

		private Cells(CollisionGetter real) {
			this.real = real;
		}

		/** Half of it air, a quarter stone, the rest any block at all. */
		private void fill(Random random) {
			for (int i = 0; i < states.length; i++) {
				int r = random.nextInt(8);
				BlockState any = Block.BLOCK_STATE_REGISTRY.byId(random.nextInt(Block.BLOCK_STATE_REGISTRY.size()));
				states[i] = r < 4 ? AIR : r < 6 || reachesOut(any) ? STONE : any;
			}
		}

		private void clearFrom(int y) {
			java.util.Arrays.fill(states, y * SIDE * SIDE, states.length, AIR);
		}

		private void set(BlockPos pos, BlockState state) {
			states[(pos.getY() * SIDE + pos.getZ()) * SIDE + pos.getX()] = state;
		}

		private String round() {
			StringBuilder s = new StringBuilder();
			for (BlockPos p : BlockPos.betweenClosed(CELL.offset(-1, -1, -1), CELL.offset(1, 2, 1))) {
				if (!getBlockState(p).isAir()) {
					s.append(p.toShortString()).append(' ').append(getBlockState(p)).append("; ");
				}
			}
			return s.toString();
		}

		@Override
		public BlockState getBlockState(BlockPos p) {
			return p.getX() < 0 || p.getX() >= SIDE || p.getZ() < 0 || p.getZ() >= SIDE || p.getY() < 0 || p.getY() >= HEIGHT ? AIR
					: states[(p.getY() * SIDE + p.getZ()) * SIDE + p.getX()];
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return getBlockState(pos).getFluidState();
		}

		@Override
		public BlockEntity getBlockEntity(BlockPos pos) {
			return null;
		}

		@Override
		public int getHeight() {
			return HEIGHT;
		}

		@Override
		public int getMinY() {
			return 0;
		}

		@Override
		public WorldBorder getWorldBorder() {
			return real.getWorldBorder();
		}

		@Override
		public BlockGetter getChunkForCollisions(int x, int z) {
			return this;
		}

		@Override
		public List<VoxelShape> getEntityCollisions(Entity entity, AABB box) {
			return List.of();
		}
	}
}
