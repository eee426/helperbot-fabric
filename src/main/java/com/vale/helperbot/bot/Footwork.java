package com.vale.helperbot.bot;

import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;

/**
 * Where to put its feet for the next moment, with what's about to hurt it (see Threats) and where it can go from here (see Legs): of some
 * 300 ways, fewer in water, to spend the next {@link Budgets.Fight#AHEAD} ticks, on as it was among them, the one that costs least. Only its first
 * tick is taken: the next one it looks again. Why it's there and what it's after is Fight's.
 */
final class Footwork {
	private static final int AHEAD = Budgets.Fight.AHEAD, TURNS_AT = Budgets.Fight.TURNS_AT, WAYS = Budgets.Fight.DIRECTIONS;

	/** Where the body is after each of the next ticks, feet. */
	static final class Way {
		final double[] x = new double[AHEAD], y = new double[AHEAD], z = new double[AHEAD];

		void set(int t, Ground.At at) {
			x[t] = at.x;
			y[t] = at.y;
			z[t] = at.z;
		}

		/** From tick {@code t} on, there. */
		void stay(int t, double toX, double toY, double toZ) {
			for (; t < AHEAD; t++) {
				x[t] = toX;
				y[t] = toY;
				z[t] = toZ;
			}
		}
	}

	/** A tick's step, in blocks; {@code up}: how fast it goes on up after it, or down, in the air (0: it stands, or swims). */
	record Step(double dx, double dy, double dz, double up) {
		/** From where the body is to there. */
		static Step to(BotPlayer bot, Ground.At at) {
			return new Step(at.x - bot.getX(), at.y - bot.getY(), at.z - bot.getZ(), at.up);
		}
	}

	/** How it gets about where it is: the ways it can go for a tick, 0 being to stay put, and where each takes it. */
	interface Legs {
		int ways();

		/** {@code at} is where the body is now. */
		void from(Ground.At at);

		/** A tick that way from {@code at}, which is moved; false, and not moved: no going there. */
		boolean go(int way, Ground.At at);

		/** Having gone that way first, is it worth trying to go on that one? */
		boolean worth(int first, int then);
	}

	/** On dry ground, or in the air over it going up at {@code up}: all round, by {@link Ground}. */
	static Legs walking(BotPlayer bot, Ground ground, double speed, double up) {
		return new Legs() {
			@Override
			public void from(Ground.At at) {
				ground.from(at, bot.getX(), bot.getY(), bot.getZ(), up);
			}

			@Override
			public int ways() {
				return WAYS + 1;
			}

			@Override
			public boolean go(int way, Ground.At at) {
				return way == 0 ? ground.go(0, 0, at) : ground.go(speed * COS[way - 1], speed * SIN[way - 1], at);
			}

			@Override
			public boolean worth(int first, int then) {
				return true;
			}
		};
	}

	/**
	 * In water: eight ways level, eight slanting down and eight up, straight up and straight down. Slow as it is, one way
	 * all along or none is all that's worth trying. It stays in the water, afloat at the top of it at the highest.
	 */
	static Legs swimming(BotPlayer bot, boolean sprints) {
		Level level = bot.level();
		return new Legs() {
			@Override
			public void from(Ground.At at) {
				at.set(bot.getX(), bot.getY(), bot.getZ(), 0, bot.getY());
			}

			@Override
			public int ways() {
				return 27;
			}

			@Override
			public boolean go(int way, Ground.At at) {
				if (way == 0) {
					return true;
				}
				BlockPos in = BlockPos.containing(at.x, at.y + 0.01, at.z);
				boolean fast = sprints && Air.submerged(level, in);
				double across = way > 24 ? 0 : fast ? GameFacts.SPRINT_SWIM_SPEED : GameFacts.SWIM_SPEED, up = fast ? GameFacts.SPRINT_SWIM_UP_SPEED : GameFacts.SWIM_UP_SPEED;
				int slant = way == 25 ? 1 : way == 26 ? -1 : way <= 8 ? 0 : way <= 16 ? -1 : 1;
				if (fast && slant != 0 && across > 0) { // (sprinting, one speed along the line it looks)
					across *= Math.sqrt(0.5);
					up *= Math.sqrt(0.5);
				}
				double nx = at.x + across * COS[(way - 1) % 8 * 2], ny = at.y + slant * up, nz = at.z + across * SIN[(way - 1) % 8 * 2];
				BlockPos to = BlockPos.containing(nx, ny + 0.01, nz);
				if (!BlockTable.water(level, to)) {
					to = to.below();
				}
				if (!BlockTable.water(level, to)) {
					return false;
				}
				if (!BlockTable.water(level, to.above())) {
					ny = Math.min(ny, Foothold.swimHeight(level, to));
				}
				double half = GameFacts.PLAYER_WIDTH / 2;
				for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(nx - half, ny + 0.01, nz - half), BlockPos.containing(nx + half, ny + GameFacts.PLAYER_HEIGHT, nz + half))) {
					if (!Foothold.canBeIn(level, p)) {
						return false;
					}
				}
				at.set(nx, ny, nz, 0, ny);
				return true;
			}

			@Override
			public boolean worth(int first, int then) {
				return then == first || then == 0;
			}
		};
	}

	private final Way way = new Way();
	private final Threats.Goes goes = new Threats.Goes();
	private double hurtGoingOn;

	/** What it would have cost it just to go on as it was, by the last look (see {@link #step}). */
	double hurtGoingOn() {
		return hurtGoingOn;
	}

	/**
	 * The step to take now; null: on as it was is as good as any.
	 *
	 * @param on      where it would be if it went on as it was
	 * @param foe     one it means to get at, or null
	 * @param damage  what a blow of it takes from that one
	 * @param charged ticks till its next blow is worth striking
	 */
	Step step(Threats threats, Legs legs, Way on, LivingEntity foe, double damage, int charged) {
		hurtGoingOn = 0;
		if (threats.none() && foe == null) {
			return null;
		}
		double least = cost(threats, on, on, foe, damage, charged, Double.MAX_VALUE) - Estimates.Fight.WORTH_IT;
		hurtGoingOn = goes.hurt;
		Step best = null;
		legs.from(from);
		// (-1: on as it was.)
		for (int first = -1; first < legs.ways(); first++) {
			at.set(from);
			for (int t = 0; t < TURNS_AT; t++) {
				if (first < 0) {
					at.set(on.x[t], on.y[t], on.z[t], 0, on.y[t]);
				} else if (!legs.go(first, at) && t == 0) {
					break;
				} else if (t == 0) {
					next.set(at);
				}
				way.set(t, at);
			}
			if (first > 0 && at.x == from.x && at.y == from.y && at.z == from.z) {
				continue; // (no way there: standing still has been tried)
			}
			turn.set(at);
			for (int then = 0; then < legs.ways(); then++) {
				if (first >= 0 && !legs.worth(first, then)) {
					continue;
				}
				at.set(turn);
				for (int t = TURNS_AT; t < AHEAD; t++) {
					if (!legs.go(then, at)) {
						way.stay(t, at.x, at.y, at.z);
						break;
					}
					way.set(t, at);
				}
				double cost = cost(threats, way, on, foe, damage, charged, least);
				if (cost < least) {
					least = cost;
					best = first < 0 ? null : new Step(next.x - from.x, next.y - from.y, next.z - from.z, next.up);
				}
			}
		}
		return best;
	}

	/** Where it is now, a tick on the way tried, where it turns on that, and as it's gone along. */
	private final Ground.At from = new Ground.At(), next = new Ground.At(), turn = new Ground.At(), at = new Ground.At();

	/** In points of health: what it takes from the bot, less the blow it gets in, and how far off it leaves it from where it means to be. */
	private double cost(Threats threats, Way way, Way on, LivingEntity foe, double damage, int charged, double most) {
		threats.along(way.x, way.y, way.z, foe, charged, most + Estimates.Fight.BLOW + Estimates.Fight.BLOW_PER_POINT * damage, goes);
		double cost = goes.hurt;
		if (foe == null) {
			double dx = on.x[AHEAD - 1] - way.x[AHEAD - 1], dy = on.y[AHEAD - 1] - way.y[AHEAD - 1], dz = on.z[AHEAD - 1] - way.z[AHEAD - 1];
			return cost + Estimates.Fight.OFF_ITS_WAY * Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		if (goes.strikes > 0) {
			cost -= (Estimates.Fight.BLOW + Estimates.Fight.BLOW_PER_POINT * damage) * (1 - goes.strikes * Estimates.Fight.LATER);
		}
		return cost + Estimates.Fight.OFF_ITS_FOE * Math.max(0, goes.off - Budgets.Fight.REACH + foe.getBbWidth() / 2);
	}

	private static final double[] COS = new double[WAYS], SIN = new double[WAYS];

	static {
		for (int i = 0; i < WAYS; i++) {
			COS[i] = Math.cos(2 * Math.PI * i / WAYS);
			SIN[i] = Math.sin(2 * Math.PI * i / WAYS);
		}
	}
}
