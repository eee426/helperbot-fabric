package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

import java.util.List;

/**
 * Where a path may end. It's asked about many cells during a search, which may run on another
 * thread on a copy of the world ({@link Snapshot}): read blocks only through {@code world}, and
 * take anything else it needs (where a mob or player is) when it's made, not while it's asked.
 */
@FunctionalInterface
public interface PathGoal {
	/**
	 * Does the path end well with the feet in this cell, at {@code floor}: the height the plan has the
	 * feet at there, or for the cell the bot is in, where it really is. NaN: not known, the cell's
	 * floor in the world as it is (see {@link #floorAt}).
	 *
	 * <p>It's the one way to ask, so that every goal has the plan's height in hand. A goal that looks
	 * for itself where the feet would be, in the world as it is now, gets the cells wrong that the
	 * route changes: one it stands in only once it has laid a block under it, or dug it out, isn't
	 * one at all now. Picking up went by the world like that, and an item up a tree, with nowhere by
	 * it to stand but on a pillar, was searched for to the end and left. A goal that's about where it
	 * is, not how high (near a player, out of a protected chunk), takes the floor and leaves it.
	 */
	boolean test(BlockGetter world, BlockPos feet, double floor);

	/** The same, the height not known. */
	default boolean test(BlockGetter world, BlockPos feet) {
		return test(world, feet, Double.NaN);
	}

	/**
	 * Where it holds ({@link #test}), is the trip over there, or is it only somewhere to stop on the way,
	 * the rest still to go (see {@link #orAlso}: out of a protected area on the way through it)? The
	 * estimate check counts what's left past a stop as the estimate says there (see
	 * LocalPathfinder#checkEstimate): taken for nothing, every way through a protected area was "over"
	 * by just that (Z7: 71.28 over, the estimate where it came out 71.3).
	 */
	default boolean done(BlockGetter world, BlockPos feet, double floor) {
		return test(world, feet, floor);
	}

	/**
	 * Where the feet are in that cell, for a goal: the plan's height if it gave one, else the cell's
	 * floor as the world has it now (NaN if it can't stand there now). The one place that decides it.
	 */
	static double floorAt(BlockGetter world, BlockPos feet, double floor) {
		return Double.isNaN(floor) ? Foothold.floorHeight(world, feet) : floor;
	}

	/**
	 * What to mine from there, standing still, for the goal to hold: what's between the eye and a
	 * buried block (see MineSpot#reachGoal). For a goal of many targets (see {@link #anyOf}) that's one for
	 * each that could be had from there: which of them may be dug, and which takes least, is the search's to
	 * say. It holds them to every rule a dig on the way is held to, and a route that ends there hands the
	 * blocks over with it (see LocalPathfinder.Result#work): whoever the goal is for mines them, the route
	 * doesn't. Empty: no such work makes it the goal from there.
	 */
	default List<Clearing> toClear(BlockGetter world, BlockPos feet, double floor) {
		return List.of();
	}

	/** Blocks to mine, in that order, for {@code goal} to hold (see {@link #toClear}). */
	record Clearing(PathGoal goal, List<BlockPos> blocks) {
	}

	/**
	 * Where it holds: how many ticks longer what it goes there for takes from there than from the best
	 * place (mining afloat, five times slower than on its feet: see MineSpot#reachGoal; or, one of many, what it takes
	 * there over the least any of them does: see {@link #withLeft}). The search goes
	 * on past such a place as long as that's worth it. Left out, in reach was as good as any: in a pit it
	 * had dug by a pond and that had filled, it dug afloat, 90 ticks a block, the dry ground two steps
	 * off, till the order ran out of time (F2).
	 */
	default double extraWork(BlockGetter world, BlockPos feet, double floor) {
		return 0;
	}

	/** What has to be in reach of what for it to hold, if it goes by that (see InReach); null: it doesn't, and says itself how far off it holds. */
	default InReach inReach() {
		return null;
	}

	/**
	 * How far from the target (in blocks, from where it's measured, see {@link #measuredFrom}, to the
	 * feet: the middle of their cell across, at the floor) it may hold already: the
	 * reach of a hand, a sword, a pickup box. The search's estimate counts what's left to there, not to the
	 * target itself (see BlockMap): to a buried block, from where it can be mined with no more digging,
	 * the last few blocks were priced as dug, and the search was pushed into digging its way up to it
	 * (RB1: bits of dirt a few blocks off by routes of 14 and 19 steps, out of time). It may say less than
	 * it is, never more. 0: at the target's cell (or nothing said).
	 */
	default double reach() {
		InReach in = inReach();
		return in == null ? 0 : in.reach();
	}

	/**
	 * Where else it may hold, besides within its reach of the target: blocks across from {@code feet}
	 * to the nearest such place, at the least (infinite: nowhere else, the default; 0: anywhere, as
	 * far as anyone can say beforehand). The search's estimate is the cheaper of the way to the target
	 * (see BlockMap) and this many blocks at the cheapest a block across goes for (see
	 * LocalPathfinder#heuristic), so it says no more than the way to either. A goal that holds anywhere
	 * that will do (anywhere to breathe), or also somewhere else (out of a protected area), and said
	 * only where its target was: the estimate priced the way to the target, and where it really held
	 * was dearer by it than it was (WB3: by the air hole beside it, "no way", the target over it
	 * through bedrock; Z7: out of the protected area 36 blocks off, priced to within 16 of the target,
	 * 100 ticks over).
	 */
	default double elsewhere(BlockPos feet) {
		return Double.POSITIVE_INFINITY;
	}

	/**
	 * Where {@link #reach} is measured from: where the target really is (an entity's position, a block's
	 * middle), as the goal reckons it (see InReach); null for the target's cell, the middle of its
	 * bottom. The cost map takes the cells where it may hold as those whose feet can be that near it (see
	 * BlockMap): by the cells alone, the rounding made a goal reckoned from where things are short of it
	 * (W64: 4.12 cells off where a squid was in reach, its reach 3.9); taking every point of the cells, too
	 * wide (W66: the sea bed by an island as where coal under it could be mined from).
	 */
	default net.minecraft.world.phys.Vec3 measuredFrom() {
		InReach in = inReach();
		return in == null ? null : in.point();
	}

	/**
	 * One place it holds round: within {@code reach} of {@code from} (see {@link #reach}, {@link #measuredFrom};
	 * null for the target's cell), and {@code left}, the ticks it takes once there at the least (see {@link #withLeft}). Of the cells that
	 * near, those it could hold from are {@code in}'s to say (see InReach#couldFrom), if it goes by that; null: any.
	 */
	record Place(net.minecraft.world.phys.Vec3 from, double reach, double left, InReach in) {
		public Place(net.minecraft.world.phys.Vec3 from, double reach) {
			this(from, reach, 0, null);
		}
	}

	/**
	 * Every place it holds round (see {@link Place}): the cost map starts from each (see BlockMap). One
	 * for a goal of one target; for one search to many targets (see {@link #anyOf}) each of theirs. With
	 * only the target's, the map priced the way to that one (the nearest as the crow flies) wherever the
	 * way to another was what held: W64, a route ended by another squid of the cave, the estimate 10.53
	 * ticks there, the route none.
	 */
	default List<Place> places() {
		return List.of(new Place(measuredFrom(), reach(), 0, inReach()));
	}

	/** Holds wherever {@code test} does, which may be anywhere (see {@link #elsewhere}): only the search's own steps find it. */
	static PathGoal anywhere(PathGoal test) {
		return anywhereFrom(test, feet -> 0);
	}

	/**
	 * Holds wherever {@code test} does, {@code blocks} blocks across off at the least (see
	 * {@link #elsewhere}): out of a protected area, the flood's blocks to its edge (see ZoneExit).
	 */
	static PathGoal anywhereFrom(PathGoal test, java.util.function.ToDoubleFunction<BlockPos> blocks) {
		return new GoalLike(test) {
			@Override
			public double elsewhere(BlockPos feet) {
				return blocks.applyAsDouble(feet);
			}
		};
	}

	/** This goal, saying it may hold this far from the target (see {@link #reach}). */
	static PathGoal withReach(PathGoal goal, double reach) {
		return new GoalLike(goal) {
			@Override
			public double reach() {
				return reach;
			}

			@Override
			public List<Place> places() {
				return List.of(new Place(measuredFrom(), reach));
			}
		};
	}

	/**
	 * This goal, {@code left} ticks to do there on top of what it has already: one of many (see {@link #anyOf}) that don't all take as
	 * long once there, for the search to weigh them, the way and that, against each other. Its places say so too, for the cost map
	 * to start from: priced by the ways alone, a near one that takes long would have everything round it searched before the one further
	 * off that doesn't.
	 */
	static PathGoal withLeft(PathGoal goal, double left) {
		return withLeft(goal, left, feet -> 0);
	}

	/** The same, and {@code more} there by the cell it does it from, no less than none (walking up afterwards to what a block mined drops, say): the cost map only knows of {@code left}. */
	static PathGoal withLeft(PathGoal goal, double left, java.util.function.ToDoubleFunction<BlockPos> more) {
		return new GoalLike(goal) {
			@Override
			public double extraWork(BlockGetter world, BlockPos feet, double floor) {
				return goal.extraWork(world, feet, floor) + left + more.applyAsDouble(feet);
			}

			@Override
			public List<Clearing> toClear(BlockGetter world, BlockPos feet, double floor) {
				return goal.toClear(world, feet, floor).stream().map(c -> new Clearing(withLeft(c.goal(), left, more), c.blocks())).toList();
			}

			@Override
			public List<Place> places() {
				return goal.places().stream().map(p -> new Place(p.from(), p.reach(), p.left() + left, p.in())).toList();
			}
		};
	}

	/** Ends at any of these: for one search to many targets (see MovementController#goToAny, #findWay). */
	static PathGoal anyOf(java.util.Collection<PathGoal> goals) {
		List<PathGoal> all = List.copyOf(goals);
		return new PathGoal() {
			@Override
			public boolean test(BlockGetter world, BlockPos feet, double floor) {
				for (PathGoal g : all) {
					if (g.test(world, feet, floor)) {
						return true;
					}
				}
				return false;
			}

			@Override
			public double extraWork(BlockGetter world, BlockPos feet, double floor) {
				return all.stream().filter(g -> g.test(world, feet, floor)).mapToDouble(g -> g.extraWork(world, feet, floor)).min().orElse(0);
			}

			@Override
			public List<Clearing> toClear(BlockGetter world, BlockPos feet, double floor) {
				List<Clearing> each = new java.util.ArrayList<>();
				for (PathGoal g : all) {
					each.addAll(g.toClear(world, feet, floor));
				}
				return each;
			}

			@Override
			public double reach() {
				double r = 0;
				for (PathGoal g : all) {
					r = Math.max(r, g.reach());
				}
				return r;
			}

			@Override
			public double elsewhere(BlockPos feet) {
				double e = Double.POSITIVE_INFINITY;
				for (PathGoal g : all) {
					e = Math.min(e, g.elsewhere(feet));
				}
				return e;
			}

			@Override
			public List<Place> places() {
				return all.stream().flatMap(g -> g.places().stream()).toList();
			}

			@Override
			public boolean done(BlockGetter world, BlockPos feet, double floor) {
				for (PathGoal g : all) {
					if (g.done(world, feet, floor)) {
						return true;
					}
				}
				return false;
			}
		};
	}

	/**
	 * This goal, only where {@code also} holds too: its reach and its work in place stay this goal's
	 * (fewer cells where it holds, none further off). Written out by hand, a goal with more to it was a
	 * new one, of no reach: to scoop water, "in reach of it" and "not standing in it" made one that said
	 * it held at the water's own cell, and the cost map priced the way into the water, 12 to 16 ticks
	 * over at the end of every way there, and for lava and powder snow, which can't be gone into, no way
	 * at all (U5, U6).
	 */
	static PathGoal and(PathGoal goal, PathGoal also) {
		return new GoalLike(goal) {
			@Override
			public boolean test(BlockGetter world, BlockPos feet, double floor) {
				return goal.test(world, feet, floor) && also.test(world, feet, floor);
			}

			@Override
			public boolean done(BlockGetter world, BlockPos feet, double floor) {
				return goal.done(world, feet, floor) && also.test(world, feet, floor);
			}
		};
	}

	/**
	 * This goal, or also where {@code also} holds (the work in place stays this goal's): there, a stop on
	 * the way (see {@link #done}), the rest of the way to this goal still to go. Priced as this goal
	 * alone (see {@link #elsewhere}), which is right for that: the search stops at the stop where the
	 * way to it and the estimate on from there come to least. Priced by {@code also} too (the flood's
	 * blocks out of a protected area), it went the cheapest way out, not the way to the target, and took
	 * two to three times as long (Z9, Z10).
	 */
	static PathGoal orAlso(PathGoal goal, PathGoal also) {
		return new GoalLike(goal) { // (done stays the goal's: where only "also" holds, it's a stop on the way)
			@Override
			public boolean test(BlockGetter world, BlockPos feet, double floor) {
				return goal.test(world, feet, floor) || also.test(world, feet, floor);
			}

			@Override
			public double extraWork(BlockGetter world, BlockPos feet, double floor) {
				return goal.test(world, feet, floor) ? goal.extraWork(world, feet, floor) : 0;
			}
		};
	}
}
