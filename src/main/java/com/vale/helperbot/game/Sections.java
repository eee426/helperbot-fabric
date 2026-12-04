package com.vale.helperbot.game;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.util.function.Predicate;

/**
 * A chunk's blocks, read section by section (16 cubed) the way the game stores them: far faster
 * than asking the world block by block, for copying a stretch of the world (see Snapshot) and for
 * scanning chunks (see BlockScanner). How the game stores a section changes between versions.
 */
public final class Sections {
	private Sections() {
	}

	/** One section's blocks, copied: safe to read off the server thread whatever the world does meanwhile. */
	public static final class Copy {
		private final PalettedContainer<BlockState> states;

		private Copy(PalettedContainer<BlockState> states) {
			this.states = states;
		}

		/** The block at this place in the section (only the low 4 bits of each count). */
		public BlockState get(int x, int y, int z) {
			return states.get(x & 15, y & 15, z & 15);
		}
	}

	/** Copies of {@code count} sections of a loaded chunk, from section Y {@code from} up: null for one that's all air. */
	public static Copy[] copy(LevelChunk chunk, int from, int count) {
		Copy[] out = new Copy[count];
		LevelChunkSection[] all = chunk.getSections();
		for (int s = 0; s < count; s++) {
			LevelChunkSection section = all[chunk.getSectionIndexFromSectionY(from + s)];
			if (!section.hasOnlyAir()) {
				out[s] = new Copy(section.getStates().copy());
			}
		}
		return out;
	}

	/** How many sections the chunk has, bottom (index 0) to top. */
	public static int count(LevelChunk chunk) {
		return chunk.getSections().length;
	}

	/** The lowest Y of the section at this index. */
	public static int baseY(LevelChunk chunk, int index) {
		return chunk.getSectionYFromSectionIndex(index) << 4;
	}

	/** False only if the section surely holds nothing that matches (all air, or nothing in its palette does). */
	public static boolean mayHold(LevelChunk chunk, int index, Predicate<BlockState> match) {
		LevelChunkSection section = chunk.getSections()[index];
		return !section.hasOnlyAir() && section.maybeHas(match);
	}

	/** The block at this place in the section at this index (0 to 15 each). */
	public static BlockState get(LevelChunk chunk, int index, int x, int y, int z) {
		return chunk.getSections()[index].getBlockState(x, y, z);
	}
}
