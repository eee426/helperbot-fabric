package com.vale.helperbot.path;

import com.vale.helperbot.guard.InDimension;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.FluidState;

/**
 * A copy of the blocks around a path search, taken on the server thread, so the search can run
 * on another thread without touching the live world (which the server keeps changing meanwhile).
 * Copying is cheap: the game keeps each 16x16x16 section as one packed array.
 * <p>
 * Outside the copied box it reads like an unloaded chunk (nothing there, can't go). Block
 * entities aren't copied: nothing a search asks needs them.
 */
public final class Snapshot implements BlockGetter, InDimension {
	private static final BlockState VOID = Blocks.VOID_AIR.defaultBlockState();

	private final ResourceKey<Level> dimension;
	/** The dimension has a roof (the Nether): see Worlds#hasCeiling. */
	final boolean hasCeiling;
	private final int minY, height;
	/** Copied chunks: x from minCX, z from minCZ, sizeX by sizeZ; sections from minSection up. */
	private final int minCX, minCZ, sizeX, sizeZ, minSection, sections;
	/** Per chunk, per copied section: its states, or null if the chunk isn't loaded. Null section = all air. */
	private final PalettedContainer<BlockState>[][] states;
	/** Per chunk, per copied section: the block changes it had had when copied (see BlockChanges, #version). */
	private final int[] changes;
	/** The world's own lowest and highest sections: past them it's void, in the world and in the copy alike. */
	private final int worldMinSection, worldMaxSection;
	private final boolean[] loadedChunks;
	/** Per chunk, per column: first free Y above the ground (MOTION_BLOCKING_NO_LEAVES). */
	private final int[][] surface;
	/** For columns outside the copy: the world generator's idea of the ground (thread safe, worldgen uses it so). */
	private final ChunkGenerator generator;
	private final RandomState randomState;

	@SuppressWarnings("unchecked")
	private Snapshot(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		this.dimension = level.dimension();
		this.hasCeiling = level.dimensionType().hasCeiling();
		this.minY = level.getMinY();
		this.height = level.getHeight();
		this.generator = level.getChunkSource().getGenerator();
		this.randomState = level.getChunkSource().randomState();
		minCX = minX >> 4;
		minCZ = minZ >> 4;
		sizeX = (maxX >> 4) - minCX + 1;
		sizeZ = (maxZ >> 4) - minCZ + 1;
		int lowest = level.getMinSectionY();
		minSection = Math.max(lowest, minY >> 4);
		int top = Math.min(level.getMaxSectionY(), maxY >> 4);
		sections = Math.max(0, top - minSection + 1);
		worldMinSection = lowest;
		worldMaxSection = level.getMaxSectionY();
		changes = new int[sizeX * sizeZ * sections];
		states = new PalettedContainer[sizeX * sizeZ][];
		loadedChunks = new boolean[sizeX * sizeZ];
		surface = new int[sizeX * sizeZ][];
		for (int i = 0; i < sizeX; i++) {
			for (int j = 0; j < sizeZ; j++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(minCX + i, minCZ + j);
				if (chunk == null) {
					continue;
				}
				int c = i * sizeZ + j;
				loadedChunks[c] = true;
				PalettedContainer<BlockState>[] copied = new PalettedContainer[sections];
				LevelChunkSection[] all = chunk.getSections();
				for (int s = 0; s < sections; s++) {
					LevelChunkSection section = all[minSection + s - lowest];
					if (!section.hasOnlyAir()) {
						copied[s] = section.getStates().copy();
					}
				}
				states[c] = copied;
				for (int s = 0; s < sections; s++) {
					changes[c * sections + s] = BlockChanges.count(level, net.minecraft.core.SectionPos.asLong(minCX + i, minSection + s, minCZ + j));
				}
				int[] heights = new int[256];
				for (int x = 0; x < 16; x++) {
					for (int z = 0; z < 16; z++) {
						heights[x * 16 + z] = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1;
					}
				}
				surface[c] = heights;
			}
		}
	}

	/**
	 * {@link BlockChanges#version} of the box of cells as it was when copied, or -1 if some of the box
	 * isn't in the copy (what's worked out from it then isn't what the world has: see Escape.Kept).
	 */
	public long version(int x0, int y0, int z0, int x1, int y1, int z1) {
		int sy0 = Math.max(y0 >> 4, worldMinSection), sy1 = Math.min(y1 >> 4, worldMaxSection);
		if (sy0 < minSection || sy1 >= minSection + sections) {
			return -1;
		}
		long sum = 0;
		for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
			for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
				int c = chunk(cx << 4, cz << 4);
				if (c < 0 || !loadedChunks[c]) {
					return -1;
				}
				for (int sy = sy0; sy <= sy1; sy++) {
					sum += changes[c * sections + sy - minSection];
				}
			}
		}
		return sum;
	}

	/**
	 * Copies what a search from {@code start} within {@code limits} may look at: the window, plus
	 * a margin for looking around a cell (lava nearby, the ground beside a shaft), and under water
	 * the way to air (across, up and down to an opening: see {@link Escape}).
	 */
	public static Snapshot around(ServerLevel level, BlockPos start, LocalPathfinder.Limits limits, boolean underwater) {
		int side = limits.radiusXZ() + (underwater ? Escape.REACH_SIDEWAYS : 0) + 4;
		int up = limits.up() + (underwater ? Escape.REACH_UP : 0) + 4;
		int down = limits.down() + (underwater ? Escape.REACH_DOWN : 0) + 4;
		return new Snapshot(level, start.getX() - side, start.getY() - down, start.getZ() - side,
				start.getX() + side, start.getY() + up, start.getZ() + side);
	}

	/** The chunks holding this box, these heights (see MovementController#findWay). */
	public static Snapshot box(ServerLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		return new Snapshot(level, minX, minY, minZ, maxX, maxY, maxZ);
	}

	/** For the log: how much of the copied box is there. */
	public String describe() {
		int loaded = 0;
		for (boolean b : loadedChunks) {
			if (b) {
				loaded++;
			}
		}
		return "快照 " + loaded + "/" + loadedChunks.length + " 个区块已加载，高度 "
				+ (minSection * 16) + "~" + ((minSection + sections) * 16 - 1);
	}

	@Override
	public ResourceKey<Level> dimension() {
		return dimension;
	}

	private int chunk(int x, int z) {
		int i = (x >> 4) - minCX, j = (z >> 4) - minCZ;
		return i < 0 || i >= sizeX || j < 0 || j >= sizeZ ? -1 : i * sizeZ + j;
	}

	public boolean loaded(BlockPos pos) {
		int c = chunk(pos.getX(), pos.getZ());
		int s = (pos.getY() >> 4) - minSection;
		return c >= 0 && loadedChunks[c] && s >= 0 && s < sections;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		int c = chunk(pos.getX(), pos.getZ());
		int s = (pos.getY() >> 4) - minSection;
		if (c < 0 || !loadedChunks[c] || s < 0 || s >= sections) {
			return VOID;
		}
		PalettedContainer<BlockState> section = states[c][s];
		return section == null ? Blocks.AIR.defaultBlockState()
				: section.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	/** World generation, for columns outside the copy (see Worlds#generated: thread safe, world generation uses it so). */
	ChunkGenerator generator() {
		return generator;
	}

	RandomState randomState() {
		return randomState;
	}

	public int surfaceY(int x, int z) {
		int c = chunk(x, z);
		if (c >= 0 && loadedChunks[c]) {
			return surface[c][(x & 15) * 16 + (z & 15)];
		}
		return Worlds.groundY(this, x, z);
	}

	@Override
	public int getHeight() {
		return height;
	}

	@Override
	public int getMinY() {
		return minY;
	}
}
