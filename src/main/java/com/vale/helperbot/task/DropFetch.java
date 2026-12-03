package com.vale.helperbot.task;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Items lying on the ground, as a source like any other: whatever the task wants within its search
 * range is one, whoever dropped it (what the bot just mined, a kill's loot, something a player left
 * behind), weighed against blocks and mobs on the same scale, by what it takes to get each.
 * <p>
 * Fetching one goes through the path planner and follows the item as it moves (sinking, floating,
 * rolling): when it has moved, the plan is made again for where it is now. Nothing moves the bot but
 * the plan. It ends when the item is gone (picked up, or taken or despawned), when the planner
 * finds no way to it (then that item is set aside), or when the way the planner finds costs more
 * than the task's next best source (see {@link #start}; then it's weighed by that way from then on):
 * either way the task picks its next source.
 * <p>
 * It replaced a layer that collected only what the bot itself had dropped, followed each item
 * towards where it was when the chase began, nudged the bot off its planned spot at the end, and gave
 * an item up for good after 10 seconds: under water the bot swam almost up to a flint sinking into
 * the hole it had dug, stopped where the item had been, got stuck off-centre at the hole's edge,
 * and never went back for it.
 */
final class DropFetch {
	/** Re-plan once the item has moved this far from where the plan was made for. */
	private static final double REAIM_DISTANCE = 0.25;
	/** But not more often than this (a plan needs a tick or two to come back from the background). */
	private static final int REAIM_TICKS = 5;
	/** In pickup range this long with nothing picked up: something the plan didn't foresee (logged). */
	private static final int IN_RANGE_TICKS = 40;

	enum Result {
		RUNNING,
		/** It's gone from the ground (picked up, or gone some other way): on to the next source. */
		GONE,
		/** The planner finds no way to it: set aside. */
		UNREACHABLE,
		/** The way the planner finds costs more than the next best source: weighed by that from now on. */
		DEAR
	}

	private ItemEntity target;
	private Vec3 aimedAt;
	private int aimedTick;
	private int inRangeTicks;
	/** Times the plan said "there, in reach of it" and it wasn't, the item not having moved. */
	private int falseArrivals;
	private final Set<UUID> unreachable = new HashSet<>();
	/** How many of it are still wanted, and what the task's next best source costs (see {@link #start}). */
	private int needed = 1;
	private java.util.function.DoubleSupplier instead = () -> Double.POSITIVE_INFINITY;
	/** The last route it weighed (see {@link #tooDear}). */
	private Object weighed;
	/**
	 * Items it has had a route to (see {@link #tooDear}): the ticks the planner last gave for the way
	 * there, with the item where. They're weighed by that, while the item stays put (see {@link #cost}),
	 * not given up for good: what it just mined by its feet was once a hair dearer than the next block,
	 * and was left lying. (Taken less what walking from there may have saved, it came out cheapest again
	 * a few steps on, was gone for, found dear, and so round and round.)
	 */
	private record Known(double ticks, Vec3 itemAt) {
	}

	private final java.util.Map<UUID, Known> known = new java.util.HashMap<>();

	/** Wanted items lying within {@code radius}: not in protected chunks, not ones it found no way to. */
	List<ItemEntity> nearby(BotPlayer bot, Item item, double radius) {
		return bot.level().getEntitiesOfClass(ItemEntity.class, bot.getBoundingBox().inflate(radius),
				e -> e.isAlive() && e.getItem().is(item) && !unreachable.contains(e.getUUID())
						&& !ProtectionZones.isProtected(bot.level(), e.blockPosition()));
	}

	/** How many lie within {@code radius} (see {@link #nearby}). */
	int lying(BotPlayer bot, Item item, double radius) {
		int n = 0;
		for (ItemEntity e : nearby(bot, item, radius)) {
			n += e.getItem().getCount();
		}
		return n;
	}

	/** Of what lies around, the cheapest to get (null: none), its cost, and how many lie there in all. */
	record Best(ItemEntity item, double cost, int lying) {
	}

	/** The cheapest of {@link #nearby} by {@link #cost}, for a task weighing it against its other sources. */
	Best best(BotPlayer bot, Item item, double radius, int needed) {
		ItemEntity best = null;
		double bestCost = Double.MAX_VALUE;
		int lying = 0;
		for (ItemEntity e : nearby(bot, item, radius)) {
			lying += e.getItem().getCount();
			double c = cost(bot, e, needed, known.get(e.getUUID()));
			if (c < bestCost) {
				bestCost = c;
				best = e;
			}
		}
		return new Best(best, bestCost, lying);
	}

	/**
	 * What getting it takes, per item, on the scale of a block's cost (MineCost#cost): the way there.
	 * Under water, it used to be a whole dive from the surface, with the bot right next to it: a squid
	 * ten blocks off won over the ink at its feet. Whether the breath lasts is for the planner to say.
	 */
	static double cost(BotPlayer bot, ItemEntity e, int needed, Known known) {
		double way = bot.distanceTo(e) / Mode.DEFAULT.speed();
		if (known != null && e.position().distanceTo(known.itemAt()) <= REAIM_DISTANCE) {
			way = Math.max(way, known.ticks()); // the planner's word on the way, the last it gave
		}
		return way / Math.max(1, Math.min(e.getItem().getCount(), needed));
	}

	boolean active() {
		return target != null;
	}

	void start(BotPlayer bot, ItemEntity e, Mode mode) {
		start(bot, e, mode, 1, () -> Double.POSITIVE_INFINITY);
	}

	/**
	 * Goes for {@code e}. {@code instead} says what the task's next best source costs now, on the scale of
	 * {@link #cost} (per item it gives): each route the planner makes to the item is weighed against it.
	 */
	void start(BotPlayer bot, ItemEntity e, Mode mode, int needed, java.util.function.DoubleSupplier instead) {
		this.needed = Math.max(1, needed);
		this.instead = instead;
		weighed = null;
		target = e;
		inRangeTicks = 0;
		falseArrivals = 0;
		bot.log("去捡地上的" + e.getItem().getHoverName().getString() + "（" + e.blockPosition().toShortString() + "）");
		bot.movement().goTo(pickupSpot(bot, e), e.blockPosition(), mode);
		aimedAt = e.position();
		aimedTick = bot.tickCount;
	}

	void stop() {
		target = null;
	}

	Result tick(BotPlayer bot, Mode mode) {
		ItemEntity e = target;
		if (e == null || !e.isAlive()) {
			target = null;
			return Result.GONE;
		}
		if (inPickupRange(bot, e)) {
			// Vanilla picks it up (once its pickup delay is over, and there's room in the bag).
			if (++inRangeTicks == IN_RANGE_TICKS && !e.hasPickUpDelay()) {
				bot.log("异常：已经在拾取范围里 " + IN_RANGE_TICKS / 20 + " 秒，" + e.getItem().getHoverName().getString()
						+ "还没吸进来（背包空位 " + bot.getInventory().getFreeSlot() + "）。这是 bug，请把这段日志发给开发者");
			}
			return Result.RUNNING;
		}
		inRangeTicks = 0;
		MovementController m = bot.movement();
		if (tooDear(bot, e, m)) {
			target = null;
			return Result.DEAR;
		}
		if (m.status() == MovementController.Status.FAILED) {
			bot.log("去" + e.getItem().getHoverName().getString() + "那里的路找不到（" + m.failReason() + "），先不管它");
			unreachable.add(e.getUUID());
			target = null;
			return Result.UNREACHABLE;
		}
		// Moved since the plan was made, or the plan is over (its goal was where the item used to be).
		boolean moved = aimedAt == null || e.position().distanceTo(aimedAt) > REAIM_DISTANCE;
		boolean idle = m.status() != MovementController.Status.MOVING;
		if (idle && !moved && m.status() == MovementController.Status.ARRIVED && ++falseArrivals >= 3) {
			// The planner's idea of where it stands and what it reaches isn't what happens: a bug to
			// fix there, not something to work around here.
			bot.log("异常：规划认为到了" + e.getItem().getHoverName().getString() + "的拾取范围，实际差一点（机器人 "
					+ String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f，物品 %.2f, %.2f, %.2f", bot.getX(), bot.getY(), bot.getZ(),
					e.getX(), e.getY(), e.getZ()) + "）。这是 bug，请把这段日志发给开发者；先不管它");
			unreachable.add(e.getUUID());
			target = null;
			return Result.UNREACHABLE;
		}
		boolean near = bot.distanceTo(e) <= MovementController.FOLLOW_RANGE;
		if (idle && !near) {
			m.goTo(pickupSpot(bot, e), e.blockPosition(), mode);
			aimedAt = e.position();
			aimedTick = bot.tickCount;
		} else if (idle || (near && moved && bot.tickCount - aimedTick >= REAIM_TICKS)) {
			aim(bot, mode, !idle);
		}
		return Result.RUNNING;
	}

	/**
	 * Each new route to the item, weighed again by what the planner says it takes (not the straight line
	 * the choice went by: see {@link #cost}) against the task's next best source; if it's dearer, the
	 * task goes there first, and the item is weighed by its route from now on (see {@link Known}). A block mined by a
	 * ravine rolled in and was gone after, the bot digging stairs down 20 blocks bare-handed, with
	 * dirt all round it on top a second a block (S1s, DF1): the item was chosen next to the bot and
	 * fell, and nothing asked again.
	 */
	private boolean tooDear(BotPlayer bot, ItemEntity e, MovementController m) {
		Object route = m.route();
		if (route == null || route == weighed) {
			return false;
		}
		weighed = route;
		double left = m.ticksLeftOnRoute();
		if (Double.isNaN(left)) {
			return false; // (not yet a way to the goal: the next stretch is weighed when there is)
		}
		known.put(e.getUUID(), new Known(left, e.position()));
		double each = left / Math.max(1, Math.min(e.getItem().getCount(), needed));
		double other = instead.getAsDouble();
		if (each <= other) {
			return false;
		}
		bot.log(String.format(java.util.Locale.ROOT, "去捡地上的%s（%s）要 %.1f 秒，别处的一个只要 %.1f 秒，先去别处",
				e.getItem().getHoverName().getString(), e.blockPosition().toShortString(), each / 20, other / 20));
		return true;
	}

	/** Plans (again) for where the item is now. */
	private void aim(BotPlayer bot, Mode mode, boolean moving) {
		PathGoal goal = pickupSpot(bot, target);
		if (moving) {
			bot.movement().retarget(goal, target.blockPosition());
		} else {
			bot.movement().follow(goal, target.blockPosition(), mode);
		}
		aimedAt = target.position();
		aimedTick = bot.tickCount;
	}

	/** The box vanilla uses for a player picking things up. */
	static boolean inPickupRange(BotPlayer bot, ItemEntity e) {
		return bot.getBoundingBox().inflate(1.0, 0.5, 1.0).intersects(e.getBoundingBox());
	}

	/**
	 * Path goal: standing (or swimming) in this cell, the pickup box touches the item where it is now.
	 * At the height the plan has the feet at there (see PathGoal#test): a spot it stands on only once it has laid a block under it, or dug it out, isn't one in
	 * the world as it is now. Going by the world, an item up a tree, with nowhere to stand by it but on
	 * a pillar, was searched for to the end, twice, and then left.
	 */
	private static PathGoal pickupSpot(BotPlayer bot, ItemEntity e) {
		AABB itemBox = e.getBoundingBox();
		// Standing where it picks up (see MineSpot#standing), not as it is now: swimming, 0.6 tall, an
		// item under the ice was out of reach of every cell (W42).
		var size = com.vale.helperbot.path.MineSpot.standing(bot);
		double half = size.width() / 2, height = size.height();
		// The pickup box round the feet (a block wider each side, half a block up and down): its far corner
		// from the feet, and the item's far corner from where it is (see MineSpot#farthest). The item's
		// own size was left out: a few tenths short.
		AABB pickup = new AABB(-half, 0, -half, half, height, half).inflate(1.0, 0.5, 1.0);
		double reach = com.vale.helperbot.path.MineSpot.farthest(pickup, net.minecraft.world.phys.Vec3.ZERO)
				+ com.vale.helperbot.path.MineSpot.farthest(itemBox, e.position());
		return PathGoal.withReach((w, p, planned) -> {
			double floor = PathGoal.floorAt(w, p, planned);
			// A ghost in a protected chunk doesn't pick anything up.
			if (Double.isNaN(floor) || ProtectionZones.isProtected(w, p)) {
				return false;
			}
			double cx = p.getX() + 0.5, cz = p.getZ() + 0.5;
			return new AABB(cx - half, floor, cz - half, cx + half, floor + height, cz + half)
					.inflate(1.0, 0.5, 1.0).intersects(itemBox);
		}, reach);
	}
}
