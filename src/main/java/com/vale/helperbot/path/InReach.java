package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Standing in a cell, is something in reach: a part of the bot (its eye, or a box round its feet: what
 * it picks up with) within a distance of a part of the target (a point, a box). The one reckoning for
 * mining and scooping (see MineSpot#reachGoal), hitting (see Sight#attackSpot) and picking up (see
 * DropFetch): from one description, whether it's in reach from a cell ({@link #test}), how far off it
 * still may be ({@link #reach}) and where that's measured from ({@link #point}), so the three can't
 * disagree. Each of those goals had its own test and wrote its reach out by hand, and each was short
 * in its own way: a mob's size its larger side, not its far corner; an item's own size left out; the
 * rounding to cells left out by all (W64). Whether it's in sight, and what's to be mined for that, is
 * each goal's own business; so is anything else it asks of the spot.
 *
 * <p>The feet in a cell are at its middle across, at the floor the plan has there (see
 * PathGoal#floorAt), its bottom where it can't stand (water): where every goal's eye and box are from.
 */
public final class InReach {
	/** The bot's eye this far over its feet; NaN where its part is {@link #around} instead. */
	private final double eyeHeight;
	/** The bot's part as a box round its feet (the feet at 0, 0, 0); null for the eye. */
	private final AABB around;
	/** The target's part: a box, or a point (a box with no size, see {@link #at}). */
	private final AABB target;
	/** Where the target is: its reach is measured from here (an entity's position, a block's middle). */
	private final Vec3 point;
	private final double distance;

	private InReach(double eyeHeight, AABB around, AABB target, Vec3 point, double distance) {
		this.eyeHeight = eyeHeight;
		this.around = around;
		this.target = target;
		this.point = point;
		this.distance = distance;
	}

	/** The eye ({@code eyeHeight} over the feet) within {@code distance} of {@code target}, which is at {@code point}. */
	public static InReach eye(double eyeHeight, AABB target, Vec3 point, double distance) {
		return new InReach(eyeHeight, null, target, point, distance);
	}

	/** The box {@code around} the feet (the feet at 0, 0, 0) within {@code distance} of {@code target}, which is at {@code point}. */
	public static InReach box(AABB around, AABB target, Vec3 point, double distance) {
		return new InReach(Double.NaN, around, target, point, distance);
	}

	/** A point as a target's part. */
	public static AABB at(Vec3 p) {
		return new AABB(p, p);
	}

	/** Where the feet are standing in {@code feet} at {@code floor}: the cell's middle across, the floor up (see the class's doc). */
	public static Vec3 feetAt(BlockGetter world, BlockPos feet, double floor) {
		floor = PathGoal.floorAt(world, feet, floor);
		return new Vec3(feet.getX() + 0.5, Double.isNaN(floor) ? feet.getY() : floor, feet.getZ() + 0.5);
	}

	/** The eye, standing there (for what's in sight from it); for a box, where the feet are. */
	public Vec3 eye(BlockGetter world, BlockPos feet, double floor) {
		Vec3 f = feetAt(world, feet, floor);
		return around == null ? f.add(0, eyeHeight, 0) : f;
	}

	/** Standing in {@code feet} at {@code floor}, the bot's part is within the distance of the target's. */
	public boolean test(BlockGetter world, BlockPos feet, double floor) {
		Vec3 f = feetAt(world, feet, floor);
		if (around == null) {
			return target.distanceToSqr(f.add(0, eyeHeight, 0)) <= distance * distance;
		}
		AABB b = around.move(f);
		double dx = Math.max(0, Math.max(b.minX - target.maxX, target.minX - b.maxX));
		double dy = Math.max(0, Math.max(b.minY - target.maxY, target.minY - b.maxY));
		double dz = Math.max(0, Math.max(b.minZ - target.maxZ, target.minZ - b.maxZ));
		return dx * dx + dy * dy + dz * dz <= distance * distance;
	}

	/**
	 * Furthest the feet may be from {@link #point} where it's in reach (see PathGoal#reach): the bot's
	 * part's far corner from its feet, the distance, the target's part's far corner from where it is.
	 */
	public double reach() {
		double bot = around == null ? eyeHeight : farthest(around, Vec3.ZERO);
		return bot + distance + farthest(target, point);
	}

	/** Where its reach is measured from (see PathGoal#measuredFrom). */
	public Vec3 point() {
		return point;
	}

	/** A goal: in reach from there, and {@code also} holds there (anything else the goal asks of the spot). */
	public PathGoal goal(PathGoal also) {
		InReach in = this;
		return new PathGoal() {
			@Override
			public boolean test(BlockGetter world, BlockPos feet, double floor) {
				return in.test(world, feet, floor) && also.test(world, feet, floor);
			}

			@Override
			public double reach() {
				return in.reach();
			}

			@Override
			public Vec3 measuredFrom() {
				return in.point();
			}
		};
	}

	/**
	 * Furthest any point of {@code box} is from {@code from}: what a reach adds for a thing's size, from
	 * where it is to its far corner. Its larger side was taken for that: a squid, 0.8 a side, has a
	 * corner 0.98 off its position (the middle of its bottom).
	 */
	public static double farthest(AABB box, Vec3 from) {
		double dx = Math.max(Math.abs(box.minX - from.x), Math.abs(box.maxX - from.x));
		double dy = Math.max(Math.abs(box.minY - from.y), Math.abs(box.maxY - from.y));
		double dz = Math.max(Math.abs(box.minZ - from.z), Math.abs(box.maxZ - from.z));
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}
}
