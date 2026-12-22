package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Moves that place a block: bridge forward, pillar up. Open rules and blocks in the bag only. */
final class BuildMoves {
	private BuildMoves() {
	}

	/**
	 * Place a block in front, below foot level, and walk onto it (over a gap or water).
	 *
	 * <p>No "is there something to place against" check: we only get here standing on a full block,
	 * and the new block goes right next to it.
	 */
	static final class Bridge implements Move {
		@Override
		public void tell(Recipe r, BlockPos p) {
			if (!r.mayBuild()) {
				return;
			}
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos t = p.relative(d);
				r.step().open(t).open(t.above()).noFloor(t).safe(t).lay(t.below()).walk(t).add(PathStep.Type.WALK);
			}
		}
	}

	/** Jump and place a block under ourselves. */
	static final class Pillar implements Move {
		@Override
		public void tell(Recipe r, BlockPos p) {
			if (!r.mayBuild()) {
				return;
			}
			BlockPos up = p.above();
			// (open: not where it's steering round either. A player standing in it, which no plan
			// sees, refused the block every time; the step went on the list after three, and the next
			// plan, not looking, put it there again: it jumped on the spot till the player moved.)
			r.step().open(up).safe(up).dig(up.above()).pillar().add(PathStep.Type.PILLAR);
		}
	}
}
