package com.vale.helperbot.path.moves;

import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.Candidate;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.PathStep;
import net.minecraft.core.BlockPos;

import java.util.List;

/** Into a neighbouring column (8 directions) without digging: walk, step up, jump up, or drop. */
final class WalkMove implements Move {
	@Override
	public void addSteps(Planner pf, BlockPos p, double cur, From from, List<Candidate> out) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (dx != 0 || dz != 0) {
					walkInto(pf, p, cur, dx, dz, out);
				}
			}
		}
	}

	private static void walkInto(Planner pf, BlockPos p, double cur, int dx, int dz, List<Candidate> out) {
		boolean diagonal = dx != 0 && dz != 0;
		BlockPos col = p.offset(dx, 0, dz);
		if (diagonal && !(columnOpen(pf, p.offset(dx, 0, 0)) && columnOpen(pf, p.offset(0, 0, dz)))) {
			return;
		}
		boolean entryClear = pf.passable(col) && pf.passable(col.above());
		int top = (int) Math.floor(cur + GameFacts.JUMP_HEIGHT);
		// Scan the whole window down: solid landings are capped by maxDrop below, water isn't.
		for (int y = top; y >= pf.origin().getY() - pf.limits().down(); y--) {
			BlockPos c = new BlockPos(col.getX(), y, col.getZ());
			double f = pf.floor(c);
			if (!Double.isNaN(f)) {
				double dy = f - cur;
				boolean intoWater = pf.water(c);
				if (dy > GameFacts.JUMP_HEIGHT || (dy < -GameFacts.STEP_HEIGHT && !entryClear)
						|| (diagonal && Math.abs(dy) > GameFacts.STEP_HEIGHT)
						|| !MoveRules.mayDrop(-dy, intoWater, pf.maxDrop())) {
					return;
				}
				PathStep.Type type;
				boolean swimming = intoWater || pf.water(p);
				double across = MoveRules.acrossOnFoot(swimming, pf.walkCost()), up = 0, down = 0;
				if (dy > GameFacts.STEP_HEIGHT) {
					// Going up a stair from its low side is two half steps, no jump: headroom for
					// standing up a block higher is enough. Anything else is jumped, and a jump arcs
					// higher than the ledge. (Stairs used to count as a jump too, so under a low
					// ceiling, a cellar staircase say, it could walk down but never back up.)
					boolean stair = !diagonal && LocalPathfinder.stairStep(pf.world(), c, dx, dz) && dy <= 1 + 1e-3;
					int headTop = (int) Math.floor(cur + (stair ? dy : GameFacts.JUMP_HEIGHT) + GameFacts.PLAYER_HEIGHT - 1e-4);
					for (int hy = p.getY() + 1; hy <= headTop; hy++) {
						if (!pf.passable(new BlockPos(p.getX(), hy, p.getZ()))) {
							return;
						}
					}
					type = PathStep.Type.ASCEND;
					up = jump(!stair);
				} else if (dy < -GameFacts.STEP_HEIGHT) {
					type = PathStep.Type.DESCEND;
					double drop = -dy;
					// Water breaks the fall, so only solid landings pay for damage. Starting in water it goes
					// down at swimming speed, not like a fall: charged as a fall, every block down under
					// water was planned 7 ticks short, and deep down the breath ran out before the plan's.
					down = (pf.water(p) ? Air.swimTicks(0, drop, 0) : GameFacts.fallTicks(drop)) + MoveRules.landing(drop, intoWater);
				} else {
					type = PathStep.Type.WALK;
				}
				out.add(new Candidate(new PathStep(type, p, c, List.of()), f, price(across, diagonal, up, down)));
				return;
			}
			if (!pf.passable(c) && y <= p.getY()) {
				return;
			}
		}
	}

	/**
	 * Walking into it, a step or a jump up into it, dropping into it: both cells clear (the head may be
	 * under water, walking along the bottom). In water at swimming speed (see walkInto); up at walking
	 * speed (a stair: up and across for one step's time); down, falling, by the rule walkInto drops by:
	 * onto something hard no further than the drop it may take, into water as far as it likes. (It
	 * used to say any fall at all would do, and down an open shaft 30 deep it was all but free: W21.)
	 */
	/** On level ground it steps on the diagonal too (see addSteps). */
	@Override
	public boolean diagonal() {
		return true;
	}

	@Override
	public double least(Least.Way way, Least.Cell feet, Least.Cell head, boolean wet, Least.Speeds v) {
		if (feet.solid() || head.solid()) {
			return Least.NONE;
		}
		double across = MoveRules.acrossOnFoot(feet.water, v.walk());
		// Across or up, on foot it ends on a floor (see walkInto): into a block with nothing under it, it's a
		// bridge laid (BuildMoves.Bridge) or a fall (down). It said it could walk on: over the sea, at a walk
		// for what's a swim, and in caves on through the air; the searches that ran out of nodes were short of
		// a way by that, among other things (SWIM_LIMIT 11.15). Straight up is still a walk: the trip estimate
		// climbs a column by it (see TravelEstimate#rise), where it means a level gone up some way or other.
		if (feet.overNothing() && way != Least.Way.UP && way != Least.Way.DOWN && way != Least.Way.ACROSS_DOWN && way != Least.Way.DIAGONAL_DOWN) {
			return Least.NONE;
		}
		return switch (way) {
			// (Up: a level of the way up out of a hole, as the trip estimate climbs a column; see TravelEstimate#rise.)
			case ACROSS, UP -> price(across, false, 0, 0);
			// Onto a floor a block up: a stair or a half step is across alone, and which it is the floors'
			// heights say, which the estimate doesn't see; no more than that, then.
			case ACROSS_UP -> price(across, false, jump(false), 0);
			// Down a block and across: the walk; the fall is priced by the blocks under this one it goes on
			// through (DOWN), each at the least a block of a long one. Into this one, nothing: a fall that ends
			// here takes a block's fall and more, but one that goes on far takes no more than that least a
			// block, this block too, and the estimate doesn't know which this is.
			case ACROSS_DOWN -> price(across, false, 0, 0);
			// On the diagonal the floors differ by no more than a half step (see walkInto), across alone.
			case DIAGONAL_UP, DIAGONAL_DOWN -> price(across, true, 0, 0);
			// (Into water: SwimMove's. Through here it falls at least this cell and all the open ones under it.)
			case DOWN -> feet.water || !MoveRules.mayDrop(feet.drop + 1, feet.landing != Least.Landing.HARD, v.maxDrop()) ? Least.NONE : v.fall();
		};
	}

	/**
	 * A step into the next column: across on foot ({@code across}, see MoveRules#acrossOnFoot), on the
	 * diagonal the root of 2 of it; going up, what that takes on top ({@link #jump}); going down, the fall
	 * and the landing. The one price of its steps, planned and estimated (see {@link #least}).
	 */
	static double price(double across, boolean diagonal, double up, double down) {
		return across * (diagonal ? Math.sqrt(2) : 1) + up + down;
	}

	/** Up onto the next column's floor, on top of going across: a jump's extra, or nothing for a stair or a half step. */
	static double jump(boolean jumped) {
		return jumped ? Estimates.Moves.ASCEND_EXTRA : 0;
	}

	/** On the diagonal, past a corner: the column it cuts, open two high (see {@link #columnOpen}). */
	@Override
	public boolean pastCorner(Least.Cell feet, Least.Cell head) {
		// Least.Cell#open is LocalPathfinder#isPassable, as Planner#passable asks it but for the blocks
		// the search keeps away from for now (see Avoided), which the estimate doesn't know: less, then.
		return feet.open && head.open;
	}

	/** Room to walk past on the diagonal: this cell and the one over it, open (water isn't: see {@link #pastCorner}). */
	private static boolean columnOpen(Planner pf, BlockPos pos) {
		return pf.passable(pos) && pf.passable(pos.above());
	}
}
