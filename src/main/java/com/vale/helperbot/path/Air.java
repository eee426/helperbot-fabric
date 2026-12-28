package com.vale.helperbot.path;

import com.vale.helperbot.game.Vitals;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Breath as a resource, the one model everything under water uses: the planner (where may it
 * go), the breathing layer (when must it head up), and task target choice (is that kelp worth
 * it). Two numbers: the budget (ticks it can stay under from now) and, from {@link Escape}, the
 * ticks it needs from a spot to get its head out of the water. Rule: budget >= that, always.
 */
public final class Air {
	/** Effectively unlimited (water breathing, conduit power). */
	public static final int UNLIMITED = 1_000_000;

	/** Air a piece of work costs where mining goes {@code penalty} times slower: the work, and picking up its drops. */
	public static double workUnderWater(double dryTicks, double penalty) {
		return dryTicks * penalty + Estimates.Diving.PICKUP_TICKS;
	}

	/**
	 * Real ticks for {@code blocks} pieces of work at a spot {@code up} ticks from air, each costing
	 * {@code work} air (see {@link #workUnderWater}), counting everything it really takes: as many
	 * dives as one breath divides the work into, each with the way down (about as long as the way up),
	 * the way up, and the air won back at the surface. Infinite if not even one piece fits in a breath.
	 * This is what lets water be weighed against land: 50 clay by hand from 5 deep isn't twice the
	 * trouble of a cave, it's a dozen times, and a little work from 2 deep is hardly any.
	 */
	public static double diving(Profile air, int blocks, double work, double up) {
		double room = air.full() - up - reserve(up) - Conduct.Diving.PLAN_SLACK; // the rule of enough, for a full dive
		if (room <= work) {
			return Double.POSITIVE_INFINITY;
		}
		int perDive = (int) Math.min(blocks, room / work);
		int dives = Math.ceilDiv(blocks, perDive);
		double breath = 2 * up + perDive * work;
		return blocks * work + dives * (2 * up + breath / air.refill());
	}

	/**
	 * The same for {@code blocks} to mine, {@code dig} ticks each on dry ground, from a spot under water where mining goes
	 * {@code penalty} times slower (see {@link #digPenalty}), {@code up} ticks from air. Where no way up is known (infinite)
	 * it counts as none at all: there may be a way round, and that's the search's to find (see GatherTask#findWay).
	 */
	public static double divesToMine(Profile air, int blocks, double dig, double penalty, double up) {
		return diving(air, blocks, workUnderWater(dig, penalty), Double.isInfinite(up) ? 0 : up);
	}

	/**
	 * Ticks to swim (dx, dy, dz) blocks sprinting, when it can: fully under water at both ends (in the
	 * swimming pose the eyes are low, so at the surface they'd be under and the air would run).
	 */
	public static double swimTicks(double dx, double dy, double dz, boolean sprint) {
		return sprint ? Math.max(Math.sqrt(dx * dx + dy * dy + dz * dz) / GameFacts.SPRINT_SWIM_SPEED, Math.abs(dy) / GameFacts.SPRINT_SWIM_UP_SPEED)
				: swimTicks(dx, dy, dz);
	}

	/**
	 * Ticks to swim (dx, dy, dz) blocks, not sprinting: across at {@link GameFacts#SWIM_SPEED} and up or down at
	 * {@link GameFacts#SWIM_UP_SPEED}, at once, as the forward key and the jump push apart; the slower of the two.
	 * (Sprinting it swims where it looks, one speed along the line: see the other swimTicks.)
	 */
	public static double swimTicks(double dx, double dy, double dz) {
		return Math.max(Math.sqrt(dx * dx + dz * dz) / GameFacts.SWIM_SPEED, Math.abs(dy) / GameFacts.SWIM_UP_SPEED);
	}

	/**
	 * What the planner needs to know about the bot's breath.
	 *
	 * @param now            budget right now
	 * @param full           budget with a full breath (what it has after surfacing)
	 * @param limited        false: ignore air (e.g. while heading for air: any way up will do)
	 * @param workTicks      what it will do once there (a fight, say): the goal must leave air for that too
	 * @param refill         budget won back per tick with the head out of the water (see {@link GameFacts#AIR_REFILL})
	 * @param sprintBlocks   blocks it can sprint-swim on the food it has (see {@link #sprintBlocks}); 0: not at all
	 */
	public record Profile(int now, int full, boolean limited, double workTicks, double refill, double sprintBlocks) {
	}


	private Air() {
	}

	/** For a way up as long as {@code life} (see {@link #life}), nothing kept in hand: the full breath that's good for that much (see {@link #mostUp}). */
	public static Profile lastProfile(double life, double sprintBlocks) {
		return new Profile((int) life, (int) Math.ceil(reserve(life)), false, 0, GameFacts.AIR_REFILL, sprintBlocks);
	}

	public static Profile profile(LivingEntity e, boolean limited, double workTicks, double sprintBlocks) {
		return new Profile(budget(e), fullBudget(e), limited, workTicks, GameFacts.AIR_REFILL * airStretch(e), sprintBlocks);
	}


	/**
	 * Blocks it can sprint-swim before hunger stops it, as vanilla counts (FoodData#tick): each
	 * {@link GameFacts#EXHAUSTION_PER_POINT} of exhaustion takes a point of saturation (a whole one, if
	 * less is left) or, with none left, of food; at {@link GameFacts#SPRINT_FOOD} it stops. The first of
	 * those points goes once the exhaustion it has already gathered reaches four (read where vanilla
	 * keeps it: one point was left out for it, up to 400 blocks short). On peaceful food never drops.
	 */
	public static double sprintBlocks(Player p) {
		FoodData food = p.getFoodData();
		if (food.getFoodLevel() <= GameFacts.SPRINT_FOOD) {
			return 0;
		}
		if (p.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
			return Double.POSITIVE_INFINITY;
		}
		int points = (int) Math.ceil(food.getSaturationLevel()) + food.getFoodLevel() - GameFacts.SPRINT_FOOD;
		double gathered = com.vale.helperbot.game.Internals.exhaustion(food);
		double exhaustion = points * GameFacts.EXHAUSTION_PER_POINT - gathered;
		return Math.max(0, exhaustion) / GameFacts.SWIM_EXHAUSTION_PER_BLOCK;
	}

	/**
	 * With the feet in {@code feet}, the head's in water: the one place a cell is asked that (digging with the
	 * head under is the gate's to say, see Guard#ofTheSea; breathing there is {@link #breathable}'s).
	 */
	public static boolean headUnder(BlockGetter level, BlockPos feet) {
		return BlockTable.water(level, feet.above());
	}

	/** The bot's own eyes are in water now: the one place the live body is asked that. */
	public static boolean eyesUnder(net.minecraft.world.entity.LivingEntity e) {
		return e.isEyeInFluid(net.minecraft.tags.FluidTags.WATER);
	}

	/**
	 * Fully under water: feet and head cells both water. Where it may sprint-swim, at both ends of a stroke:
	 * the search, the way-up table, the way back and the swim itself all go by this (the table and the way
	 * back went by the head alone).
	 */
	public static boolean submerged(BlockGetter level, BlockPos feet) {
		return BlockTable.water(level, feet) && headUnder(level, feet);
	}

	/**
	 * The one rule, used by the planner, the breathing layer and the tasks alike: with {@code budget}
	 * ticks of breath, may it spend {@code spend} more where getting back to air takes
	 * {@code escape}? Each used to work it out its own way, and where they disagreed the bot
	 * dithered: planned a dive, then turned back half way; got to a block, then found too little
	 * air to mine it.
	 */
	public static boolean enough(double budget, double escape, double spend) {
		return budget - spend > reserve(escape);
	}

	/** Ticks it can stay under water from now: air left, plus health it may spend. */
	public static int budget(LivingEntity e) {
		if (unlimited(e)) {
			return UNLIMITED;
		}
		return (int) (Math.max(0, e.getAirSupply()) * airStretch(e)) + spareHealthTicks(e);
	}

	/** Ticks it lives with its head under from now: the air left, and then all its health, not just what it may spend. */
	public static double life(LivingEntity e) {
		return Math.max(0, e.getAirSupply()) * airStretch(e) + Math.ceil(e.getHealth() / GameFacts.DROWN_DAMAGE_PER_HIT) * GameFacts.DROWN_TICKS_PER_HIT;
	}

	/** Same, after a full breath. */
	public static int fullBudget(LivingEntity e) {
		return unlimited(e) ? UNLIMITED : (int) (e.getMaxAirSupply() * airStretch(e)) + spareHealthTicks(e);
	}

	/**
	 * How many ticks one point of air lasts: Respiration (the oxygen bonus attribute, b) makes vanilla
	 * skip using air on a tick with chance 1 - 1/(b+1), so on average air lasts b+1 times as long.
	 */
	private static double airStretch(LivingEntity e) {
		return 1 + Math.max(0, Vitals.oxygenBonus(e));
	}

	private static boolean unlimited(LivingEntity e) {
		return e.canBreatheUnderwater() || Vitals.waterBreathing(e);
	}

	private static int spareHealthTicks(LivingEntity e) {
		return spareHealthTicks(e.getHealth());
	}

	private static int spareHealthTicks(float health) {
		int hits = (int) Math.floor((health - Conduct.Diving.KEEP_HEALTH) / GameFacts.DROWN_DAMAGE_PER_HIT);
		return Math.max(0, hits) * GameFacts.DROWN_TICKS_PER_HIT;
	}

	/**
	 * Mining slowdown with feet in {@code feet}: vanilla's 5x for not standing on anything. That goes
	 * for floating at the surface too, head out: it used to count as dry land, so a block under 3 of
	 * water looked as cheap as one on the shore. On the bottom of water a block deep, or on a block in
	 * the water (a chest in a wreck), it stands: full speed. (With the head under it only digs to get
	 * out of where it's shut in, and that's slower again: see Digging#under.)
	 */
	public static double digPenalty(BlockGetter level, BlockPos feet) {
		return digPenalty(level, feet, Double.NaN);
	}

	/** The same with the feet at that height in the cell: over the bottom, not on it, it's afloat (NaN: on it, if there is one). */
	static double digPenalty(BlockGetter level, BlockPos feet, double floor) {
		if (!BlockTable.water(level, feet)) {
			return 1;
		}
		BlockState in = level.getBlockState(feet);
		double ground = !BlockTable.empty(in, level, feet) && Foothold.ground(in) ? feet.getY() + BlockTable.top(in, level, feet)
				: Foothold.groundUnder(level, feet);
		return ground == ground && !(Math.abs(floor - ground) >= Foothold.ON_GROUND) ? 1 : GameFacts.DIGS_SLOWER_AFLOAT;
	}

	/** With feet in this cell (standing, or floating at the surface), is the head out of the water? */
	public static boolean breathable(BlockGetter level, BlockPos feet) {
		BlockPos head = feet.above();
		return !BlockTable.water(level, head) && !waterComing(level, head);
	}

	/**
	 * Would this cell be water once it's dug out: water pouring in from above or beside (see Flood), or ice
	 * (see {@link #melts}). Ice over a pond
	 * dug from below used to count as "head in the air"; it drowned digging it, floating.
	 * So it takes something that {@link #mayFlood} in its own column or one of the four beside it, no lower
	 * than it and no more than {@link #FLOODS_FROM} over it (BlockMap#dry goes by that; the estimate check says if it no longer holds).
	 */
	public static boolean floodsWhenDug(BlockGetter level, BlockPos pos) {
		return melts(level, pos) || Flood.whenDug(level, pos, Flood.Liquid.WATER);
	}

	/** Water, or ice, that's water once broken (see {@link #melts}): with none of it near, nothing floods. */
	static boolean mayFlood(BlockState state) {
		return BlockTable.water(state) || state.getBlock() instanceof net.minecraft.world.level.block.IceBlock;
	}

	/** The same of this one block, whatever stands on it: open, is it water? */
	static boolean floodsOpen(BlockGetter level, BlockPos pos) {
		return melts(level, pos) || Flood.open(level, pos, Flood.Liquid.WATER);
	}

	/** Water a block deep in {@code feet}, over a floor: stood in there, the head out. */
	public static boolean standsIn(BlockGetter level, BlockPos feet) {
		return BlockTable.water(level, feet) && !headUnder(level, feet) && !Double.isNaN(Foothold.groundUnder(level, feet));
	}

	/** Ice that is water the tick it's broken: over anything solid or liquid (vanilla). */
	static boolean melts(BlockGetter level, BlockPos pos) {
		return level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.IceBlock
				&& (level.getBlockState(pos.below()).blocksMotion() || !level.getFluidState(pos.below()).isEmpty());
	}

	/** Most open cells looked up through for water, or lava, about to pour in (see Flood#fromAbove). */
	static final int POCKET_HEIGHT = 8;

	/** How far over a block what floods it may be: what falls with it, and an open pocket over that. */
	static final int FLOODS_FROM = AfterRoute.MOST_FALLING + POCKET_HEIGHT;

	/**
	 * Is there water straight above through open cells? Then this air is a pocket about to be filled
	 * (water always flows down): a block just dug out under water, before the water came in. Taken
	 * for air, the bot planned a long dig there expecting a breath at the end of it, and ran out halfway.
	 */
	public static boolean waterComing(BlockGetter level, BlockPos cell) {
		return Flood.fromAbove(level, cell, Flood.Liquid.WATER);
	}

	/**
	 * Budget to keep in hand at a spot that's {@code escape} ticks from air (see {@link Conduct.Diving#RESERVE_FACTOR}).
	 */
	public static double reserve(double escape) {
		return escape * Conduct.Diving.RESERVE_FACTOR + Conduct.Diving.RESERVE_TICKS;
	}

	/**
	 * The longest way up that's of any use: a full breath, all of it, is the reserve for that. No plan goes where it's
	 * longer, so past it there might as well be none (see AirField). Of a breath that doesn't run out, a plain one's.
	 */
	static double mostUp(Profile air) {
		return mostUp(air.full() >= UNLIMITED ? plainFull() : air.full());
	}

	private static double mostUp(double full) {
		return Math.max(0, (full - reserve(0)) / (reserve(1) - reserve(0)));
	}

	/** {@link #fullBudget} in full health, with nothing worn that stretches it. */
	private static int plainFull() {
		return GameFacts.MAX_AIR + spareHealthTicks(GameFacts.MAX_HEALTH);
	}

	/** Blocks a plain breath is good for, up: how far off air may be and matter. */
	static int plainReach() {
		return blocks(mostUp(plainFull()));
	}

	/** How far off, each way, a way up of {@code up} ticks may go: the whole of it is within that. 0 if there's none. */
	public static int blocks(double up) {
		return Double.isInfinite(up) ? 0 : (int) Math.ceil(up * GameFacts.UNDER_WATER_TOP_SPEED);
	}
}
