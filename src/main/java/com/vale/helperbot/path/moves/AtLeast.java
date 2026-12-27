package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Air;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The moves' recipes as the search's estimate reads them (see Recipe): the least a step can cost going into a
 * block, by what's in that block and the one over it, and on a step across and up or down one the third it goes
 * by (see Least.Way), which is all it sees. What it sees is as it is; what it
 * doesn't is at the best it can be: open, nothing to dig, a floor where one is needed. So it may say less than
 * a real step costs, never more: a move faster than the estimate knows would steer the search off ways that
 * are there, as the old trip estimate did under water.
 *
 * <p>Each move tells its steps once, out of nowhere in particular, and each step is taken apart into the
 * blocks it goes into (one, but for those that go through another on the way, see Recipe#through): a
 * {@link Leg} each, with what of the step is done there. A step costs what its legs do together, no more: a hole
 * through a floor into water is a block's fall and the rest of it. (A stair dug down was a block of tunnel and then one
 * dug down, to see all three blocks it digs; a block dug straight down could be had at the price of the second half.)
 *
 * <p>Each move used to say this for itself, by hand, next to its steps, and the two drifted apart: a stair
 * down was a fall of a block where planned, a long fall's least a block where estimated.
 */
final class AtLeast implements Recipe {
	/** Something a leg has in it: what it comes to at the least with these feet and head cells, and the third it goes by, standing so where it sets off; NONE if it can't be. */
	private interface Part {
		double least(Least.Cell feet, Least.Cell head, Least.Cell over, Least.Stance off, Least.Speeds v);
	}

	/** Into one block, by one way. */
	private record Leg(List<Part> parts) {
		double least(Least.Cell feet, Least.Cell head, Least.Cell over, Least.Stance off, Least.Speeds v) {
			double sum = 0;
			for (int i = 0; i < parts.size() && sum < Least.NONE; i++) {
				sum += parts.get(i).least(feet, head, over, off, v);
			}
			return sum;
		}
	}

	/** Whether a column whose corner a step on the diagonal cuts, with these feet and head cells, lets it by. */
	private interface Corner {
		boolean past(Least.Cell feet, Least.Cell head);
	}

	/** By way: what goes into a block so. Across, straight only: on the diagonal it's by {@link #DIAGONAL}, and the map has it at the root of 2. */
	private static final List<List<Leg>> LEGS = perWay();
	/** By way, the steps on the diagonal, each by its number in {@link #CORNERS}. */
	private static final List<List<Diagonal>> DIAGONAL = perWay();
	private static final List<Corner> CORNERS = new ArrayList<>();

	private record Diagonal(int corner, Leg leg) {
	}

	private static final BlockPos START = BlockPos.ZERO;

	static {
		for (Move m : Moves.ALL) {
			m.tell(new AtLeast(), START);
		}
		// A bit each in what the estimate keeps of them (see #diagonalInto): no more than an int has.
		if (CORNERS.size() > Integer.SIZE) {
			throw new IllegalStateException("more steps on the diagonal than bits: " + CORNERS.size());
		}
	}

	private static <T> List<List<T>> perWay() {
		List<List<T>> ways = new ArrayList<>();
		for (Least.Way ignored : Least.Way.values()) {
			ways.add(new ArrayList<>());
		}
		return ways;
	}

	// ---- what the estimate asks (see Moves)

	/** A block it's in itself, or goes by: open, or water. */
	static final Least.Cell OPEN = new Least.Cell(), WATER = new Least.Cell();

	static {
		OPEN.open = true;
		WATER.water = true;
	}

	/**
	 * Straight up it goes into the block its head is in, straight down its head goes into the one its feet are in:
	 * with a block there in the world, it was dug on the way, paid for going in there, and it's open by now, or
	 * water if that came in: the cheaper of the two. (Read as the world has it, there was no way down through the
	 * floor of a sealed cave into the water under it, W52, and none up a column of dirt, dug and built up block by
	 * block, but for a price up that no move has, TE19.)
	 */
	static double least(Least.Way way, Least.Cell feet, Least.Cell head, Least.Cell over, Least.Stance off, Least.Speeds v) {
		if (way == Least.Way.UP && feet.solid()) {
			return Math.min(least(way, OPEN, head, over, off, v), least(way, WATER, head, over, off, v));
		}
		if (way == Least.Way.DOWN && head.solid()) {
			return Math.min(least(way, feet, OPEN, over, off, v), least(way, feet, WATER, over, off, v));
		}
		double least = Least.NONE;
		List<Leg> legs = LEGS.get(way.ordinal());
		for (int i = 0; i < legs.size(); i++) {
			least = Math.min(least, legs.get(i).least(feet, head, over, off, v));
		}
		return least;
	}

	static int diagonalInto(Least.Way way, Least.Cell feet, Least.Cell head, Least.Stance off, Least.Speeds v) {
		int steps = 0;
		for (Diagonal d : DIAGONAL.get(way.ordinal())) {
			if (d.leg.least(feet, head, OPEN, off, v) < Least.NONE) {
				steps |= 1 << d.corner;
			}
		}
		return steps;
	}

	static int pastCorner(Least.Cell feet, Least.Cell head) {
		int steps = 0;
		for (int i = 0; i < CORNERS.size(); i++) {
			if (CORNERS.get(i).past(feet, head)) {
				steps |= 1 << i;
			}
		}
		return steps;
	}

	// ---- a step told

	/** One word of it, as it is in leg {@code at}; null: nothing to say there. */
	private interface Word {
		Part in(At at);
	}

	/** The leg that's looked at: the {@code i}th of {@code of}, into {@code cell} out of {@code from}. */
	private record At(int i, int of, BlockPos from, BlockPos cell) {
		boolean feet(BlockPos b) {
			return b.equals(cell);
		}

		boolean head(BlockPos b) {
			return b.equals(cell.above());
		}

		/** The one under it, known in part by the fall there is under it (see Least.Cell#drop). */
		boolean under(BlockPos b) {
			return b.equals(cell.below());
		}

		/** The third one it goes by, across and up or down one (see Least.Way). */
		boolean over(BlockPos b) {
			return way() == Least.Way.ACROSS_UP ? b.equals(from.above(2)) : way() == Least.Way.ACROSS_DOWN && b.equals(cell.above(2));
		}

		boolean last() {
			return i == of;
		}

		Least.Way way() {
			return Least.Way.of(Math.abs(cell.getX() - from.getX()) + Math.abs(cell.getZ() - from.getZ()), cell.getY() - from.getY());
		}
	}

	private List<Word> words;
	/** Blocks it digs, and in which leg each. */
	private List<BlockPos> dug;
	private List<Integer> dugIn;
	/** Where it goes: from the start, through what, to where. */
	private List<BlockPos> cells;
	private Corner corner;

	@Override
	public boolean mayDig() {
		return true;
	}

	@Override
	public boolean digsOut() {
		return false; // (that search goes by the way up to air, not by this: see LocalPathfinder#forAir)
	}

	@Override
	public boolean mayDigDown() {
		return true;
	}

	@Override
	public boolean mayBuild() {
		return true; // (whether it has blocks: see #lay, #pillar)
	}

	@Override
	public boolean inWater() {
		return true;
	}

	@Override
	public Recipe step() {
		words = new ArrayList<>();
		dug = new ArrayList<>();
		dugIn = new ArrayList<>();
		cells = new ArrayList<>(List.of(START));
		corner = null;
		return this;
	}

	private Recipe word(Word w) {
		words.add(w);
		return this;
	}

	private static Part must(Predicate<Least.Cell> so, boolean ofHead) {
		return (f, h, o, off, v) -> so.test(ofHead ? h : f) ? 0 : Least.NONE;
	}

	/** What must be so of a cell, where that's the feet's or the head's (no move says anything of the third but that it digs it). */
	private Recipe must(BlockPos c, Predicate<Least.Cell> so) {
		return word(at -> at.feet(c) ? must(so, false) : at.head(c) ? must(so, true) : null);
	}

	@Override
	public Recipe open(BlockPos c) {
		return must(c, x -> x.open);
	}

	@Override
	public Recipe water(BlockPos c) {
		// (Under a block, it's what a fall there ends in; over one, see Least.Cell#underWater.)
		return word(at -> at.feet(c) ? must(x -> x.water, false) : at.head(c) ? must(x -> x.water, true)
				: at.under(c) ? must(x -> x.drop == 0 && x.landing != Least.Landing.HARD, false)
				: at.head(c.below()) ? must(x -> x.underWater, true) : null);
	}

	@Override
	public Recipe noWater(BlockPos c) {
		return must(c, x -> !x.water);
	}

	@Override
	public Recipe floor(BlockPos c) {
		return must(c, x -> !x.overNothing());
	}

	@Override
	public Recipe noFloor(BlockPos c) {
		return this; // (with one it's walked, which is less)
	}

	@Override
	public Recipe safe(BlockPos c) {
		return this;
	}

	@Override
	public Recipe onto(BlockPos c) {
		return must(c, x -> x.drop == 0 && x.landing != Least.Landing.WATER);
	}

	@Override
	public Recipe dig(BlockPos b) {
		int leg = cells.size();
		dug.add(b);
		dugIn.add(leg);
		return word(at -> {
			if (at.over(b) && at.i == leg) {
				return (f, h, o, off, v) -> o.water ? Least.NONE : Least.dig(o, off.headUnder());
			}
			boolean feet = at.feet(b);
			if (!feet && !at.head(b) || at.i < leg) {
				return null;
			}
			if (at.i > leg) {
				return must(x -> x.clear() || x.dig < Least.NONE, !feet); // (paid for in that one)
			}
			// (Water's no block to dig, nor open: under it nothing's tunnelled into from beside. The sea bed's top once
			// was, "from the dry", and the search went through a million cells of sea under an island, W66.)
			return (f, h, o, off, v) -> {
				Least.Cell c = feet ? f : h;
				return c.water ? Least.NONE : Least.dig(c, off.headUnder());
			};
		});
	}

	@Override
	public Recipe lay(BlockPos b) {
		int leg = cells.size();
		return word(at -> at.i != leg ? null : (f, h, o, off, v) -> v.canBuild() ? MoveTimes.LAY + Estimates.Moves.BLOCK_USED : Least.NONE);
	}

	@Override
	public Recipe awaitWater() {
		return this; // (its feet may be in water already, and nothing to wait for)
	}

	@Override
	public Recipe through(BlockPos c) {
		cells.add(c);
		return this;
	}

	@Override
	public Recipe by(BlockPos c) {
		return this;
	}

	@Override
	public Recipe onFoot(int dx, int dz) {
		BlockPos t = START.offset(dx, 0, dz);
		boolean diagonal = dx != 0 && dz != 0;
		corner = diagonal ? (f, h) -> f.open && h.open : null;
		// Onto a floor a block up or down it's a stair or a half step, across alone, or a jump, a fall, or too high:
		// the floors' heights say which, where both are known. Where they aren't, it's across alone.
		// Off an edge: the way across, if it may drop so far (as down the column: see below); the fall is by the
		// blocks under that one it goes on through, each at the least a block of a long one. Into this one, nothing:
		// one that goes on far takes no more than that least a block, this one too. (Whatever was under it, it was a
		// way: at a slant, a block across and a block down, it glided down through the open air, off any cliff, TE20.)
		// (It said it could walk on into a block with nothing under it: over the sea, at a walk for what's a swim,
		// and in caves on through the air; the searches that ran out of nodes were short of a way by that, among
		// other things, SWIM_LIMIT 11.15.)
		for (int dy = 1; dy >= -1; dy--) {
			int up = dy;
			double far = diagonal && dy != 0 ? Math.sqrt(2) : 1;
			leg(new At(1, 1, START, t.above(dy)), List.of(at -> (f, h, o, off, v) -> {
				if (up < 0 ? !mayFallThrough(f, v) : f.overNothing()) {
					return Least.NONE;
				}
				double across = MoveRules.acrossOnFoot(f.water, v.walk()), rise = up + f.floor;
				if (Double.isNaN(rise) || !off.atBottom()) {
					return across * far;
				}
				// (A jump, or off an edge: past the third one too, and digging it is another move's.)
				if (rise > GameFacts.JUMP_HEIGHT || Math.abs(rise) > GameFacts.STEP_HEIGHT && (diagonal || up != 0 && !o.open)) {
					return Least.NONE;
				}
				return across * far + MoveTimes.rise(rise, across);
			}));
		}
		// Falling on down the column, by the rule it drops by: onto something hard no further than it may, into
		// water as far as it likes. (It used to say any fall at all would do, and down an open shaft 30 deep it
		// was all but free: W21.) What a fall into water ends with: see #fall.
		if (!diagonal) {
			leg(new At(1, 1, t, t.below()), List.of(at -> (f, h, o, off, v) -> f.takesFeet() && !f.water && mayFallThrough(f, v) ? v.fall() : Least.NONE));
		}
		cells = List.of();
		return this;
	}

	/** Into {@code f} from a block up, and on down to what's under it: no further than it may drop. */
	private static boolean mayFallThrough(Least.Cell f, Least.Speeds v) {
		return !f.open || MoveRules.mayDrop(f.drop + 1, f.landing != Least.Landing.HARD, v.maxDrop());
	}

	@Override
	public Recipe walk(BlockPos to) {
		int up = to.getY() - START.getY();
		cells.add(to);
		// Through a cell on the way it's the way across, on foot at the quickest; the rest is the last one's.
		return word(at -> (f, h, o, off, v) -> {
			if (!at.last()) {
				return v.walk();
			}
			// (Up from somewhere in its cell, not the bottom: off a slab it may be a half step.)
			double across = MoveRules.acrossOnFoot(f.water, v.walk());
			return across + (up > 0 && !off.atBottom() ? 0 : MoveTimes.rise(up, across)) - (at.of - 1) * v.walk();
		});
	}

	@Override
	public Recipe swim(Stroke s) {
		cells.add(s.from(START));
		corner = s.dx() != 0 && s.dz() != 0 ? (f, h) -> f.clear() && h.clear() : null;
		// Where it sets off taken as under water, the best it can be; where it goes, only with the head in water
		// too (at the top it can't sprint).
		return word(at -> (f, h, o, off, v) -> f.water || f.low ? s.ticks(MoveRules.sprintSwims(v.mayRun(), true, h.water)) : Least.NONE);
	}

	@Override
	public Recipe swimUp(BlockPos to) {
		cells.add(to);
		return word(at -> (f, h, o, off, v) -> Stroke.ticks(0, 1, 0, MoveRules.sprintSwims(v.mayRun(), true, true)));
	}

	@Override
	public Recipe fall(BlockPos to) {
		int blocks = START.getY() - to.getY();
		cells.add(to);
		// No block of it is quicker than the first off an edge: that for each it goes through, the rest for the last.
		return word(at -> (f, h, o, off, v) -> {
			double block = MoveTimes.off(1, v.walk());
			if (!at.last()) {
				return block;
			}
			// (Its feet in water where it sets off: the head's cell here, or the one over where this leg does.)
			boolean swims = at.head(START) ? h.water : at.from.above().equals(START) && off.headUnder();
			double all = swims ? Air.swimTicks(0, blocks, 0) : MoveTimes.down(f.water ? blocks - 1 : blocks);
			return all - (at.of - 1) * block;
		});
	}

	@Override
	public Recipe pillar() {
		cells.add(START.above());
		return word(at -> (f, h, o, off, v) -> v.canBuild() && !(f.drop == 0 && f.landing == Least.Landing.WATER)
				? MoveTimes.PILLAR + Estimates.Moves.BLOCK_USED : Least.NONE);
	}

	@Override
	public void addDug() {
		List<BlockPos> digs = dug;
		List<Integer> in = dugIn;
		word(at -> {
			// All it digs is seen, and there's nothing to dig: it's another move's.
			for (int i = 0; i < digs.size(); i++) {
				BlockPos b = digs.get(i);
				if (in.get(i) < at.i || !at.feet(b) && !at.head(b) && !at.under(b) && !at.over(b)) {
					return null;
				}
			}
			return (f, h, o, off, v) -> {
				for (BlockPos b : digs) {
					if (at.feet(b) ? f.solid() : at.head(b) ? h.solid() : at.over(b) ? o.solid() : !f.overNothing()) {
						return 0;
					}
				}
				return Least.NONE;
			};
		});
		add();
	}

	@Override
	public void add() {
		for (int i = 1; i < cells.size(); i++) {
			leg(new At(i, cells.size() - 1, cells.get(i - 1), cells.get(i)), words);
		}
	}

	private void leg(At at, List<Word> words) {
		int dx = at.cell.getX(), dz = at.cell.getZ();
		if (dx < 0 || dz < 0 || dz > dx) {
			return; // (the same in every direction: told once)
		}
		List<Part> parts = new ArrayList<>();
		// There's room where it goes: clear, or dug by then. (Its own two blocks where it sets off: it's in them.)
		if (!dugBy(at, at.cell)) {
			parts.add(must(Least.Cell::takesFeet, false));
		}
		if (!dugBy(at, at.cell.above()) && !at.head(START)) {
			parts.add(must(Least.Cell::clear, true));
		}
		for (Word w : words) {
			Part p = w.in(at);
			if (p != null) {
				parts.add(p);
			}
		}
		Leg leg = new Leg(List.copyOf(parts));
		Least.Way way = at.way();
		if (dx != 0 && dz != 0) {
			DIAGONAL.get(way.ordinal()).add(new Diagonal(corner(), leg));
		}
		if (dx == 0 || dz == 0 || way != Least.Way.ACROSS) {
			LEGS.get(way.ordinal()).add(leg);
		}
	}

	private boolean dugBy(At at, BlockPos b) {
		int i = dug.indexOf(b);
		return i >= 0 && dugIn.get(i) <= at.i;
	}

	/** This step's corner's number. */
	private int corner() {
		int i = CORNERS.indexOf(corner);
		if (i < 0) {
			i = CORNERS.size();
			CORNERS.add(corner);
		}
		return i;
	}
}
