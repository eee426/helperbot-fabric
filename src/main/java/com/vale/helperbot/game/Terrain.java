package com.vale.helperbot.game;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.Set;
import java.util.function.Predicate;

/**
 * The lie of the land, as the game keeps it: the height maps of loaded chunks, and world
 * generation's own answers (ground height, biome) for anywhere, loaded or not. The height map
 * kinds, the generator and its random state are the game's and change between versions; the rest
 * of the code says which height it means with {@link Height}.
 */
public final class Terrain {
	private Terrain() {
	}

	/** Which top of a column. */
	public enum Height {
		/** The first free cell above what one stands on, leaves not counted (MOTION_BLOCKING_NO_LEAVES). */
		GROUND(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES),
		/** The same with leaves (MOTION_BLOCKING). */
		TOP(Heightmap.Types.MOTION_BLOCKING),
		/** The sea bed, as world generation laid it (OCEAN_FLOOR_WG). */
		SEA_FLOOR(Heightmap.Types.OCEAN_FLOOR_WG);

		final Heightmap.Types type;

		Height(Heightmap.Types type) {
			this.type = type;
		}
	}

	/** The first free Y above the ground in this column of a loaded world. */
	public static int surfaceY(Level level, int x, int z) {
		return level.getHeight(Height.GROUND.type, x, z);
	}

	/** {@code pos} raised or lowered to the first free cell above the ground. */
	public static BlockPos surfaceAt(Level level, BlockPos pos) {
		return level.getHeightmapPos(Height.GROUND.type, pos);
	}

	/** The top of one column of a loaded chunk ({@code x}, {@code z} within it, 0 to 15): the cell under the first free one. */
	public static int columnTop(LevelChunk chunk, int x, int z, Height height) {
		return chunk.getHeight(height.type, x, z);
	}

	/** Every biome this world's generation can make. */
	public static Set<Holder<Biome>> possibleBiomes(ServerLevel level) {
		return level.getChunkSource().getGenerator().getBiomeSource().possibleBiomes();
	}

	/** The block this world's terrain is made of (stone, netherrack, end stone), if its generation says. */
	public static Block defaultBlock(ServerLevel level) {
		return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise
				? noise.generatorSettings().value().defaultBlock().getBlock() : null;
	}

	/** The game's own search for the nearest biome of a kind (slow: off the server thread). */
	public static Pair<BlockPos, Holder<Biome>> nearestBiome(ServerLevel level, Predicate<Holder<Biome>> wanted, BlockPos from,
															 int radius, int step, int verticalStep) {
		return level.findClosestBiome3d(wanted, from, radius, step, verticalStep);
	}

	/**
	 * A world's generation, to ask what it makes where without loading anything. Safe off the server
	 * thread: world generation itself runs so.
	 */
	public record Generation(ChunkGenerator generator, RandomState random, LevelHeightAccessor heights) {
		public static Generation of(ServerLevel level) {
			return new Generation(level.getChunkSource().getGenerator(), level.getChunkSource().randomState(), level);
		}

		/** Stands for this world's generation, the same for every Generation of it (a key to keep answers by). */
		public Object key() {
			return random;
		}

		/** The column's height as generation made it (one column costs some 3 ms). */
		public int baseHeight(int x, int z, Height height) {
			return generator.getBaseHeight(x, z, height.type, heights, random);
		}

		/** The biome generation puts here, in quarter-block coordinates (see QuartPos). */
		public Holder<Biome> biomeAt(int quartX, int quartY, int quartZ) {
			return generator.getBiomeSource().getNoiseBiome(quartX, quartY, quartZ, random.sampler());
		}
	}
}
