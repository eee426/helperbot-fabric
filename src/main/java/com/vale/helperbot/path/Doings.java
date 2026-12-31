package com.vale.helperbot.path;

import com.vale.helperbot.game.Digging;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.guard.Placement;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.path.moves.MoveRules;
import com.vale.helperbot.path.moves.MoveTimes;
import com.vale.helperbot.path.moves.OnFoot;
import com.vale.helperbot.path.moves.Recipe;
import com.vale.helperbot.path.moves.Stroke;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * A step's doings gone through in order, each in the world the one before left ({@link LocalPathfinder#here}): the one place
 * that says whether they can be done, what they take and what comes of them (see Recipe). By the world as it
 * was before the route, a floor it has dug out would still be there to stand on, and its own tunnel rock to dig
 * again. One, used again for each step.
 */
final class Doings implements Recipe {
	private final LocalPathfinder search;
	private final Inventory inventory;
	/** What it lays (see BuildingBlocks#next). */
	private final BlockState laid;
	/** How many times slower it digs with its eyes in water (see Digging#under). */
	private final double slowerUnder;
	private final Predicate<BlockPos> swimmable; // (Foothold#canBeIn, less what it's steering round)
	private static final double ROOT2 = Math.sqrt(2);

	/** The node whose steps are being worked out, and the world there. */
	private Node at;
	private AfterRoute there;
	/** There: the feet in water, the head out of it, and how much slower it digs (see Air#digPenalty). */
	private boolean wetThere, dryThere;
	private double slower;
	/** There: not in a protected chunk (in one it's a ghost, it may go through but not dig or build), and firm on its feet. */
	private boolean mayActThere, firmThere;

	/** The steps told that can be done. */
	List<Candidate> out;
	/** What's done so far, the last of it (see Doing). */
	private Doing last;
	/** It dug something. */
	boolean dug;
	/** Where it has got to, and its feet's height there. */
	private BlockPos pos;
	private double floor;
	private double cost, ticks, inPlace, breath;
	/** Health it has cost, landing. */
	private int hurt;
	/** The head is out of the water where it sets off, by now. */
	boolean dry;
	/** Something in it can't be done: the rest needn't be looked at. */
	boolean refused;
	/** The cell it goes through on the way, if it does; for the check against the estimate. */
	private BlockPos via;
	/** Turned down a drop it would take with more health, in any step so far (see LocalPathfinder#tellSeen). */
	boolean shortOfHealth;

	Doings(LocalPathfinder search, Inventory inventory) {
		this.search = search;
		this.inventory = inventory;
		this.laid = BuildingBlocks.next(inventory);
		this.slowerUnder = 1 / Digging.of(inventory).under();
		this.swimmable = c -> search.passable(c) || Foothold.isOpenWater(search.here, c);
	}

	/**
	 * What it can do from {@code node}, standing or afloat there: dig, build. What's asked from now on is of
	 * the world there ({@link LocalPathfinder#here}).
	 */
	void stance(Node node) {
		at = node;
		search.here = there = search.worldAt(node);
		dryThere = !Air.headUnder(there, node.pos);
		BlockPos p = node.pos;
		double cur = node.floor;
		boolean feetWet = BlockTable.water(search.here, p);
		// Digging down and building take something under the feet, at the height they're at: sinking through water it
		// passes over a floor's height with none there, and would bridge from there against nothing till it drowned (W69).
		boolean standing = BodyBox.stands(search.here, p, cur);
		// Still in the water where it is, it may dig sideways as it always could from there (what
		// it may mine is the hand's gate's to say: see Guard); only building and digging down need the floor.
		wetThere = feetWet;
		slower = Air.digPenalty(feetWet, standing);
		// (In a protected chunk it's a ghost: it can pass through, but not dig or build from there.)
		mayActThere = !ProtectionZones.isProtected(search.level, p);
		firmThere = standing;
	}

	@Override
	public boolean mayDig() {
		return mayActThere && (firmThere || wetThere);
	}

	@Override
	public boolean mayDigDown() {
		return mayActThere && firmThere;
	}

	@Override
	public boolean digsOut() {
		return search.digOut;
	}

	@Override
	public boolean mayBuild() {
		return mayActThere && firmThere && search.canBuild;
	}

	@Override
	public boolean inWater() {
		return wetThere || BlockTable.water(there, at.pos.above());
	}

	@Override
	public Recipe step() {
		return start();
	}

	@Override
	public Recipe open(BlockPos c) {
		refused = refused || !search.passable(c);
		return this;
	}

	@Override
	public Recipe water(BlockPos c) {
		refused = refused || !BlockTable.water(search.here, c);
		return this;
	}

	@Override
	public Recipe noWater(BlockPos c) {
		refused = refused || BlockTable.water(search.here, c);
		return this;
	}

	@Override
	public Recipe floor(BlockPos c) {
		refused = refused || Double.isNaN(search.floor(c));
		return this;
	}

	@Override
	public Recipe noFloor(BlockPos c) {
		refused = refused || !Double.isNaN(search.floor(c));
		return this;
	}

	@Override
	public Recipe safe(BlockPos c) {
		refused = refused || search.nearLava(c);
		return this;
	}

	@Override
	public Recipe onto(BlockPos c) {
		refused = refused || !Foothold.isSupport(search.here, c.below()) || search.nearLava(c);
		return this;
	}

	Doings start() {
		search.here = there;
		last = null;
		dug = false;
		pos = at.pos;
		floor = at.floor;
		cost = ticks = inPlace = 0;
		hurt = 0;
		breath = Math.max(0, at.air);
		dry = dryThere;
		refused = false;
		via = null;
		return this;
	}

	/** So long where it sets off, its head out of the water or not. */
	private void stay(double t, boolean breathes) {
		ticks += t;
		breath = breathes ? Math.min(search.air.full(), breath + search.air.refill() * t) : breath - t;
		inPlace = ticks;
	}

	@Override
	public Recipe through(BlockPos c) {
		via = c;
		return by(c);
	}

	/** (Not by, through or into a cell a step into it just kept failing: whatever moves there, see Avoided.) */
	@Override
	public Recipe by(BlockPos c) {
		refused = refused || search.avoid.givenUp(c.asLong());
		return this;
	}

	private void did(Doing.Kind kind, BlockPos b, double t) {
		last = new Doing(kind, b, t, last);
	}

	/** Goes there, by {@code how}. */
	private Recipe go(Doing.Kind how, BlockPos to, double toFloor, double t) {
		did(how, how == Doing.Kind.PILLAR ? pos : to, t);
		pos = to;
		floor = toFloor;
		cost += t;
		ticks += t;
		return this;
	}

	/**
	 * If it may be dug, it's dug, and the next is judged by the world that leaves. Were all of a step's blocks
	 * judged by the world before the first, the rest would be planned and then refused half way, once the first
	 * lets water in (DW2). The gate (see Guard#ofTheSea): not with the head under water, but to get out of
	 * where it's shut in.
	 */
	@Override
	public Recipe dig(BlockPos b) {
		if (refused || search.passable(b) || search.here != there && BlockTable.water(search.here, b) && !BlockTable.water(there, b)) {
			return this; // (open, or was before this step let the water in)
		}
		BlockState state = search.here.getBlockState(b);
		int mine = search.reachOnly || !MoveRules.mayDig(!dry, Guard.ofTheSea(state), search.digOut) ? -1 : search.breakTicks(b);
		BlockPos top = mine < 0 ? b : AfterRoute.topFalling(search.here, b);
		if (mine < 0 || !search.digOut && !top.equals(b) && search.here.floodedBefore(b, at.pos)) {
			refused = true; // (or the rest of what comes down would be dug with the head under)
			return this;
		}
		// Sand or gravel overhead falls into the gap, one block after another: each must be dug too.
		double slow = dry ? slower : slower * slowerUnder;
		double t = slow == 1 ? mine : search.mining(search.here, b, state, slow), wear = wear(b);
		for (BlockPos c = b.above(); c.getY() <= top.getY(); c = c.above()) {
			int more = search.mining(search.here, c, search.here.getBlockState(c), slow);
			t += more == Integer.MAX_VALUE ? 0 : more;
			wear += wear(c);
		}
		cost += t * search.mode.digCostFactor + wear + Guard.breakRiskCost(search.here, b);
		stay(t, at.back == 0 && dry);
		gone(b, top, t);
		return this;
	}

	/** {@code b} is out, and what stood on it up to {@code top}. */
	void gone(BlockPos b, BlockPos top, double t) {
		did(Doing.Kind.DIG, b, t);
		dug = true;
		search.here = search.here.dug(b, top, at.pos);
		dry = !Air.headUnder(search.here, at.pos);
	}

	@Override
	public Recipe lay(BlockPos b) {
		if (refused || !Placement.allowed(search.here, b, Placement.Kind.BUILD)) {
			refused = true;
			return this;
		}
		stay(MoveTimes.LAY, at.back == 0 && dry);
		cost += MoveTimes.LAY;
		did(Doing.Kind.LAY, b, MoveTimes.LAY);
		return laid(b);
	}

	private Recipe laid(BlockPos b) {
		cost += Estimates.Moves.BLOCK_USED;
		search.here = search.here.with(b, laid);
		return this;
	}

	@Override
	public Recipe awaitWater() {
		if (refused) {
			return this;
		}
		double t = 0;
		if (!wetThere) {
			// Into the cell dug over the head, the head's, the feet's; it moves the tick it's there.
			double toHead = 2 * GameFacts.WATER_FLOWS - 1;
			stay(toHead, true);
			stay(GameFacts.WATER_FLOWS, false);
			t = toHead + GameFacts.WATER_FLOWS;
			cost += t;
		}
		did(Doing.Kind.AWAIT_WATER, pos, t);
		return this;
	}

	/** (Of the whole window down: onto something hard no further than it may drop, into water as far as it likes.) */
	@Override
	public Recipe onFoot(int dx, int dz) {
		refused = refused || !beside.into(around, at.pos, floor, dx, dz);
		return refused ? this : walk(beside.to, beside.feet);
	}

	private final OnFoot beside = new OnFoot();

	/** The world there, as far as this search knows. */
	private final OnFoot.Around around = new OnFoot.Around() {
		@Override
		public BlockGetter level() {
			return search.here;
		}

		@Override
		public double floor(BlockPos c) {
			return search.floor(c);
		}

		@Override
		public boolean passable(BlockPos c) {
			return search.passable(c);
		}

		/** (On the health it has left by now.) */
		@Override
		public boolean mayDrop(double blocks, BlockPos to) {
			boolean water = BlockTable.water(search.here, to), may = MoveRules.mayDrop(blocks, water, search.mode.maxDropFor(at.spare));
			shortOfHealth |= !may && MoveRules.mayDrop(blocks, false, search.mode.maxDrop);
			return may;
		}

		@Override
		public int lowest() {
			return search.origin.getY() - search.limits().down();
		}
	};

	@Override
	public Recipe walk(BlockPos to) {
		return refused ? this : walk(to, to.getY());
	}

	private Recipe walk(BlockPos to, double toFloor) {
		int dx = to.getX() - pos.getX(), dz = to.getZ() - pos.getZ();
		double across = across(to), dy = toFloor - floor, t = dx != 0 && dz != 0 ? across * ROOT2 : across;
		if (dy < -GameFacts.STEP_HEIGHT && wetThere) {
			// Starting in water it goes down at swimming speed, not like a fall: as a fall, each block would be
			// planned 7 ticks short, and deep down the breath would run out before the plan's.
			t += Air.swimTicks(0, -dy, 0);
		} else if (dy <= GameFacts.STEP_HEIGHT || !MoveRules.climbsStair(search.here, to, dx, dz, dy)) {
			t += MoveTimes.rise(dy, across);
		}
		if (!BlockTable.water(search.here, to)) { // (water breaks the fall)
			int lost = MoveRules.hurt(-dy);
			hurt += lost;
			cost += lost * Estimates.Moves.HEALTH_POINT; // what it's loath to, not time
		}
		return go(Doing.Kind.WALK, to, toFloor, t);
	}

	/** A block across on foot, the first half in this cell and the second in the next. Into water that was there before it's all charged as a swim, as the estimate has it. */
	private double across(BlockPos to) {
		if (wetThere || BlockTable.water(there, to)) {
			return MoveRules.acrossOnFoot(true, search.walkCost);
		}
		return search.here != there && BlockTable.water(search.here, to) ? (search.walkCost + MoveRules.acrossOnFoot(true, search.walkCost)) / 2 : search.walkCost;
	}

	@Override
	public Recipe swim(Stroke s) {
		BlockPos c = s.from(at.pos);
		double f;
		if (!BlockTable.water(search.here, c) || !s.pastCorners(at.pos, swimmable) || Double.isNaN(f = search.floor(c))) {
			refused = true;
			return this;
		}
		return swim(c, f);
	}

	@Override
	public Recipe swimUp(BlockPos to) {
		return refused ? this : swim(to, Foothold.swimHeight(search.here, to));
	}

	private Recipe swim(BlockPos to, double toFloor) {
		boolean under = search.here == there ? wetThere && !dryThere : Air.submerged(search.here, pos);
		boolean sprint = under && MoveRules.sprintSwims(search.sprintSwim(), true, Air.submerged(search.here, to));
		return go(Doing.Kind.SWIM, to, toFloor, Stroke.ticks(to.getX() - pos.getX(), to.getY() - pos.getY(), to.getZ() - pos.getZ(), sprint));
	}

	@Override
	public Recipe fall(BlockPos to) {
		if (refused) {
			return this;
		}
		double toFloor = BlockTable.water(search.here, to) ? Foothold.swimHeight(search.here, to) : to.getY(), block = Air.swimTicks(0, 1, 0), t;
		// In water it goes down at swimming speed, not like a fall; and so through what was ice. Into water
		// it's there once it's in, but for a block of it to stand in, down on its bottom.
		boolean ice = Air.melts(there, via != null ? via : to), wet = BlockTable.water(there, to);
		if (wetThere) {
			t = Air.swimTicks(0, floor - toFloor, 0);
		} else {
			t = ice ? 1 + (via != null ? block : 0) : MoveTimes.down(wet ? floor - to.getY() - 1 : floor - toFloor);
			t += (wet || ice && via == null) && Air.standsIn(search.here, to) ? block : 0;
		}
		return go(Doing.Kind.FALL, to, toFloor, t);
	}

	@Override
	public Recipe pillar() {
		// (Not in water, what a dig has let in by now neither.)
		if (refused || BlockTable.water(search.here, pos) || !Placement.allowed(search.here, pos, Placement.Kind.BUILD)) {
			refused = true;
			return this;
		}
		laid(pos);
		return go(Doing.Kind.PILLAR, pos.above(), pos.getY() + 1, MoveTimes.PILLAR);
	}

	@Override
	public void add() {
		if (!refused && !search.avoid.givenUp(pos.asLong())) {
			Candidate c = sum();
			out.add(c);
			if (LocalPathfinder.CHECK_ESTIMATE) {
				checkStep(c, via);
			}
		}
		search.here = there;
	}

	@Override
	public void addDug() {
		refused |= !dug;
		add();
	}

	Candidate sum() {
		return new Candidate(new PathStep(at.pos, pos, last), floor, cost, ticks, inPlace, breath, hurt, search.here);
	}

	/** Tool wear of digging this cell (a preference, not time: see {@link BreakTimes#wearCost}). */
	private double wear(BlockPos pos) {
		BlockState state = search.here.getBlockState(pos);
		return wearCache.computeIfAbsent(state, s -> BreakTimes.wearCost(inventory, s));
	}

	private final java.util.Map<BlockState, Double> wearCache = new java.util.HashMap<>();

	/**
	 * With the estimate check on: a step against what the cost map says of it, block by block ({@code via}, if it
	 * goes through one). More is the two readings of its recipe not saying the same (see moves/AtLeast), or
	 * something of the step the estimate doesn't see, and takes for better than it is. Only in the world as it
	 * was, which is all the map knows.
	 */
	private void checkStep(Candidate c, BlockPos via) {
		if (search.map == null || there.changes != null || search.ahead != null || search.reachOnly || overs >= 3) {
			return;
		}
		BlockPos a = c.step().from(), to = c.step().to();
		List<BlockPos> cells = new ArrayList<>();
		cells.add(a);
		if (via != null) {
			cells.add(via);
		} else if (to.getX() != a.getX() || to.getZ() != a.getZ()) {
			for (int y = a.getY() - 1; y > to.getY(); y--) {
				cells.add(new BlockPos(to.getX(), y, to.getZ())); // (falling)
			}
		}
		cells.add(to);
		double said = 0;
		for (int i = 1; i < cells.size(); i++) {
			said += search.map.step(cells.get(i - 1), cells.get(i));
		}
		if (said > c.cost() * (1 + 1e-6) + 1e-6) {
			overs++;
			com.vale.helperbot.HelperBot.LOGGER.warn("HCHECK step over: {} from {} by {}: said {}, it takes {}, digs {}", c.step().name(), a.toShortString(),
					cells.subList(1, cells.size()), String.format(java.util.Locale.ROOT, "%.2f", said), String.format(java.util.Locale.ROOT, "%.2f", c.cost()), c.step().toBreak());
		}
	}

	private int overs;
}
