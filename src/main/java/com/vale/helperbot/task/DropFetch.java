package com.vale.helperbot.task;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.guard.ProtectionZones;
import com.vale.helperbot.path.InReach;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Fetching an item off the ground. That's a source like any other: whatever the task wants within its search
 * range is one, whoever dropped it (what the bot just mined, a kill's loot, something a player left
 * behind), picked from among the blocks or mobs there are by WhichOne.
 * <p>
 * Going for it goes through the path planner and follows the item as it moves (sinking, floating,
 * rolling): when it has moved, the plan is made again for where it is now. Nothing moves the bot but
 * the plan. It ends when the item is gone (picked up, or taken or despawned), when it can't
 * get there (then that item is set aside), when it's been picked for the way there was to it and that no longer gets to it
 * (see {@link #startOnTheWay}), or when the way the planner finds costs more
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

	enum Result {
		RUNNING,
		/** It's gone from the ground (picked up, or gone some other way): on to the next source. */
		GONE,
		/** It couldn't get there: set aside (see OutOfReach#tripFailed for how long). */
		UNREACHABLE,
		/** It was picked for the way there was to it, and has come to lie where that doesn't get to it: to be picked anew. */
		ELSEWHERE,
		/** The way the planner finds costs more than the next best source: weighed by that from now on. */
		DEAR
	}

	/** What this fetching remembers (see Memory.Fetching). */
	private final Memory.Fetching memory = new Memory.Fetching();
	/** The order's: what it can't get to, items among it. */
	private final OutOfReach unreachable;
	private final WhichOne which;
	private ItemEntity target;
	private Vec3 aimedAt;
	private int aimedTick;
	private int inRangeTicks;
	/** How many of it are still wanted, and what the task's next best source costs (see {@link #start}). */
	private int needed = 1;
	private java.util.function.DoubleSupplier instead = () -> Double.POSITIVE_INFINITY;
	/** The last route it weighed (see {@link #tooDear}). */
	private Object weighed;
	/** It was picked for the way the movement has to it (see {@link #startOnTheWay}). */
	private boolean onTheWay;

	DropFetch(OutOfReach unreachable, WhichOne which) {
		this.unreachable = unreachable;
		this.which = which;
	}

	void start(BotPlayer bot, ItemEntity e, Mode mode) {
		start(bot, e, mode, 1, () -> Double.POSITIVE_INFINITY);
	}

	/**
	 * Goes for {@code e}. {@code instead} says what the task's next best source costs now, on the scale of
	 * WhichOne#cost (per item it gives): each route the planner makes to the item is weighed against it.
	 */
	void start(BotPlayer bot, ItemEntity e, Mode mode, int needed, java.util.function.DoubleSupplier instead) {
		this.needed = Math.max(1, needed);
		this.instead = instead;
		onTheWay = false;
		goingFor(bot, e, e.position());
		bot.movement().goTo(pickupSpot(bot, e), e.blockPosition(), mode);
	}

	/**
	 * {@code e} was picked for the way there is to it, out of all there was (see WhichOne.WayTo), and the movement is on that way, or there:
	 * {@code lay} is where the item was when the way was looked for. That's the only weighing of it: once it lies still somewhere that way doesn't get
	 * to, it's picked anew ({@link Result#ELSEWHERE}), at what it takes there. Else one that rolls into a ravine would be dug down after, with
	 * others like it all round up here (DF1).
	 */
	void startOnTheWay(BotPlayer bot, ItemEntity e, Vec3 lay) {
		needed = 1;
		instead = () -> Double.POSITIVE_INFINITY;
		onTheWay = true;
		goingFor(bot, e, lay);
	}

	private void goingFor(BotPlayer bot, ItemEntity e, Vec3 lay) {
		weighed = null;
		target = e;
		inRangeTicks = 0;
		memory.falseArrivals = 0;
		aimedAt = lay;
		aimedTick = bot.tickCount;
		bot.log("去捡地上的" + e.getItem().getHoverName().getString() + "（" + e.blockPosition().toShortString() + "）");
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
			if (++inRangeTicks == Budgets.Steps.IN_RANGE_TICKS && !e.hasPickUpDelay()) {
				bot.log("异常：已经在拾取范围里 " + Budgets.Steps.IN_RANGE_TICKS / 20 + " 秒，" + e.getItem().getHoverName().getString()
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
			unreachable.tripFailed(bot, e);
			target = null;
			return Result.UNREACHABLE;
		}
		// Moved since the plan was made, or the plan is over (its goal was where the item used to be).
		boolean moved = aimedAt == null || e.position().distanceTo(aimedAt) > Budgets.Steps.REAIM_DISTANCE;
		boolean idle = m.status() != MovementController.Status.MOVING;
		boolean near = bot.distanceTo(e) <= Budgets.Movement.FOLLOW_RANGE;
		if (moved && onTheWay) {
			if (m.wayReaches(List.of(e), x -> pickupSpot(bot, x), ItemEntity::blockPosition) != null) {
				moved = false; // (not out of reach from where the way ends)
			} else if (lies(e) || afloat(e) && idle && !near) {
				target = null;
				return Result.ELSEWHERE;
			} else if (!afloat(e)) {
				return Result.RUNNING; // (falling or rolling: where to isn't known yet. Afloat it may never lie still: it's followed.)
			}
		}
		if (moved) {
			memory.falseArrivals = 0; // (where it was, it may well have been there)
		}
		if (idle && !moved && m.status() == MovementController.Status.ARRIVED && ++memory.falseArrivals >= 3) {
			// The planner's idea of where it stands and what it reaches isn't what happens: a bug to
			// fix there, not something to work around here.
			bot.log("异常：规划认为到了" + e.getItem().getHoverName().getString() + "的拾取范围，实际差一点（机器人 "
					+ String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f，物品 %.2f, %.2f, %.2f", bot.getX(), bot.getY(), bot.getZ(),
					e.getX(), e.getY(), e.getZ()) + "）。这是 bug，请把这段日志发给开发者；先不管它");
			unreachable.never(bot, e, "arrived 3 times without picking it up, at " + bot.position());
			target = null;
			return Result.UNREACHABLE;
		}
		if (idle && !near) {
			m.goTo(pickupSpot(bot, e), e.blockPosition(), mode);
			aimedAt = e.position();
			aimedTick = bot.tickCount;
		} else if (idle || (near && moved && bot.tickCount - aimedTick >= Budgets.Steps.REAIM_TICKS)) {
			aim(bot, mode, !idle);
		}
		return Result.RUNNING;
	}

	/** In water, or, one that lava does nothing to, in that. */
	private static boolean afloat(ItemEntity e) {
		return e.isInWater() || e.isInLava();
	}

	/** It has come to lie somewhere: on the ground, and as good as still (as vanilla has it, see ItemEntity#tick). */
	private static boolean lies(ItemEntity e) {
		return e.onGround() && e.getDeltaMovement().horizontalDistanceSqr() <= 1e-5;
	}

	/**
	 * Each new route to the item, weighed again by what the planner says it takes (not the straight line
	 * the choice went by: see WhichOne#cost) against the task's next best source; if it's dearer, the
	 * task goes there first, and the item is weighed by its route from now on (see WhichOne#priced).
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
		which.priced(e, left);
		double each = left / WhichOne.gives(e, needed);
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

	static boolean inPickupRange(BotPlayer bot, ItemEntity e) {
		return pickupBox(bot.getBoundingBox()).intersects(e.getBoundingBox());
	}

	/** The box vanilla uses for a player picking things up, round the body: a block wider each side, half a block up and down. */
	private static AABB pickupBox(AABB body) {
		return body.inflate(1.0, 0.5, 1.0);
	}

	/** The same, standing (see MineSpot#standing), not as it is now: swimming, 0.6 tall, an item under the ice was out of reach of every cell (W42). The feet at 0, 0, 0. */
	private static AABB pickupStanding(BotPlayer bot) {
		var size = com.vale.helperbot.path.MineSpot.standing(bot);
		double half = size.width() / 2;
		return pickupBox(new AABB(-half, 0, -half, half, size.height(), half));
	}

	/**
	 * Where what a block mined at {@code from} drops comes to lie, straight down from there: on the first thing under it, or afloat; null: nowhere, it
	 * falls into lava (one that doesn't mind lies on that) or out of the world.
	 */
	static Vec3 landsAt(ServerLevel level, BlockPos from, Item item) {
		BlockPos.MutableBlockPos p = from.mutable();
		while (p.move(0, -1, 0).getY() >= level.getMinY()) {
			BlockState state = level.getBlockState(p);
			if (state.getFluidState().is(FluidTags.LAVA) && new ItemStack(item).canBeHurtBy(level.damageSources().lava())) {
				return null;
			}
			double top = state.getFluidState().isEmpty() ? state.getCollisionShape(level, p).max(Direction.Axis.Y) : 1;
			if (top > 0) { // (nothing there: minus infinity)
				return new Vec3(from.getX() + 0.5, p.getY() + top, from.getZ() + 0.5);
			}
		}
		return null;
	}

	/**
	 * Ticks at the least, by the cell it stands in, from there to where it picks up what a block mined at {@code from} drops (see
	 * {@link #landsAt}): as far as it's short of that, in a straight line.
	 */
	static ToDoubleFunction<BlockPos> toDropOf(BotPlayer bot, BlockPos from, Item item, Mode mode) {
		Vec3 lies = landsAt(bot.level(), from, item);
		if (lies == null) {
			return feet -> 0; // (not one to mine for it, see GatherTask#stillGood)
		}
		InReach in = InReach.box(pickupStanding(bot), EntityType.ITEM.getDimensions().makeBoundingBox(lies), lies, 0);
		return feet -> mode.ticks(in.shortBy(Vec3.atBottomCenterOf(feet)));
	}

	/**
	 * Path goal: standing (or swimming) in this cell, the pickup box touches the item where it is now.
	 * At the height the plan has the feet at there (see PathGoal#test): a spot it stands on only once it has laid a block under it, or dug it out, isn't one in
	 * the world as it is now. Going by the world, an item up a tree, with nowhere to stand by it but on
	 * a pillar, was searched for to the end, twice, and then left.
	 */
	static PathGoal pickupSpot(BotPlayer bot, ItemEntity e) {
		// The pickup box round the feet touching the item's box, which is where the item is (see InReach). Only
		// where it can stand (a spot it stands on only once it's laid a block or dug isn't one now); a ghost in
		// a protected chunk doesn't pick anything up.
		return InReach.box(pickupStanding(bot), e.getBoundingBox(), e.position(), 0).goal((w, p, planned) ->
				!Double.isNaN(PathGoal.floorAt(w, p, planned)) && !ProtectionZones.isProtected(w, p));
	}
}
