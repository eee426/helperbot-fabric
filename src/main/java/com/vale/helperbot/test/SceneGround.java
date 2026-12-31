package com.vale.helperbot.test;

import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.EnumMap;
import java.util.Map;

/**
 * The ground of the test world: a chunk's blocks and heights, as the game laid them the first time, copied into
 * every other chunk (all alike in a superflat world). The game sets them block by block, 27,000 a chunk: most of the
 * processor's work while a scene waits for its ground. Only in runs of the scenes (see FlatLevelSourceMixin).
 */
public final class SceneGround {
	private final LevelChunkSection[] sections;
	private final Map<Heightmap.Types, long[]> heights = new EnumMap<>(Heightmap.Types.class);

	/** The ground just laid in this chunk, before anything else is put on it. */
	public SceneGround(ChunkAccess laid) {
		sections = copy(laid.getSections());
		laid.getHeightmaps().forEach(e -> heights.put(e.getKey(), e.getValue().getRawData().clone()));
	}

	/** Whether this is a run of the scenes. */
	public static boolean wanted() {
		return ScenarioRunner.requested() != null;
	}

	public void layIn(ChunkAccess chunk) {
		LevelChunkSection[] own = copy(sections);
		System.arraycopy(own, 0, chunk.getSections(), 0, own.length);
		heights.forEach(chunk::setHeightmap);
	}

	private static LevelChunkSection[] copy(LevelChunkSection[] sections) {
		LevelChunkSection[] copies = new LevelChunkSection[sections.length];
		for (int i = 0; i < sections.length; i++) {
			copies[i] = sections[i].copy();
		}
		return copies;
	}
}
