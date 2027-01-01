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
 * still may be ({@link #reach}), where that's measured from ({@link #point}), and which cells it could be in reach from at all, for
 * the cost map to start from ({@link #couldFrom}), so they can't
 * disagree. Each of those goals had its own test and wrote its reach out by hand, and each was short
 * in its own way: a mob's size its larger side, not its far corner; an item's own size left out; the
 * rounding to cells left out by all (W64). Whether it's in sight, and what's to be mined for that, is
 * each goal's own business; so is anything else it asks of the spot.
 *
 * <p>The feet in a cell are at its middle across, at the floor the plan has there (see
 * PathGoal#floorAt), its bottom where it can't stand (water): where every goal's eye and box are from.
 *
 * <p>Two that say the same are equal: a cost map made for the one does for the other (see KeptMaps).
 *
 * @param eyeHeight the bot's eye this far over its feet; NaN where its part is {@code around} instead
 * @param around    the bot's part as a box round its feet (the feet at 0, 0, 0); null for the eye
 * @param target    the target's part: a box, or a point (a box with no size, see {@link #at})
 * @param point     where the target is: its reach is measured from here (an entity's position, a block's middle)
 */
public record InReach(double eyeHeight, AABB around, AABB target, Vec3 point, double distance) {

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
		return apart(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ) <= distance * distance;
	}

	/** How far that box, the bot's part, is from the target's, squared; 0 where they touch. */
	private double apart(double x0, double y0, double z0, double x1, double y1, double z1) {
		double dx = Math.max(0, Math.max(x0 - target.maxX, target.minX - x1));
		double dy = Math.max(0, Math.max(y0 - target.maxY, target.minY - y1));
		double dz = Math.max(0, Math.max(z0 - target.maxZ, target.minZ - z1));
		return dx * dx + dy * dy + dz * dz;
	}

	/** For a box round the feet: standing there, how much nearer it would have to be to have it in reach, in a straight line; 0: it has. */
	public double shortBy(Vec3 feet) {
		AABB b = around.move(feet);
		return Math.max(0, Math.sqrt(apart(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)) - distance);
	}

	/**
	 * Furthest the feet may be from {@link #point} where it's in reach (see PathGoal#reach): the bot's
	 * part's far corner from its feet, the distance, the target's part's far corner from where it is.
	 */
	public double reach() {
		double bot = around == null ? eyeHeight : farthest(around, Vec3.ZERO);
		return bot + distance + farthest(target, point);
	}

	/**
	 * Standing somewhere in that cell, could it be in reach: with the feet at its bottom ({@code atBottom}), or, if that isn't known,
	 * anywhere up it. It may say so where it isn't, never the other way round (the cost map only says less). By how far off alone (see
	 * {@link #reach}), a ball round what's a tall narrow box, an item four blocks overhead would be in reach from under it, and one shut in
	 * bedrock from beside that.
	 */
	boolean couldFrom(int x, int y, int z, boolean atBottom) {
		double up = atBottom ? 0 : 1;
		AABB part = around == null ? new AABB(0, eyeHeight, 0, 0, eyeHeight, 0) : around;
		return apart(part.minX + x + 0.5, part.minY + y, part.minZ + z + 0.5, part.maxX + x + 0.5, part.maxY + y + up, part.maxZ + z + 0.5)
				<= distance * distance + 1e-9;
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
			public InReach inReach() {
				return in;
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
