package com.vale.helperbot.path.moves;

import com.vale.helperbot.path.Air;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * One way of swimming a block on: which way, the corners it cuts, how long it takes. {@link SwimMove} makes
 * its steps of these, and what works out ways through water without a search goes by the same: the way up
 * to air (see Escape), the way back the bot came (see LocalPathfinder#wayBack). A way to swim is added
 * here and all of them know it. (The way up to air had a list of its own: it cut corners of rock the swim
 * doesn't, and had no diagonal on the level, so a way back was two blocks for each the swim does in 1.4.)
 *
 * <p>Each can be gone the other way as well ({@link #back}): past the same corners, in the same time. The
 * way up to air is worked out from the air, so it needs that of any to come.
 *
 * @param index   its place in {@link #ALL}
 * @param corners the cells that must be open besides the two it goes between (feet and head each), from the
 *                cell it sets off from
 * @param blocks  how far it is
 */
public record Stroke(int index, int dx, int dy, int dz, List<Vec3i> corners, double blocks, double plain, double sprinted) {
	/** Each, the opposite of the first last and so on (see {@link #back}). */
	public static final List<Stroke> ALL = all();

	private static List<Stroke> all() {
		List<Stroke> all = new ArrayList<>();
		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					// Not across the diagonal and up or down at once: one more kind of corner to check, for little.
					if (dx == 0 && dy == 0 && dz == 0 || dx != 0 && dy != 0 && dz != 0) {
						continue;
					}
					List<Vec3i> corners = List.of();
					if (dx != 0 && dz != 0) {
						// Both columns it cuts the corner of, as high as it is, or it scrapes along the wall.
						corners = List.of(new Vec3i(dx, 0, 0), new Vec3i(dx, 1, 0), new Vec3i(0, 0, dz), new Vec3i(0, 1, dz));
					} else if (dy != 0 && (dx != 0 || dz != 0)) {
						corners = List.of(new Vec3i(dx, 0, dz), new Vec3i(0, dy, 0));
					}
					all.add(new Stroke(all.size(), dx, dy, dz, corners, Math.sqrt(dx * dx + dy * dy + dz * dz),
							Air.swimTicks(dx, dy, dz, false), Air.swimTicks(dx, dy, dz, true)));
				}
			}
		}
		return List.copyOf(all);
	}

	/** The same the other way. */
	public Stroke back() {
		return ALL.get(ALL.size() - 1 - index);
	}

	public BlockPos from(BlockPos feet) {
		return feet.offset(dx, dy, dz);
	}

	public double ticks(boolean sprint) {
		return sprint ? sprinted : plain;
	}

	/** Ticks to swim so far: a stroke's to hand, further worked out. */
	public static double ticks(int dx, int dy, int dz, boolean sprint) {
		if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1 && Math.abs(dz) <= 1) {
			Stroke s = BY_WAY[(dx + 1) * 9 + (dy + 1) * 3 + dz + 1];
			if (s != null) {
				return s.ticks(sprint);
			}
		}
		return Air.swimTicks(dx, dy, dz, sprint);
	}

	/** {@link #ALL} by where they go. */
	private static final Stroke[] BY_WAY = new Stroke[27];

	static {
		for (Stroke s : ALL) {
			BY_WAY[(s.dx + 1) * 9 + (s.dy + 1) * 3 + s.dz + 1] = s;
		}
	}

	/** Setting off from {@code feet}, it gets past the corners it cuts. */
	public boolean pastCorners(BlockPos feet, Predicate<BlockPos> open) {
		for (int i = 0; i < corners.size(); i++) {
			if (!open.test(feet.offset(corners.get(i)))) {
				return false;
			}
		}
		return true;
	}

	private static final Stroke ACROSS = of(1, 0, 0), UP = of(0, 1, 0), DIAGONAL = of(1, 0, 1), SLANTED = of(1, 1, 0);

	private static Stroke of(int dx, int dy, int dz) {
		return ALL.stream().filter(s -> s.dx == dx && s.dy == dy && s.dz == dz).findFirst().orElseThrow();
	}

	/**
	 * The least time these take for so many blocks along x, y and z (either way), with nothing between. Two
	 * ways at once saves time on one after the other, up or down with across the most: as much of that as
	 * there is, and of what's left across, as much on the diagonal.
	 */
	public static double between(int x, int y, int z, boolean sprint) {
		x = Math.abs(x);
		y = Math.abs(y);
		z = Math.abs(z);
		int slanted = Math.min(y, x + z), diagonal = Math.min(Math.min(x, z), (x + z - slanted) / 2);
		return slanted * SLANTED.ticks(sprint) + diagonal * DIAGONAL.ticks(sprint) + (y - slanted) * UP.ticks(sprint)
				+ (x + z - slanted - 2 * diagonal) * ACROSS.ticks(sprint);
	}
}
