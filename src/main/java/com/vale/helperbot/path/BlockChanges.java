package com.vale.helperbot.path;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * How many times each section of 16 cubed of a world has had a block changed in it (by anyone: the
 * bot, a player, water flowing): for what's worked out from the blocks and kept, to know it's still
 * so (see Escape.Kept). Counted as vanilla changes them (LevelChunk#setBlockState, see LevelChunkMixin).
 */
public final class BlockChanges {
	private static final Map<Level, Long2IntOpenHashMap> COUNTS = new WeakHashMap<>();

	private BlockChanges() {
	}

	public static synchronized void changed(Level level, BlockPos pos) {
		if (level instanceof ServerLevel) {
			COUNTS.computeIfAbsent(level, l -> new Long2IntOpenHashMap()).addTo(SectionPos.asLong(pos), 1);
		}
	}

	/** The changes in one section so far (see SectionPos#asLong). */
	public static synchronized int count(Level level, long section) {
		Long2IntOpenHashMap counts = COUNTS.get(level);
		return counts == null ? 0 : counts.get(section);
	}
}
