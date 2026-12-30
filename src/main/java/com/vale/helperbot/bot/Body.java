package com.vale.helperbot.bot;

import com.vale.helperbot.path.moves.MoveRules;
import com.vale.helperbot.rules.GameFacts;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.LavaExit;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The bot's body: where it is and how it may move, by vanilla's rules for a player. Collisions,
 * gravity and fall damage, floating and sinking. It knows nothing of
 * routes: the movement controller and the step executors say where to go, a tick at a time.
 */
final class Body {
	private static final double SWIM_UP_SPEED = 0.06;
	/** How fast it sinks when idle under water. */
	private static final double SINK_SPEED = 0.02;
	/** Degrees below the horizon the bot looks while walking. */
	private static final float WALK_PITCH = 20f;
	static final double EPS = 1e-4;
	/** No further than this from the middle of a cell counts as standing in the middle. */
	private static final double OFF_CENTRE = 0.05;

	private final BotPlayer bot;
	double verticalVelocity;
	private double airborneFromY = Double.NaN;

	Body(BotPlayer bot) {
		this.bot = bot;
	}

	/** Where it is, as plans have it (see MovementController#feet, #floor). */
	Foothold.Spot spot() {
		return Foothold.spot(bot.level(), bot.getX(), bot.getY(), bot.getZ());
	}

	/** See MovementController#feet. */
	BlockPos feet() {
		return spot().cell();
	}

	/** The cell the point between its feet is in: for what they're in right now, water or lava; a plan goes by {@link #feet}. */
	private BlockPos atFeet() {
		return BlockPos.containing(bot.getX(), bot.getY() + 0.01, bot.getZ());
	}

	/** Over this cell, and off the middle of it. */
	boolean offCentre(BlockPos cell) {
		BlockPos at = atFeet();
		return fromMiddle(cell) > OFF_CENTRE && at.getX() == cell.getX() && at.getZ() == cell.getZ();
	}

	private double fromMiddle(BlockPos cell) {
		return Math.hypot(cell.getX() + 0.5 - bot.getX(), cell.getZ() + 0.5 - bot.getZ());
	}

	/** Off the middle of the cell it's in: a step back towards it. True while still on the way there. */
	boolean recentre() {
		BlockPos cell = feet();
		return fromMiddle(cell) > OFF_CENTRE && recentre(cell);
	}

	/** Walk towards the centre of {@code cell}, up the rest of a stair if that's where it is. True while still on the way there. */
	boolean recentre(BlockPos cell) {
		double dx = cell.getX() + 0.5 - bot.getX(), dz = cell.getZ() + 0.5 - bot.getZ();
		double len = fromMiddle(cell);
		if (len < 1e-3) {
			return false;
		}
		double s = Math.min(GameFacts.WALK_SPEED, len), mx = dx / len * s, mz = dz / len * s;
		double up = Foothold.floorHeight(bot.level(), cell) - bot.getY();
		// (Up and across at once: straight up from the low half of a stair it would have nothing under it.)
		// Blocked (shouldn't happen, the cell's centre is where we planned to stand): go on as is.
		return (tryMove(mx, 0, mz) || up > EPS && up <= GameFacts.STEP_HEIGHT && isGrounded() && tryMove(mx, up, mz)) && len > s;
	}

	boolean tryMove(double dx, double dy, double dz) {
		if (dx == 0 && dy == 0 && dz == 0) {
			return true;
		}
		AABB box = bot.getBoundingBox().move(dx, dy, dz);
		if (collides(box)) {
			return false;
		}
		setPosition(bot.getX() + dx, bot.getY() + dy, bot.getZ() + dz);
		return true;
	}

	/**
	 * Across, or along whichever axis is free if the whole move is blocked, like vanilla. False if it didn't
	 * get anywhere: no way to go on an axis isn't a move made along it (swimming to a column straight
	 * across, with rock between, it counted as one every tick: it never dug up instead, and drowned, W74).
	 */
	boolean slide(double dx, double dz) {
		return tryMove(dx, 0, dz) || Math.abs(dx) > EPS && tryMove(dx, 0, 0) || Math.abs(dz) > EPS && tryMove(0, 0, dz);
	}

	/**
	 * Would the body at {@code box} run into something? Like vanilla, a block the body is already
	 * inside doesn't count: sand that fell onto its legs mustn't freeze it in place (it used to,
	 * and it drowned there), it can still swim up out of it.
	 */
	private boolean collides(AABB box) {
		AABB now = bot.getBoundingBox();
		for (VoxelShape shape : bot.level().getBlockCollisions(bot, box)) {
			for (AABB part : shape.toAabbs()) {
				if (part.intersects(box) && !part.intersects(now)) {
					return true;
				}
			}
		}
		return !bot.level().getEntityCollisions(bot, box).isEmpty();
	}

	/**
	 * A tick on foot by that step and no other: across, and up onto what's no higher than one, or some of the way of a jump or a fall
	 * (see Ground#go, which has it so). False: something's in the way.
	 */
	boolean walk(Footwork.Step step, boolean sprints) {
		double dx = step.dx(), dy = step.dy(), dz = step.dz();
		boolean across = dx != 0 || dz != 0;
		bot.setSprinting(sprints && across);
		if (across) {
			face(dx, dz);
		}
		if (step.up() > 0 && isGrounded()) {
			bot.causeFoodExhaustion(bot.isSprinting() ? GameFacts.SPRINT_JUMP_EXHAUSTION : GameFacts.JUMP_EXHAUSTION);
		}
		boolean went = dy > EPS ? tryMove(0, dy, 0) && slide(dx, dz) : slide(dx, dz);
		if (went) {
			bot.causeFoodExhaustion((float) (sprints ? Math.hypot(dx, dz) * GameFacts.SPRINT_EXHAUSTION_PER_BLOCK : 0));
		}
		if (step.up() == 0 && dy > -EPS) {
			fall(false);
			return went;
		}
		verticalVelocity = went || dy < 0 ? step.up() : 0;
		if (dy < -EPS && !moveDown(dy)) {
			verticalVelocity = 0;
		}
		return went;
	}

	/** A tick swimming that way. False: something's in the way. */
	boolean swim(double dx, double dy, double dz, boolean sprints) {
		verticalVelocity = 0;
		bot.setSprinting(sprints);
		if (Math.abs(dx) > EPS || Math.abs(dz) > EPS) {
			face(dx, dz);
		}
		return swam(dx, dy, dz);
	}

	/** Swim by that much, or whatever of it is free, up or down and across apart. False if it didn't get anywhere. (Sprinting it's no more tiring.) */
	boolean swam(double dx, double dy, double dz) {
		boolean went = tryMove(dx, dy, dz);
		if (!went) {
			went = Math.abs(dy) > EPS && tryMove(0, dy, 0);
			went |= (Math.abs(dx) > EPS || Math.abs(dz) > EPS) && slide(dx, dz);
		}
		if (went) {
			bot.causeFoodExhaustion((float) (GameFacts.SWIM_EXHAUSTION_PER_BLOCK * Math.sqrt(dx * dx + dy * dy + dz * dz)));
		}
		return went;
	}

	/**
	 * Moves down by {@code dy} (negative), or as far as possible if something is in the way.
	 * Returns false if it landed on something before covering the full distance.
	 */
	boolean moveDown(double dy) {
		if (tryMove(0, dy, 0)) {
			return true;
		}
		double lo = 0, hi = dy;
		for (int i = 0; i < 12; i++) {
			double mid = (lo + hi) / 2;
			if (!collides(bot.getBoundingBox().move(0, mid, 0))) {
				lo = mid;
			} else {
				hi = mid;
			}
		}
		if (lo < 0) {
			setPosition(bot.getX(), bot.getY() + lo, bot.getZ());
		}
		return false;
	}

	void setPosition(double x, double y, double z) {
		bot.setPos(x, y, z);
		bot.setDeltaMovement(Vec3.ZERO);
		bot.setOnGround(isGrounded());
		bot.resetFallDistance();
	}

	/**
	 * Face the walking direction, eyes slightly down like a player watching their footing. A dead
	 * level gaze lines up with distant endermen's heads, which counts as staring and angers them.
	 */
	void face(double dx, double dz) {
		float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		bot.setYRot(yaw);
		bot.setYHeadRot(yaw);
		bot.setXRot(WALK_PITCH);
	}

	boolean isGrounded() {
		return !bot.level().noCollision(bot, bot.getBoundingBox().move(0, -Foothold.ON_GROUND, 0));
	}

	boolean isInWater() {
		return BlockTable.water(bot.level(), atFeet());
	}

	private boolean feetInLava() {
		return bot.level().getFluidState(atFeet()).is(FluidTags.LAVA);
	}

	/** In lava, or afloat on it (then vanilla's Entity#isInLava is off and on), or a corner of it in the next block's. */
	boolean inLava() {
		return feetInLava() || bot.isInLava();
	}

	/** Standing, or in water (where it can hover between steps, like a player treading water), or in lava, the same. */
	boolean isSupported() {
		return isGrounded() || isInWater() || feetInLava();
	}

	/**
	 * Gravity when not following a step: land exactly on the surface, or float up in water.
	 *
	 * @param working it's where it means to be, at a job: under water it only settles if the bottom is close
	 */
	void fall(boolean working) {
		if (feetInLava()) {
			swimLava();
			return;
		}
		if (isGrounded()) {
			verticalVelocity = 0;
			// The rest of the way down, so the feet are on the floor itself: a bot left hovering
			// 0.009 over a pit's floor counted as on the ground here and not as standing for the
			// search, and could neither dig nor build its way out.
			if (!collides(bot.getBoundingBox().move(0, -1e-4, 0))) {
				moveDown(-Foothold.ON_GROUND);
			}
			return;
		}
		BlockPos f = atFeet();
		if (BlockTable.water(bot.level(), f)) {
			verticalVelocity = 0;
			if (BlockTable.water(bot.level(), f.above())) {
				// Fully under water and idle: sink slowly to the bottom, like a player not swimming.
				// (Floating up used to lift it away from whatever it was mining, over and over.)
				// Running out of air is handled separately, see BotPlayer#breathe.
				// While working at a spot (e.g. mining), only settle if the bottom is right there:
				// sinking further could take it out of reach of the work, and back up again, forever.
				boolean bottomClose = !bot.level().noCollision(bot, bot.getBoundingBox().move(0, -1.0, 0));
				if (!working || bottomClose) {
					moveDown(-SINK_SPEED);
				}
				return;
			}
			// Head out: on the bottom of water a block deep, as the plan has it, or afloat (see Foothold#swimHeight).
			double surface = Foothold.swimHeight(bot.level(), f, bot.getX(), bot.getZ());
			double dy = Math.max(-SWIM_UP_SPEED, Math.min(SWIM_UP_SPEED, surface - bot.getY()));
			if (dy < 0) {
				moveDown(dy);
			} else {
				tryMove(0, dy, 0);
			}
			return;
		}
		drop();
	}

	/**
	 * A tick up in lava with the jump held, as vanilla has it (LivingEntity#jumpInLiquid, travelInLava): how fast it fell in goes
	 * first, in a few ticks. Not quite to the surface: a player bobs up and down there, in it most of the time and hurt all the
	 * same; right on it, vanilla has it out of the lava, and it crossed a lake unhurt.
	 */
	private void swimLava() {
		BlockPos f = atFeet();
		double dy = verticalVelocity + GameFacts.LAVA_UP_SPEED;
		if (dy < 0) {
			dy = moveDown(dy) ? dy : 0;
		} else {
			FluidState lava = bot.level().getFluidState(f);
			boolean deep = bot.level().getFluidState(f.above()).is(FluidTags.LAVA);
			double left = deep ? dy : f.getY() + lava.getHeight(bot.level(), f) - GameFacts.LAVA_PULL - bot.getY();
			dy = Math.max(0, Math.min(dy, left));
			dy = tryMove(0, dy, 0) ? dy : 0;
		}
		verticalVelocity = dy * GameFacts.LAVA_KEEPS - GameFacts.LAVA_PULL;
	}

	/** One tick of getting out of lava: swimming on through it, or up its shore and onto it (see path/LavaExit). */
	void leaveLava(LavaExit.Step step) {
		bot.setSprinting(false);
		BlockPos to = step.to();
		double dx = to.getX() + 0.5 - bot.getX(), dz = to.getZ() + 0.5 - bot.getZ(), len = Math.sqrt(dx * dx + dz * dz);
		boolean across = true, moved = false;
		if (len > 1e-3) {
			face(dx, dz);
			double s = Math.min(inLava() ? GameFacts.LAVA_SPEED : GameFacts.WALK_SPEED, len) / len;
			across = tryMove(dx * s, 0, dz * s);
			moved = across || slide(dx * s, dz * s);
		}
		double up = step.out() ? Foothold.floorHeight(bot.level(), to) - bot.getY() : 0;
		if (up > EPS && up <= GameFacts.OUT_REACH && !across) {
			verticalVelocity = 0;
			tryMove(0, Math.min(GameFacts.OUT_SPEED, up), 0); // against the shore: up it
		} else if (feetInLava()) {
			swimLava();
		} else if (!moved || feet().equals(to)) {
			fall(false); // (else over the edge still: on across at that height)
		}
	}

	/** A tick of falling, through the air. */
	void drop() {
		verticalVelocity = GameFacts.inAir(Math.min(verticalVelocity, 0));
		if (!moveDown(verticalVelocity)) {
			verticalVelocity = 0;
		}
	}

	/** Water cells straight above the head, up to 64: how far it is to air. */
	public int waterAbove() {
		BlockPos head = BlockPos.containing(bot.getEyePosition());
		int n = 0;
		while (n < 64 && BlockTable.water(bot.level(), head.above(n))) {
			n++;
		}
		return n;
	}

	void settleToGround() {
		for (int i = 0; i < 40 && !isSupported(); i++) {
			if (isInWater()) {
				fall(false);
			} else {
				moveDown(-0.5);
			}
		}
	}

	/** Vanilla-style fall damage, measured from the highest point since leaving the ground. Water breaks the fall. */
	void trackFallDamage() {
		double y = bot.getY();
		if (isInWater()) {
			airborneFromY = Double.NaN;
			return;
		}
		if (feetInLava()) {
			airborneFromY = Double.isNaN(airborneFromY) ? y : y + Math.max(0, airborneFromY - y) * GameFacts.LAVA_KEEPS; // (Entity#baseTick: halves the fall)
			return;
		}
		if (!isGrounded()) {
			airborneFromY = Double.isNaN(airborneFromY) ? y : Math.max(airborneFromY, y);
			return;
		}
		if (!Double.isNaN(airborneFromY)) {
			int hurt = MoveRules.hurt(airborneFromY - y);
			if (hurt > 0) {
				bot.hurtServer(bot.level(), bot.damageSources().fall(), hurt);
			}
		}
		airborneFromY = Double.NaN;
	}
}
