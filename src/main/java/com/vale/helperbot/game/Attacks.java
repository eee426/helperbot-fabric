package com.vale.helperbot.game;

import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.BreakTimes;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.CrossbowAttackMob;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.entity.projectile.throwableitemprojectile.AbstractThrownPotion;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * What a mob can do to it, and how, as the game has it: how far it strikes and how often, how fast it comes, when it lets fly; and how
 * a thing in the air goes on from where it is. Numbers only: what to do about them is for whoever asks (see bot/Threats).
 */
public final class Attacks {
	private Attacks() {
	}

	/** Mob.DEFAULT_ATTACK_REACH: from its box to the other's, across. */
	private static final double REACH = Math.sqrt(2.04) - 0.6;

	/** Ticks between two blows of a mob (MeleeAttackGoal#resetAttackCooldown). */
	public static final int STRIKES_EVERY = 20;

	/** Ticks a mob draws a bow before it lets fly (RangedBowAttackGoal#tick). */
	private static final int DRAWS = 20;

	/** Of its speed on the ground, what a mob keeps a tick (LivingEntity#travelInAir, the friction of most blocks). */
	private static final double KEEPS = 0.6 * 0.91;

	/** It comes up to its target to strike it, with what it has in hand now: a skeleton without its bow does, and most drowned. */
	public static boolean byHand(Mob mob) {
		if (mob instanceof AbstractSkeleton) {
			return !mob.isHolding(Items.BOW);
		}
		if (mob instanceof Drowned) {
			return !mob.isHolding(Items.TRIDENT);
		}
		return mob instanceof CrossbowAttackMob ? !mob.isHolding(Items.CROSSBOW) : !(mob instanceof RangedAttackMob) && blow(mob) > 0;
	}

	/** How far from its box it strikes, across (Mob#isWithinMeleeAttackRange). */
	public static double reach(Mob mob) {
		var held = mob.getActiveItem().get(net.minecraft.core.component.DataComponents.ATTACK_RANGE);
		return held == null ? REACH : held.effectiveMaxRange(mob);
	}

	/** Ticks till it can strike {@code at} again, going by when it last did. */
	public static int strikesIn(Mob mob, LivingEntity at) {
		int since = mob.swinging ? mob.swingTime : mob.getLastHurtMob() == at ? mob.tickCount - mob.getLastHurtMobTimestamp() : STRIKES_EVERY;
		return Math.max(0, STRIKES_EVERY - since);
	}

	/** What a blow of it takes, all its strength behind it, before armour. */
	public static double blow(LivingEntity who) {
		return who.getAttribute(Attributes.ATTACK_DAMAGE) == null ? 0 : who.getAttributeValue(Attributes.ATTACK_DAMAGE);
	}

	/** So many whole ticks of a charge, but for a hair: the game's own sums come out that much short of full, a sword's speed is 1.5999999. */
	private static double whole(double ticks) {
		return Math.ceil(ticks - 1e-3);
	}

	/** Ticks till a blow of its is charged in full, with what it has in hand; sooner it's worth a fifth, and the rest by the square of the charge (Player#baseDamageScaleFactor). */
	public static int chargedIn(Player who) {
		return Math.max(0, (int) whole((1 - who.getAttackStrengthScale(0.5f)) * who.getCurrentItemAttackStrengthDelay()));
	}

	/** One weapon, or the bare hand (slot -1): the damage of a blow with all its strength, before armour, and the ticks from one that counts to the next. */
	public record Weapon(int slot, double damage, double every) {
		/** Hurts more than that one, blow after blow. */
		public boolean beats(Weapon other) {
			return damage / every > other.damage / other.every;
		}

		/** Ticks it takes to kill one with that much health left, blow after blow. Its armour isn't counted, nor that it may hit back or keep off: with a monster it comes to about twice that (docs/data/which-prey-2027-01-01.txt). */
		public double kills(double health) {
			return Math.ceil(health / damage) * every;
		}
	}

	/**
	 * What in this bag hurts most, blow after blow: sword, axe, pickaxe, whatever has the numbers, but for one worn down to its last point (see
	 * BreakTimes#usedUp). Each blow is let charge in full (see {@link #chargedIn}); sooner than {@link GameFacts#SHRUGS_OFF_OVER} ticks after the last, it would be worth nothing.
	 */
	public static Weapon best(LivingEntity who, Inventory bag) {
		Weapon best = weapon(who, -1, ItemStack.EMPTY);
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			ItemStack stack = bag.getItem(slot);
			if (!stack.isEmpty() && !BreakTimes.usedUp(stack)) {
				Weapon w = weapon(who, slot, stack);
				if (w.beats(best)) {
					best = w;
				}
			}
		}
		return best;
	}

	/** This one, or the bare hand for an empty stack. */
	public static Weapon weapon(LivingEntity who, int slot, ItemStack stack) {
		double[] bare = Vitals.baseAttack(who), add = Vitals.attackBonus(stack);
		return new Weapon(slot, bare[0] + add[0], Math.max(GameFacts.SHRUGS_OFF_OVER, whole(20 / Math.max(0.1, bare[1] + add[1]) - 0.5)));
	}

	/** Blocks a tick it comes at on foot, going at it: pushed by the square of its speed, as mobs are (Mob#setSpeed, LivingEntity#moveRelative). */
	public static double pace(Mob mob) {
		double speed = Math.max(mob.getSpeed(), mob.getAttributeValue(Attributes.MOVEMENT_SPEED));
		return speed * speed / (1 - KEEPS);
	}

	/** Ticks till it lets fly, drawing a bow now; -1: it isn't, or there's no telling. */
	public static int looseIn(Mob mob) {
		return mob.isUsingItem() && mob.getUseItem().is(Items.BOW) ? Math.max(1, DRAWS - mob.getTicksUsingItem()) : -1;
	}

	/** The arrow it would let fly from there at one whose feet are here, if it didn't miss (AbstractSkeleton#performRangedAttack). */
	public static Flight shot(Mob mob, double fromX, double fromY, double fromZ, double x, double y, double z) {
		double up = fromY + mob.getEyeHeight() - 0.1, dx = x - fromX, dz = z - fromZ;
		double dy = y + 1.8 / 3 - up + Math.sqrt(dx * dx + dz * dz) * 0.2, far = Math.sqrt(dx * dx + dy * dy + dz * dz), v = 1.6 / far;
		return new Flight(Kind.ARROW, null, fromX, up, fromZ, dx * v, dy * v, dz * v, 0.05, 0, 0);
	}

	/** Those in the air within {@code range} of it that would hurt it, each on from where it is now. */
	public static java.util.List<Flight> flying(LivingEntity at, double range) {
		java.util.List<Flight> all = new java.util.ArrayList<>();
		for (Projectile p : at.level().getEntitiesOfClass(Projectile.class, at.getBoundingBox().inflate(range), p -> p.getOwner() != at)) {
			Vec3 v = p.getDeltaMovement();
			Kind kind = kind(p);
			if (kind != null && v.lengthSqr() > 0.01) { // (else it's stuck in something)
				all.add(new Flight(kind, at.level(), p.getX(), p.getY(), p.getZ(), v.x, v.y, v.z, p.getGravity(), p instanceof AbstractHurtingProjectile h ? h.accelerationPower : 0, p.tickCount));
			}
		}
		return all;
	}

	/** Null: it does no harm, or there's no dodging it (a shulker's bullet comes after it). */
	private static Kind kind(Projectile p) {
		if (p instanceof AbstractArrow a) {
			return a.isNoPhysics() ? null : p instanceof ThrownTrident ? Kind.TRIDENT : Kind.ARROW; // (one on its way back to who threw it goes through things)
		}
		if (p instanceof AbstractThrownPotion t) {
			var in = t.getItem().get(net.minecraft.core.component.DataComponents.POTION_CONTENTS);
			return in != null && in.getAllEffects().iterator().hasNext() && !in.getAllEffects().iterator().next().getEffect().value().isBeneficial() ? Kind.POTION : null;
		}
		return p instanceof SmallFireball ? Kind.FIRE_CHARGE : p instanceof LargeFireball || p instanceof WitherSkull ? Kind.FIREBALL : null;
	}

	/**
	 * What flies, by how the game moves it. {@code keeps}: of its speed, a tick, in the air and in water; {@code movesFirst}: it goes, then is slowed and falls (else the
	 * other way round); {@code hurts}: what a hit takes, before armour (an arrow by its speed); {@code blast}: how far off it still hurts where it lands.
	 */
	private enum Kind {
		ARROW(0.99, 0.6, true, 0, 0), TRIDENT(0.99, 0.99, true, 8, 0), POTION(0.99, 0.8, false, 6, 4), FIRE_CHARGE(0.95, 0.8, false, 5, 0), FIREBALL(0.95, 0.8, false, 6, 2);

		final double keeps, keepsWet, hurts, blast;
		final boolean movesFirst;

		Kind(double keeps, double keepsWet, boolean movesFirst, double hurts, double blast) {
			this.keeps = keeps;
			this.keepsWet = keepsWet;
			this.movesFirst = movesFirst;
			this.hurts = hurts;
			this.blast = blast;
		}
	}

	/** A thing in the air (or the water), and where it goes by itself a tick at a time, as the game moves it (AbstractArrow, ThrowableProjectile, AbstractHurtingProjectile: tick). */
	public static final class Flight {
		/** Where it is, and where it was a tick before. */
		public double x, y, z, fromX, fromY, fromZ;
		private double vx, vy, vz;
		private final Kind kind;
		/** Where there may be water on its way; null: taken to be none. */
		private final Level level;
		private final double falls, pushed;
		private int age;

		private Flight(Kind kind, Level level, double x, double y, double z, double vx, double vy, double vz, double falls, double pushed, int age) {
			this.kind = kind;
			this.level = level;
			this.x = x;
			this.y = y;
			this.z = z;
			this.vx = vx;
			this.vy = vy;
			this.vz = vz;
			this.falls = falls;
			this.pushed = pushed;
			this.age = age;
		}

		/** As it is now, to keep. */
		public Flight copy() {
			Flight f = new Flight(kind, level, x, y, z, vx, vy, vz, falls, pushed, age);
			f.fromX = fromX;
			f.fromY = fromY;
			f.fromZ = fromZ;
			return f;
		}

		/** A tick on. */
		public void go() {
			fromX = x;
			fromY = y;
			fromZ = z;
			boolean wet = level != null && BlockTable.water(level, BlockPos.containing(x, y, z));
			double keeps = wet ? kind.keepsWet : kind.keeps;
			if (kind.movesFirst) {
				x += vx;
				y += vy;
				z += vz;
				vx *= keeps;
				vy = vy * keeps - falls;
				vz *= keeps;
			} else {
				double push = pushed == 0 ? 0 : pushed / Math.sqrt(vx * vx + vy * vy + vz * vz);
				vx = (vx + vx * push) * keeps;
				vy = (vy + vy * push - falls) * keeps;
				vz = (vz + vz * push) * keeps;
				x += vx;
				y += vy;
				z += vz;
			}
			age++;
		}

		/** What it takes from whoever it hits, before armour: an arrow 2 for each block a tick it goes, rounded up. */
		public double hurts() {
			return kind == Kind.ARROW ? Math.ceil(2 * Math.sqrt(vx * vx + vy * vy + vz * vz)) : kind.hurts;
		}

		/** Bursting where it lands, what it takes from one that far off: a splash less by the distance, an explosion by the game's own sum (ExplosionDamageCalculator#getEntityDamageAmount). */
		public double blast(double off) {
			if (off >= kind.blast) {
				return 0;
			}
			double near = 1 - off / kind.blast;
			return kind == Kind.POTION ? kind.hurts * near : (near * near + near) / 2 * 7 * kind.blast + 1;
		}

		/** From how far off where it lands it hurts (see {@link #blast}); 0: it has to hit. */
		public double burst() {
			return kind.blast;
		}

		/** Going this tick, does it hit a body standing there, {@code half} wide each way and {@code high}? (ProjectileUtil#getManyEntityHitResult) */
		public boolean hit(double bodyX, double bodyY, double bodyZ, double half, double high) {
			// Into the body itself, or into what counts for it round it, more the longer it has flown (#computeMargin). In that already it has to get to the body.
			double margin = Math.max(0, Math.min(0.3, (age - 2) / 20.0));
			return enters(bodyX, bodyY, bodyZ, half, high, 0) || margin > 0 && enters(bodyX, bodyY, bodyZ, half, high, margin);
		}

		/** The line from where it was to where it is comes into that box from outside (AABB#clip). */
		private boolean enters(double bodyX, double bodyY, double bodyZ, double half, double high, double margin) {
			double in = Double.NEGATIVE_INFINITY, out = Double.POSITIVE_INFINITY;
			for (int axis = 0; axis < 3; axis++) {
				double from = axis == 0 ? fromX : axis == 1 ? fromY : fromZ, by = (axis == 0 ? x : axis == 1 ? y : z) - from;
				double low = (axis == 0 ? bodyX - half : axis == 1 ? bodyY : bodyZ - half) - margin, top = (axis == 0 ? bodyX + half : axis == 1 ? bodyY + high : bodyZ + half) + margin;
				if (Math.abs(by) < 1e-9) {
					if (from <= low || from >= top) {
						return false;
					}
					continue;
				}
				double a = (low - from) / by, b = (top - from) / by;
				in = Math.max(in, Math.min(a, b));
				out = Math.min(out, Math.max(a, b));
			}
			return in >= 0 && in <= 1 && in <= out;
		}
	}
}
