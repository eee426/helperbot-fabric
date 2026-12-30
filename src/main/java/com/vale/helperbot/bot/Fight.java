package com.vale.helperbot.bot;

import com.vale.helperbot.game.Attacks;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Fighting back: the rules of it. Who it goes after and which comes first, what it's hit with and when; and for hunting too, the
 * blow itself. What's about to hurt it is Threats' to say, and where to put its feet for that Footwork's; how it gets to one it can't
 * just walk up to is the pathfinder's, by the rules of any other way (see MovementController#errand).
 */
public final class Fight {
	private final BotPlayer bot;
	private final Footwork footwork = new Footwork();
	private boolean on;
	/** The one it's at, till it's dead, has lost interest or it gives up on it. */
	private UUID foe;
	/** Ticks after it, and of those the last ones without getting a blow in. */
	private int atItTicks, chaseTicks;
	private BlockPos chaseAim;
	/** How it has been getting on with what it's at, tick by tick over the last {@link Budgets.Fight#STILL_TICKS}, while anybody is after it. */
	private final java.util.ArrayDeque<Got> trail = new java.util.ArrayDeque<>();

	/** Where the body was at its own thing (see MovementController#home), and the blocks it still had to go, from where it really was (see Steering#toGo). */
	private record Got(Vec3 at, double toGo) {
	}

	/** Ticks in a row it has hardly got anywhere, stepping straight back to what it was at. */
	private int backTicks;
	/** It would be hurt going on as it was, by what it knew this tick. */
	private boolean inDanger;

	Fight(BotPlayer bot) {
		this.bot = bot;
	}

	/** In a fight, not only stepping aside. */
	boolean on() {
		return on;
	}

	/** No time for a meal: something's about to hit it. */
	boolean inDanger() {
		return inDanger;
	}

	/**
	 * Its own safety before the task, by one rule: on its way it steps aside, standing it clears them off, and what comes in reach it hits.
	 * What of (see {@link Threats}): mobs that are after it, hostile or not (a polar bear guarding a cub), and what flies at it. Those that leave it alone it leaves alone,
	 * and tamed pets always.
	 * <ul>
	 * <li>All the while it steps aside of what would hit it if it went on as it is (see Footwork), and on it goes.</li>
	 * <li>Standing still, that is two seconds without getting {@link Conduct.Fight#MOVES} blocks on with what it's at, whatever that is (mining, smelting, thinking, shut in, driven back): it goes
	 * for the nearest of them (and while that's out of reach, for whichever is in it), till that's dead, or no longer after it, or out of sight, or too far from where the bot was at it, or it has been at it long enough. On its way it would only be held up. Nor in
	 * water, where it's slower than they are, and its breath runs.</li>
	 * <li>One in reach gets a blow in passing, if its hands are free.</li>
	 * </ul>
	 * Afterwards it goes back to what it was doing, where it was doing it.
	 *
	 * <p>True: the body was its own this tick, and has moved.
	 */
	boolean tick() {
		inDanger = false;
		if (bot.tickCount % Budgets.Bot.IGNORE_TICKS == 0) {
			bot.memory().timed.ignoredUntil.values().removeIf(until -> until < bot.tickCount);
		}
		if (bot.isGhost()) { // nothing targets a ghost, and it hits nothing (a spectator's attack is "look through")
			return goOn(null);
		}
		Threats threats = new Threats(bot);
		Mob mob = pick(threats);
		if (mob == null) {
			if (foe != null) {
				foe = null;
				trail.clear(); // (a while at its job at least, before it looks up again)
				if (bot.movement().holder() == BotPlayer.Layer.COMBAT) {
					bot.movement().stop(); // (it was after that one)
				}
			}
			strikeInPassing(threats);
			return goOn(threats);
		}
		goAt(mob, threats);
		return true;
	}

	/** Has it been getting anywhere with what it's at, these last two seconds: is that further on, or it nearer to it? Driven back it's neither, however far it went. Asked once a tick: it notes this one. */
	private boolean gettingOn() {
		Got now = new Got(bot.movement().home(BotPlayer.Layer.COMBAT), bot.movement().steering.toGo());
		trail.addLast(now);
		if (trail.size() > Budgets.Fight.STILL_TICKS) {
			trail.removeFirst();
		}
		Got then = trail.getFirst();
		return trail.size() < Budgets.Fight.STILL_TICKS || then.at.distanceTo(now.at) >= Conduct.Fight.MOVES || then.toGo - now.toGo >= Conduct.Fight.MOVES;
	}

	/** The one to go for: the one it's at, or another that's in reach while that isn't (in its way there, most likely); else, standing still, the nearest it can see. Null: nobody. */
	private Mob pick(Threats threats) {
		if (threats.after.isEmpty()) {
			trail.clear();
			return null;
		}
		boolean gettingOn = gettingOn();
		if (bot.movement().isInWater()) {
			if (foe != null) {
				leaveBe(foe, "it's to be got at through water");
			}
			return null;
		}
		Mob its = null, best = null;
		Vec3 home = bot.movement().home(BotPlayer.Layer.COMBAT);
		for (Mob m : threats.after) {
			double off = m.position().distanceTo(home);
			if (off > Conduct.Fight.LED_OFF && off > bot.position().distanceTo(home) // (nearer home than the bot itself, it doesn't lead it off: it's in the way back)
					|| m instanceof TamableAnimal pet && pet.isTame() || bot.memory().timed.ignoredUntil.getOrDefault(m.getUUID(), 0) > bot.tickCount
					|| !bot.hasLineOfSight(m)) { // like a player, it can't hit what it can't see (e.g. a mob behind the wall)
				continue;
			}
			if (m.getUUID().equals(foe)) {
				its = atItTicks <= Budgets.Fight.AT_IT ? m : null;
			} else if (best == null || bot.distanceToSqr(m) < bot.distanceToSqr(best)) {
				best = m;
			}
		}
		if (its == null) {
			return gettingOn ? null : best;
		}
		return best != null && !Sight.canHit(bot, its) && Sight.canHit(bot, best) ? best : its;
	}

	/** One of them in reach, and its hands free: a blow, its feet going on. */
	private void strikeInPassing(Threats threats) {
		if (threats.after.isEmpty() || !bot.movement().steering.handsFree()) {
			return;
		}
		for (Mob m : threats.after) {
			if (!(m instanceof TamableAnimal pet && pet.isTame()) && charged(m) <= 0 && Sight.canHit(bot, m)) {
				bot.movement().hands().lookAt(m.getBoundingBox().getCenter());
				strike(m);
				return;
			}
		}
	}

	/** The step aside of what would hit it going on that way; null: none's called for, or none helps, or it can't be steered now. */
	private Footwork.Step aside(Threats threats, Footwork.Way on) {
		Footwork.Legs legs = threats.none() ? null : bot.movement().steering.legs(threats);
		Footwork.Step step = legs == null ? null : footwork.step(threats, legs, on, null, 0, 0);
		inDanger = legs != null && footwork.hurtGoingOn() > 0;
		return step;
	}

	/** Up for a breath and having it (see BotPlayer#breathe), only that: aside of what would hit it, if it {@code may}, asked when there's something. True: it has moved. */
	boolean stepAside(java.util.function.BooleanSupplier may) {
		Threats threats = new Threats(bot);
		if (threats.none() || bot.isGhost() || !may.getAsBoolean()) {
			return false;
		}
		Footwork.Step step = aside(threats, bot.movement().steering.ahead());
		return step != null && bot.movement().steering.step(step);
	}

	/** Nobody to go after: on with what it was at, only stepping aside of what would hit it. True: not back at that yet. */
	private boolean goOn(Threats threats) {
		MovementController movement = bot.movement();
		boolean away = movement.holder() == BotPlayer.Layer.COMBAT;
		Footwork.Way way = null;
		if (threats != null && !threats.none()) {
			way = away ? movement.steering.back() : movement.steering.ahead();
			Footwork.Step step = aside(threats, way);
			if (step != null) {
				backTicks = 0;
				if (!away) {
					movement.borrow(BotPlayer.Layer.COMBAT);
					com.vale.helperbot.trace.Trace.event(bot, "fight.aside", "at", bot.position(), "dx", step.dx(), "dy", step.dy(), "dz", step.dz(), "health", bot.getHealth());
				} else if (movement.status() == MovementController.Status.MOVING) {
					movement.stop();
				}
				movement.steering.step(step);
				return true;
			}
		}
		if (!away) {
			on = false; // (or was, and there's a new task: see MovementController#reset)
			return false;
		}
		if (!movement.steering.isBack() && !comeBack(threats, way)) {
			return true;
		}
		com.vale.helperbot.trace.Trace.event(bot, "fight.end", "fought", on, "at", bot.position(), "health", bot.getHealth());
		backTicks = 0;
		movement.giveBack(BotPlayer.Layer.COMBAT, on ? "周围安全了，回到原来的事" : null);
		on = false;
		return false;
	}

	/** A tick on the way back to what it was at. True: that's to be given back now, from here (it finds its own way on). */
	private boolean comeBack(Threats threats, Footwork.Way way) {
		MovementController movement = bot.movement();
		if (movement.status() == MovementController.Status.IDLE && threats != null && backTicks < Budgets.Fight.BACK_TICKS) {
			// Straight there, as it mostly can. (Where it can't, up on a shore, say, that takes a way.)
			Footwork.Way to = way != null ? way : movement.steering.back();
			Vec3 from = bot.position(), off = new Vec3(to.x[0], to.y[0], to.z[0]).subtract(from);
			Ground.At at = new Ground.At();
			boolean afoot = movement.steering.onFoot(threats);
			if (afoot) {
				threats.ground().from(at, from.x, from.y, from.z, movement.steering.rising());
			}
			Footwork.Step step = movement.isInWater() ? new Footwork.Step(off.x, off.y, off.z, 0)
					: afoot && threats.ground().go(off.x, off.z, at) ? Footwork.Step.to(bot, at) : null; // (none: no going there on foot, or nowhere near)
			double far = step == null ? 0 : Math.sqrt(step.dx() * step.dx() + step.dy() * step.dy() + step.dz() * step.dz());
			if (far > Body.EPS && movement.steering.step(step)) {
				backTicks = bot.position().distanceTo(from) < far / 2 ? backTicks + 1 : 0;
				return false;
			}
		}
		if (movement.steering.falling()) {
			movement.tick();
			return false;
		}
		if (!movement.headBack()) {
			return true;
		}
		movement.tick();
		return false;
	}

	/** A tick of going at that one: at it on foot, stepping aside of what would hit it, and a blow whenever one would count; by the pathfinder's way where it can't walk straight up to it. */
	private void goAt(Mob mob, Threats threats) {
		MovementController movement = bot.movement();
		String name = mob.getType().getDescription().getString();
		if (!on) {
			on = true;
			bot.log(name + " 盯着它，先去打掉");
			com.vale.helperbot.trace.Trace.event(bot, "fight.start", "threat", mob, "dist", bot.distanceTo(mob), "byHand", Attacks.byHand(mob), "health", bot.getHealth());
		}
		holdWeapon();
		movement.borrow(BotPlayer.Layer.COMBAT);
		if (!mob.getUUID().equals(foe)) {
			foe = mob.getUUID();
			atItTicks = chaseTicks = 0;
			chaseAim = null;
		}
		atItTicks++;
		boolean reaches = Sight.canHit(bot, mob);
		if (reaches) {
			chaseTicks = 0;
		} else if (++chaseTicks > Budgets.Bot.CHASE_GIVE_UP || movement.status() == MovementController.Status.FAILED) {
			leaveBe(foe, "chased too long or the way failed");
			bot.log("够不着 " + name + "，先不管它");
			foe = null;
			movement.stop();
			movement.tick();
			return;
		}
		Ground.At first = new Ground.At();
		Footwork.Way straight = movement.steering.onFoot(threats) ? straightAt(mob, threats, first) : null;
		if (straight != null) {
			movement.stop();
			Footwork.Step step = footwork.step(threats, movement.steering.legs(threats), straight, mob, Attacks.blow(bot), charged(mob));
			movement.steering.step(step != null ? step : Footwork.Step.to(bot, first));
		} else {
			if (reaches) {
				movement.stop();
			} else {
				// Not on its way (it was within reach a moment ago, then the mob stepped back): it sets off again, even if
				// the mob has barely moved.
				BlockPos at = mob.blockPosition();
				if (chaseAim == null || chaseAim.distSqr(at) > 4 || movement.status() != MovementController.Status.MOVING) {
					movement.errand(Sight.attackSpot(bot, mob), at, "追击");
					chaseAim = at;
				}
			}
			Footwork.Step step = aside(threats, movement.steering.ahead());
			if (step != null) {
				movement.steering.step(step);
			} else {
				movement.tick();
			}
		}
		movement.hands().lookAt(mob.getBoundingBox().getCenter());
		if (Sight.canHit(bot, mob)) {
			strike(mob);
		}
	}

	/** Not to be gone for again for a while: there's no getting at it. */
	private void leaveBe(UUID mob, String why) {
		com.vale.helperbot.trace.Trace.remember(bot, "timed.ignoredUntil", mob, bot.blockPosition(), why);
		bot.memory().timed.ignoredUntil.put(mob, bot.tickCount + Budgets.Bot.IGNORE_TICKS);
	}

	/** Straight up to it on foot, till it's in reach, {@code first} being where that takes it this tick; null: there's no walking there. */
	private Footwork.Way straightAt(Mob mob, Threats threats, Ground.At first) {
		Footwork.Way way = new Footwork.Way();
		double speed = bot.movement().steering.fullSpeed(), near = Budgets.Fight.REACH + mob.getBbWidth() / 2;
		if (Math.abs(mob.getX() - bot.getX()) > Ground.AROUND || Math.abs(mob.getZ() - bot.getZ()) > Ground.AROUND) {
			return null;
		}
		Ground.At at = new Ground.At();
		threats.ground().from(at, bot.getX(), bot.getY(), bot.getZ(), bot.movement().steering.rising());
		for (int t = 0; ; t++) {
			double dx = mob.getX() - at.x, dz = mob.getZ() - at.z, far = Math.hypot(dx, dz), s = Math.min(speed, far - near);
			boolean there = s <= Body.EPS;
			if (!threats.ground().go(there ? 0 : dx / far * s, there ? 0 : dz / far * s, at)) {
				return null;
			}
			if (t == 0) {
				first.set(at);
			}
			if (t < way.x.length) {
				way.set(t, at);
			} else if (there) {
				break;
			}
		}
		double eye = at.y + GameFacts.EYE_HEIGHT;
		return Math.max(mob.getY() - eye, eye - mob.getY() - mob.getBbHeight()) < Budgets.Fight.REACH / 2 ? way : null;
	}

	/** Ticks till a blow at it would count (see {@link #strike}): charged in full, and the mob hurt again by it. */
	private int charged(LivingEntity target) {
		return Math.max(target.invulnerableTime - GameFacts.SHRUGS_OFF_OVER, Attacks.chargedIn(bot));
	}

	/**
	 * A blow at it, which it can reach from here (see Sight#canHit), if one would count now: with the weapon out first (getting here may
	 * have meant digging or laying blocks, and taking it out starts the charge over), charged as far as gives it all its strength, and
	 * not while the mob still shrugs off another of the same. Swung sooner, it would cost the charge for a fifth of the damage or
	 * none. True: it struck.
	 */
	public boolean strike(LivingEntity target) {
		holdWeapon();
		if (charged(target) > 0) {
			return false;
		}
		bot.attack(target);
		bot.swing(InteractionHand.MAIN_HAND);
		return true;
	}

	/** Take out what hurts most (see Attacks#best). Nothing if what's in hand is as good: every swap starts the charge over. */
	public void holdWeapon() {
		Attacks.Weapon best = Attacks.best(bot, bot.getInventory()), held = Attacks.weapon(bot, bot.getInventory().getSelectedSlot(), bot.getMainHandItem());
		if (best.slot() >= 0 && best.beats(held)) {
			bot.movement().hands().selectSlot(best.slot());
		}
	}
}
