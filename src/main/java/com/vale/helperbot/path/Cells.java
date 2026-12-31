package com.vale.helperbot.path;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;

/**
 * Per-cell memory of one search, kept in blocks of 16x8x16 cells, one array per thing known: neighbouring cells
 * sit next to each other, and a lookup is an array index once the block is found (usually the same block as
 * last time). Arrays are made when first written; zero means "not worked out yet" in each.
 */
final class Cells {
	static final int SIZE = 16 * 8 * 16;

	static final class Section {
		/** 0 = unknown, 1 = passable, 2 = blocked. */
		byte[] passable;
		/** 0 = unknown, 1 = lava near, 2 = none. */
		byte[] lava;
		/** Ticks to break + 1; 0 = unknown, {@link #BREAK_NO} = may not be broken. */
		int[] breakTicks;
		/** Floor height, stored as a bit pattern + 1 so that zero stays "unknown". */
		long[] floor;
		Node[] nodes;
	}

	/** Stored for "may not be broken": distinct from any real tick count. */
	static final int BREAK_NO = Integer.MIN_VALUE;

	private final Long2ObjectOpenHashMap<Section> sections = new Long2ObjectOpenHashMap<>();
	private long lastKey = Long.MIN_VALUE;
	private Section last;

	Section at(BlockPos pos) {
		long key = ((long) (pos.getX() >> 4) & 0x3FFFFF) << 42
				| ((long) (pos.getZ() >> 4) & 0x3FFFFF) << 20
				| (long) (pos.getY() >> 3) & 0xFFFFF;
		if (key == lastKey) {
			return last;
		}
		Section s = sections.get(key);
		if (s == null) {
			s = new Section();
			sections.put(key, s);
		}
		lastKey = key;
		last = s;
		return s;
	}

	static int index(BlockPos pos) {
		return (pos.getX() & 15) | (pos.getZ() & 15) << 4 | (pos.getY() & 7) << 8;
	}
}
