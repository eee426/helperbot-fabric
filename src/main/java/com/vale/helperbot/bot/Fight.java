package com.vale.helperbot.bot;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * Fighting back: the rules of it. Who counts as a threat and which comes first, what it's hit with and when; and for hunting too, the
 * blow itself. How it gets to one is the pathfinder's, by the rules of any other way (see MovementController#errand); a
 * fight has none of its own.
 */
public final class Fight {
	private final BotPlayer bot;
	private boolean on;
	/** The one it's at, till it's dead, has lost interest or it gives up on it. */
	private UUID foe;
	/** Ticks after it without getting a blow in. */
	private int chaseTicks;
	private BlockPos chaseAim;

	Fight(BotPlayer bot) {
		this.bot = bot;
	}

	/**
	 * Fight back, putting its own safety before the task. Threats are mobs (hostile or not, e.g. a
	 * polar bear guarding a cub) that target it or just hit it, and that it can see:
	 * <ul>
	 * <li>ranged attackers within {@link Conduct.Bot#RANGED_ENGAGE_RANGE} come first, since they keep shooting:
	 * it goes after them, to a spot it can hit from;</li>
	 * <li>melee mobs only once actually within reach (it reaches further than they do, so it still
	 * strikes first); before that it just keeps working.</li>
	 * </ul>
	 * One it's at it stays at, going after it if a blow throws it back, till it's dead, or no longer after the bot, or out of sight.
	 * The task is paused meanwhile, the weapon is taken out once and kept in hand (swapping items
	 * resets the attack charge in vanilla), and it only swings at full charge. Afterwards it goes
	 * back to what it was doing, where it was doing it. Tamed pets are never attacked. Returns true while in combat.
	 */
	boolean tick() {
		MovementController movement = bot.movement();
		if (bot.tickCount % Budgets.Bot.IGNORE_TICKS == 0) {
			bot.memory().timed.ignoredUntil.values().removeIf(until -> until < bot.tickCount);
		}
		Mob threat = pickThreat();
		if (threat == null) {
			foe = null;
			if (movement.holder() != BotPlayer.Layer.COMBAT) {
				on = false; // (a new task meanwhile: see MovementController#reset)
			}
			if (on && !movement.headBack()) {
				on = false;
				com.vale.helperbot.trace.Trace.event(bot, "fight.end", "health", bot.getHealth());
				movement.giveBack(BotPlayer.Layer.COMBAT, "周围安全了，回到原来的事");
			}
			return on;
		}
		String name = threat.getType().getDescription().getString();
		if (!on) {
			on = true;
			bot.log((isRanged(threat) ? "被远程怪 " : "遭到 ") + name + " 攻击，暂停任务先打它");
			com.vale.helperbot.trace.Trace.event(bot, "fight.start", "threat", threat, "dist", bot.distanceTo(threat), "ranged", isRanged(threat), "health", bot.getHealth());
			holdWeapon();
		}
		movement.borrow(BotPlayer.Layer.COMBAT);
		if (!threat.getUUID().equals(foe)) {
			foe = threat.getUUID();
			chaseTicks = 0;
			chaseAim = null;
		}
		movement.hands().lookAt(threat.getBoundingBox().getCenter());
		if (Sight.canHit(bot, threat)) {
			movement.stop();
			chaseTicks = 0;
			strike(threat);
			return true;
		}
		// Out of reach: go get it.
		if (++chaseTicks > Budgets.Bot.CHASE_GIVE_UP
				|| movement.status() == MovementController.Status.FAILED) {
			com.vale.helperbot.trace.Trace.remember(bot, "timed.ignoredUntil", threat, threat.blockPosition(), "chased too long or the way failed");
			bot.memory().timed.ignoredUntil.put(threat.getUUID(), bot.tickCount + Budgets.Bot.IGNORE_TICKS);
			bot.log("够不着 " + name + "，先不管它");
			foe = null;
			movement.stop();
			return true;
		}
		BlockPos at = threat.blockPosition();
		// Not on its way (it was within reach a moment ago, then the mob stepped back): it sets off again, even if
		// the mob has barely moved.
		if (chaseAim == null || chaseAim.distSqr(at) > 4 || movement.status() != MovementController.Status.MOVING) {
			movement.errand(Sight.attackSpot(bot, threat), at, "追击");
			chaseAim = at;
		}
		return true;
	}

	/**
	 * A blow at it, which it can reach from here (see Sight#canHit), if one would count now: with the weapon out first (getting here may
	 * have meant digging or laying blocks, and taking it out starts the charge over), charged as far as gives it all its strength, and
	 * not while the mob still shrugs off another of the same. Swung sooner, it would cost the charge for a fifth of the damage or
	 * none. True: it struck.
	 */
	public boolean strike(LivingEntity target) {
		holdWeapon();
		if (bot.getAttackStrengthScale(0.5f) <= GameFacts.FULL_CHARGE || target.invulnerableTime > GameFacts.SHRUGS_OFF_OVER) {
			return false;
		}
		bot.attack(target);
		bot.swing(InteractionHand.MAIN_HAND);
		return true;
	}

	/** Ranged attackers within range first (they keep shooting), else melee mobs within reach, or the one it's at. */
	private Mob pickThreat() {
		if (bot.isGhost()) {
			return null; // nothing targets a ghost, and it hits nothing (a spectator's attack is "look through")
		}
		List<Mob> threats = bot.level().getEntitiesOfClass(Mob.class, bot.getBoundingBox().inflate(Conduct.Bot.RANGED_ENGAGE_RANGE),
				m -> m.isAlive() && (m.getTarget() == bot
						|| (m == bot.getLastHurtByMob() && bot.tickCount - bot.getLastHurtByMobTimestamp() < Budgets.Bot.RECENT_HIT_TICKS))
						&& !(m instanceof TamableAnimal pet && pet.isTame())
						// Like a player, it can't hit what it can't see (e.g. a mob behind the wall).
						&& bot.hasLineOfSight(m));
		Mob best = null;
		for (Mob m : threats) {
			boolean inReach = bot.isWithinEntityInteractionRange(m, 0);
			boolean ignored = bot.memory().timed.ignoredUntil.getOrDefault(m.getUUID(), 0) > bot.tickCount;
			boolean after = (isRanged(m) || m.getUUID().equals(foe)) && bot.distanceTo(m) <= Conduct.Bot.RANGED_ENGAGE_RANGE && !ignored;
			if (!(inReach || after)) {
				continue;
			}
			if (best == null || betterThreat(m, best)) {
				best = m;
			}
		}
		return best;
	}

	private boolean betterThreat(Mob a, Mob b) {
		if (isRanged(a) != isRanged(b)) {
			return isRanged(a);
		}
		return bot.distanceToSqr(a) < bot.distanceToSqr(b);
	}

	private static boolean isRanged(Mob mob) {
		return mob instanceof net.minecraft.world.entity.monster.RangedAttackMob
				|| mob instanceof net.minecraft.world.entity.monster.CrossbowAttackMob;
	}

	/**
	 * Hold the best weapon the player gave it (sword, else axe), if any. Does nothing if one of
	 * that kind is already in hand: every swap resets the attack charge in vanilla.
	 */
	public void holdWeapon() {
		int weapon = bestWeaponSlot();
		if (weapon < 0) {
			return;
		}
		ItemStack held = bot.getMainHandItem();
		boolean swordBest = bot.getInventory().getItem(weapon).is(ItemTags.SWORDS);
		if (held.is(ItemTags.SWORDS) || (!swordBest && held.is(ItemTags.AXES))) {
			return;
		}
		bot.movement().hands().selectSlot(weapon);
	}

	private int bestWeaponSlot() {
		Inventory inv = bot.getInventory();
		int axe = -1;
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			ItemStack stack = inv.getItem(slot);
			if (stack.is(ItemTags.SWORDS)) {
				return slot;
			}
			if (axe < 0 && stack.is(ItemTags.AXES)) {
				axe = slot;
			}
		}
		return axe;
	}
}
