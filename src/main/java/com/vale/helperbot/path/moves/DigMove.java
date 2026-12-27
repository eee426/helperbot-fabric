package com.vale.helperbot.path.moves;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Moves that need mining first, standing: tunnel forward, dig a step up, dig a stair down (4 directions). */
final class DigMove implements Move {
	@Override
	public void tell(Recipe r, BlockPos p) {
		if (!r.mayDig()) {
			return;
		}
		for (Direction d : Direction.Plane.HORIZONTAL) {
			BlockPos t = p.relative(d), up = t.above(), down = t.below();
			// Tunnel forward.
			r.step().onto(t).dig(t).dig(up).walk(t).addDug();
			// Dig out a step and climb onto it.
			r.step().onto(up).dig(p.above(2)).dig(up).dig(up.above()).walk(up).addDug();
			// Dig a stair down.
			r.step().onto(down).dig(up).dig(t).by(t).dig(down).walk(down).addDug();
		}
		// Out of a dry mine, up through the roof into the water over it (the sea bed from below). With
		// the head in the air it may (see Guard#ofTheSea); once through it's swimming. It ends in the
		// roof's cell: that's water by then, as the world it plans on doesn't show, with water overhead
		// it goes on from there as from any other (see SwimMove).
		BlockPos head = p.above(), roof = head.above();
		r.step().noWater(head).water(roof.above()).noWater(roof).safe(roof)
				.dig(head).dig(roof).awaitWater().through(head).swimUp(roof).addDug();
		// Shut in under water: up through what's over its head.
		if (r.digsOut()) {
			r.step().dig(roof).swim(Stroke.UP).addDug();
		}
	}
}
