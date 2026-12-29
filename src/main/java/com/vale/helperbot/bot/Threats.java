package com.vale.helperbot.bot;

import com.vale.helperbot.game.Attacks;
import com.vale.helperbot.game.Rays;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * What's about to hurt the bot: what flies at it (arrows, tridents, fireballs, potions), mobs drawing on it, mobs coming at it; and, going this way over the next {@link
 * Budgets.Fight#AHEAD} ticks, would it be hurt, when, and how much (see {@link #along}). It only says so: which way to go is
 * Footwork's, what to do about them Fight's. The numbers are the game's (see game/Attacks). Taken once a tick, asked of every way tried.
 *
 * <p>An arrow counts as a small thing flying, a mob on foot as a big one that keeps after it. Only those after it count (see {@link
 * #after}): one that minds its own business is left out.
 */
final class Threats {
	private static final int AHEAD = Budgets.Fight.AHEAD;

	/** One in the air: where it is after each tick, till it hits something ({@code lands}) or that's far enough. */
	private record Line(Attacks.Flight[] at, double hurts, boolean lands) {
	}

	/** One drawing a bow on it: in how many ticks it lets fly. */
	private record Archer(Mob mob, int looseIn) {
	}

	private final BotPlayer bot;
	private final List<Line> lines = new ArrayList<>();
	private final List<Archer> archers = new ArrayList<>();
	private final List<Mob> mobs = new ArrayList<>();
	/** All after it within {@link Conduct.Fight#FEELS}, whatever they're up to. */
	final List<Mob> after;
	private Ground ground;
	/** Ticks it's still safe from being hurt again for (LivingEntity#hurtServer). */
	private final int safe;
	/** How tall it is now: swimming, not very. */
	private final double tall;
	/** In water: what's after it there swims, whatever the ground. */
	private final boolean wet;
	private final double[] startX, startZ, pace, reach, half, blow;
	private final int[] strikesIn;
	private final double[] mx, mz;
	private final int[] wait;

	/** After the bot: it's its target, or it has just hurt it. */
	private static boolean after(BotPlayer bot, Mob mob) {
		return mob.isAlive() && (mob.getTarget() == bot
				|| mob == bot.getLastHurtByMob() && bot.tickCount - bot.getLastHurtByMobTimestamp() < Budgets.Bot.RECENT_HIT_TICKS);
	}

	Threats(BotPlayer bot) {
		this.bot = bot;
		safe = Math.max(0, bot.invulnerableTime - GameFacts.SHRUGS_OFF_OVER);
		tall = bot.getBbHeight();
		wet = bot.movement().isInWater();
		for (Attacks.Flight f : Attacks.flying(bot, Conduct.Fight.FEELS)) {
			Line line = line(bot, f);
			if (line != null) {
				lines.add(line);
			}
		}
		after = bot.level().getEntitiesOfClass(Mob.class, bot.getBoundingBox().inflate(Conduct.Fight.FEELS), m -> after(bot, m));
		for (Mob m : after) {
			int loose = Attacks.looseIn(m);
			if (loose >= 0) {
				archers.add(new Archer(m, loose));
			} else if (Attacks.byHand(m) && Math.abs(m.getX() - bot.getX()) <= Ground.AROUND && Math.abs(m.getZ() - bot.getZ()) <= Ground.AROUND
					&& Math.abs(m.getY() - bot.getY()) < GameFacts.PLAYER_HEIGHT
					&& m.hasLineOfSight(bot)) { // (it doesn't strike what it can't see: one on the other side of a wall)
				mobs.add(m);
			}
		}
		int n = mobs.size();
		startX = new double[n];
		startZ = new double[n];
		pace = new double[n];
		reach = new double[n];
		half = new double[n];
		blow = new double[n];
		strikesIn = new int[n];
		mx = new double[n];
		mz = new double[n];
		wait = new int[n];
		for (int i = 0; i < n; i++) {
			Mob m = mobs.get(i);
			startX[i] = m.getX();
			startZ[i] = m.getZ();
			pace[i] = Attacks.pace(m);
			half[i] = m.getBbWidth() / 2;
			reach[i] = Attacks.reach(m) + half[i] + GameFacts.PLAYER_WIDTH / 2;
			blow[i] = Attacks.blow(m);
			strikesIn[i] = Attacks.strikesIn(m, bot);
		}
	}

	/** Where that one goes from here, if it comes near enough to matter; null: it doesn't. */
	private static Line line(BotPlayer bot, Attacks.Flight f) {
		double hurts = f.hurts(), near = GameFacts.SPRINT_SPEED * AHEAD + 1 + f.burst(); // (as near as the bot could get to it, its body and the burst besides)
		boolean matters = false;
		List<Attacks.Flight> at = new ArrayList<>(AHEAD);
		for (int t = 0; t < AHEAD; t++) {
			f.go();
			at.add(f.copy());
			// (Of the stretch it goes this tick, the nearest to the bot.)
			double dx = f.x - f.fromX, dz = f.z - f.fromZ, len = dx * dx + dz * dz;
			double s = len == 0 ? 0 : Math.max(0, Math.min(1, ((bot.getX() - f.fromX) * dx + (bot.getZ() - f.fromZ) * dz) / len));
			matters |= Math.hypot(f.fromX + s * dx - bot.getX(), f.fromZ + s * dz - bot.getZ()) < near;
		}
		if (!matters) {
			return null;
		}
		for (int t = 0; t < AHEAD; t++) {
			Attacks.Flight a = at.get(t);
			if (!Rays.clear(bot.level(), new Vec3(a.fromX, a.fromY, a.fromZ), new Vec3(a.x, a.y, a.z))) {
				return new Line(at.subList(0, t + 1).toArray(new Attacks.Flight[0]), hurts, true);
			}
		}
		return new Line(at.toArray(new Attacks.Flight[0]), hurts, false);
	}

	/** The ground round it, looked at once it's asked for. */
	Ground ground() {
		if (ground == null) {
			ground = new Ground(bot.level(), Foothold.spot(bot.level(), bot.getX(), bot.getY(), bot.getZ()));
		}
		return ground;
	}

	/** Nothing is about to hurt it. */
	boolean none() {
		return lines.isEmpty() && archers.isEmpty() && mobs.isEmpty();
	}

	/** How a way of the next ticks would go: see {@link #along}. */
	static final class Goes {
		/** Health it takes, sooner counting for more. */
		double hurt;
		/** The tick it could get a blow in at the one it's after, from 1; 0: it couldn't. */
		int strikes;
		/** How far off that one is at the end of it, middle to middle. */
		double off;
	}

	/**
	 * It goes this way, feet at (x[t], y[t], z[t]) after each of the next ticks. {@code foe}: one it's after, or null; {@code charged}:
	 * ticks till its blow is worth striking. Worse than {@code most} already, it isn't gone on with.
	 */
	void along(double[] x, double[] y, double[] z, LivingEntity foe, int charged, double most, Goes goes) {
		goes.hurt = 0;
		goes.strikes = 0;
		int inv = safe, n = mobs.size(), it = mobs.indexOf(foe);
		double foeX = foe == null ? 0 : foe.getX(), foeZ = foe == null ? 0 : foe.getZ();
		System.arraycopy(startX, 0, mx, 0, n);
		System.arraycopy(startZ, 0, mz, 0, n);
		System.arraycopy(strikesIn, 0, wait, 0, n);
		double half2 = GameFacts.PLAYER_WIDTH / 2;
		for (int t = 0; t < AHEAD; t++) {
			inv--;
			for (Line line : lines) {
				if (inv > 0 || t >= line.at.length) {
					continue;
				}
				Attacks.Flight a = line.at[t];
				double takes = a.hit(x[t], y[t], z[t], half2, tall) ? line.hurts
						: a.burst() > 0 && line.lands && t == line.at.length - 1 ? a.blast(Math.sqrt((x[t] - a.x) * (x[t] - a.x) + (y[t] - a.y) * (y[t] - a.y) + (z[t] - a.z) * (z[t] - a.z))) : 0;
				if (takes > 0) {
					goes.hurt += takes * sooner(t);
					inv = GameFacts.SHRUGS_OFF_OVER;
				}
			}
			for (int i = 0; i < n; i++) {
				double dx = x[t] - mx[i], dz = z[t] - mz[i], far = Math.sqrt(dx * dx + dz * dz);
				if (far > half[i] + half2) {
					double nx = mx[i] + dx / far * pace[i], nz = mz[i] + dz / far * pace[i];
					if (wet || ground().open(nx, nz)) {
						mx[i] = nx;
						mz[i] = nz;
					}
				}
				wait[i]--;
				if (wait[i] <= 0 && Math.max(Math.abs(x[t] - mx[i]), Math.abs(z[t] - mz[i])) < reach[i]) {
					wait[i] = Attacks.STRIKES_EVERY;
					if (inv <= 0) {
						goes.hurt += blow[i] * sooner(t);
						inv = GameFacts.SHRUGS_OFF_OVER;
					}
				}
			}
			if (it >= 0) {
				foeX = mx[it];
				foeZ = mz[it];
			}
			if (foe != null && goes.strikes == 0 && t + 1 >= charged) {
				double w = foe.getBbWidth() / 2, dx = Math.max(0, Math.abs(foeX - x[t]) - w), dz = Math.max(0, Math.abs(foeZ - z[t]) - w);
				double eye = y[t] + GameFacts.EYE_HEIGHT, dy = Math.max(0, Math.max(foe.getY() - eye, eye - foe.getY() - foe.getBbHeight()));
				if (dx * dx + dy * dy + dz * dz < Budgets.Fight.REACH * Budgets.Fight.REACH) {
					goes.strikes = t + 1;
				}
			}
			if (goes.hurt > most) {
				return;
			}
		}
		for (Archer a : archers) {
			// Lets fly at where it is by then: what's left of the time, the arrow is on its way.
			if (a.looseIn >= AHEAD) {
				continue;
			}
			Attacks.Flight f = Attacks.shot(a.mob, a.mob.getX(), a.mob.getY(), a.mob.getZ(), x[a.looseIn], y[a.looseIn], z[a.looseIn]);
			for (int t = a.looseIn + 1; t < AHEAD; t++) {
				f.go();
				if (f.hit(x[t], y[t], z[t], half2, tall)) {
					goes.hurt += f.hurts() * sooner(t);
					break;
				}
			}
		}
		goes.off = foe == null ? 0 : Math.hypot(foeX - x[AHEAD - 1], foeZ - z[AHEAD - 1]);
	}

	/** What's further off is less sure to come. */
	private static double sooner(int t) {
		return 1 - (t + 1) * Estimates.Fight.LATER;
	}
}
