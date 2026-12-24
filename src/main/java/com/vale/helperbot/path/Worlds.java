package com.vale.helperbot.path;

import com.vale.helperbot.game.Terrain;
import com.vale.helperbot.rules.Budgets;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;

/**
 * The few things path code asks of "the world" beyond block and fluid states, answered for the
 * live level and for a search's {@link Snapshot} alike, so the same code runs on either.
 */
public final class Worlds {
	private Worlds() {
	}

	/**
	 * The dimension has a roof (the Nether's bedrock): there's no surface to go up to. The top of
	 * its columns is that roof, and everything that took "the top" for the open ground (going up to
	 * run, the height of far places, out under the sky, how deep something is buried, dry ground to
	 * put a table on) climbed for the bedrock.
	 */
	public static boolean hasCeiling(BlockGetter world) {
		world = AfterRoute.under(world);
		if (world instanceof Snapshot s) {
			return s.hasCeiling;
		}
		return world instanceof net.minecraft.world.level.Level level && level.dimensionType().hasCeiling();
	}

	/** Which world it is, or is a copy of. */
	static net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension(BlockGetter world) {
		return world instanceof com.vale.helperbot.guard.InDimension copy ? copy.dimension() : ((net.minecraft.world.level.Level) world).dimension();
	}

	/** Is the chunk there (loaded live, or copied into the snapshot)? */
	public static boolean loaded(BlockGetter world, BlockPos pos) {
		if (world instanceof Snapshot s) {
			return s.loaded(pos); // (what the searches ask, by far the most: first)
		}
		world = AfterRoute.under(world);
		if (world instanceof Snapshot s) {
			return s.loaded(pos);
		}
		return !(world instanceof LevelReader r) || r.hasChunkAt(pos);
	}

	/**
	 * The terrain's top in this column, as world generation made it: what's built on it (a house's
	 * roof) or dug out of it doesn't count. For where open ground is, not for what's there now.
	 */
	public static int groundY(BlockGetter world, int x, int z) {
		return generated(world, x, z, Terrain.Height.GROUND);
	}

	/**
	 * Where world generation put the sea bed (or the ground, on land) under this column's chunk: the
	 * middle of the chunk stands for all of it, as one column of world generation costs some 3 ms.
	 * Below the surface and above this it's water, as far as anyone knows without the chunk.
	 */
	public static int seaFloorY(BlockGetter world, int x, int z) {
		return generated(world, (x & ~15) | 8, (z & ~15) | 8, Terrain.Height.SEA_FLOOR);
	}

	/**
	 * World generation's height of a column, worked out once and kept while the server runs, for every
	 * search and the live world alike (they all ask about the same columns, and each costs some 3 ms).
	 * Kept per world generation (its RandomState), so another world, or the Nether, has its own.
	 */
	static int generated(BlockGetter world, int x, int z, Terrain.Height type) {
		world = AfterRoute.under(world);
		Terrain.Generation generation = world instanceof Snapshot s ? s.generation() : Terrain.Generation.of((ServerLevel) world);
		it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap known;
		synchronized (GENERATED) {
			known = GENERATED.computeIfAbsent(generation.key(), k -> {
				var m = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
				m.defaultReturnValue(Integer.MIN_VALUE);
				return m;
			});
		}
		long key = BlockPos.asLong(x, type.ordinal(), z);
		synchronized (known) {
			int y = known.get(key);
			if (y != Integer.MIN_VALUE) {
				return y;
			}
		}
		int y = generation.baseHeight(x, z, type);
		synchronized (known) {
			if (known.size() > Budgets.Worlds.KEEP_COLUMNS) {
				known.clear(); // a long trip's worth is a few thousand; this is far past that
			}
			known.put(key, y);
		}
		return y;
	}

	private static final java.util.Map<Object, it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap> GENERATED = new java.util.WeakHashMap<>();

	/**
	 * Y of the first free cell above the ground in this column, where you'd stand: read from the
	 * world if that chunk is loaded, otherwise worked out from world generation without loading
	 * anything (like the biome search does).
	 */
	public static int surfaceY(BlockGetter world, int x, int z) {
		world = AfterRoute.under(world);
		if (world instanceof Snapshot s) {
			return s.surfaceY(x, z);
		}
		ServerLevel level = (ServerLevel) world;
		if (level.hasChunkAt(new BlockPos(x, level.getMinY(), z))) {
			return Terrain.surfaceY(level, x, z);
		}
		return groundY(world, x, z);
	}
}
