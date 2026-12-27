package com.vale.helperbot.bot;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.game.Vitals;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.rules.Conduct;
import com.vale.helperbot.rules.GameFacts;
import com.mojang.authlib.GameProfile;
import com.vale.helperbot.path.Air;
import com.vale.helperbot.path.LavaExit;
import com.vale.helperbot.game.Players;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * The bot itself: a server-side player with no client. Its position is driven directly by
 * {@link MovementController}, which keeps every move within what a real player could do.
 */
public class BotPlayer extends ServerPlayer {
	/** Standing fits where it is, by vanilla's own rule for a player's pose (see Player#updatePlayerPose). */
	public boolean fitsStanding() {
		return canPlayerFitWithinBlocksAndEntitiesWhen(net.minecraft.world.entity.Pose.STANDING);
	}

	private final MovementController movement = new MovementController(this);
	/** What it remembers, from summoned to removed (see Memory). */
	private final Memory.Bot memory = new Memory.Bot();
	private final Loot loot = new Loot(this);
	private BotTask task;
	/** On by default during the beta so the plan is always visible. */
	private boolean debugPath = true;

	public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
		super(server, level, profile, Players.clientDefaults());
	}

	private final Perf perf = new Perf();

	/** What it remembers (see Memory.Bot). */
	public Memory.Bot memory() {
		return memory;
	}

	/** Where its time goes (see /bot perf). */
	public Perf perf() {
		return perf;
	}

	@Override
	public void tick() {
		long started = System.nanoTime();
		if (tickCount % 10 == 0) {
			Players.resetPosition(this);
			level().getChunkSource().move(this);
		}
		super.tick();
		// What ServerGamePacketListenerImpl.tickPlayer() does for a real client.
		xo = getX();
		yo = getY();
		zo = getZ();
		doTick();
		perf.add(Perf.Part.VANILLA, System.nanoTime() - started);
		if (com.vale.helperbot.trace.Trace.on() && tickCount % 20 == 0) {
			traceBody();
		}
		try {
			if (isAlive()) {
				behave();
			}
		} finally {
			perf.endTick();
		}
	}

	/**
	 * Once a second into the record (see Trace): where it is and how, who has control, what the task
	 * and the movement are at; every 5 seconds the bag too.
	 */
	private void traceBody() {
		com.vale.helperbot.trace.Trace.event(this, "body", "pos", position(), "health", getHealth(), "food", getFoodData().getFoodLevel(),
				"air", getAirSupply(), "water", isInWater(), "headUnder", movement.headUnderwater(), "ground", onGround(),
				"layer", owner, "task", task == null ? null : task.describe(),
				"move", movement.status, "target", movement.target, "mode", movement.mode);
		if (tickCount % 100 == 0) {
			java.util.Map<String, Integer> bag = new java.util.TreeMap<>();
			for (int i = 0; i < getInventory().getContainerSize(); i++) {
				var st = getInventory().getItem(i);
				if (!st.isEmpty()) {
					bag.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath(), st.getCount(), Integer::sum);
				}
			}
			com.vale.helperbot.trace.Trace.event(this, "bag", "items", bag, "held", getMainHandItem().getItem());
		}
	}

	/** Its own part of the tick: survival reflexes first, else the task, then moving. */
	private void behave() {
		long started = System.nanoTime();
		updateGhost();
		loot.observe();
		// Survival first: out of lava, air, then fighting back. The task waits meanwhile.
		if (leaveLava()) {
			hand(Layer.LAVA);
			perf.add(Perf.Part.SURVIVAL, System.nanoTime() - started);
			return; // it moved itself this tick
		}
		if (breathe()) {
			hand(Layer.BREATH);
			perf.add(Perf.Part.SURVIVAL, System.nanoTime() - started);
			return; // it moved itself this tick
		}
		if (combat()) {
			hand(Layer.COMBAT);
			movement.tick();
			perf.add(Perf.Part.SURVIVAL, System.nanoTime() - started);
			return;
		}
		// Eating takes its 1.6 s like for anyone. It keeps walking meanwhile, slowed down the
		// way vanilla slows a player who's eating; the task itself waits.
		if (isUsingItem() || tryEat()) {
			hand(Layer.EAT);
			movement.tick();
			perf.add(Perf.Part.SURVIVAL, System.nanoTime() - started);
			return;
		}
		perf.add(Perf.Part.SURVIVAL, System.nanoTime() - started);
		started = System.nanoTime();
		// Building blocks running low: top up from the ground around, the task waiting meanwhile.
		if (restock()) {
			hand(Layer.RESTOCK);
			perf.add(Perf.Part.TASK, System.nanoTime() - started);
			started = System.nanoTime();
			movement.tick();
			perf.add(Perf.Part.MOVE, System.nanoTime() - started);
			return;
		}
		hand(Layer.TASK);
		if (tickCount % 40 == 0 && freeSlots() <= Conduct.Bot.LOW_FREE_SLOTS) {
			tidyInventory();
		}
		if (task != null) {
			BotTask.Status status = task.tick(this);
			if (status != BotTask.Status.RUNNING) {
				lastTaskStatus = status;
				task.onEnd(this, status);
				task = null;
				movement.stop();
			}
		}
		perf.add(Perf.Part.TASK, System.nanoTime() - started);
		started = System.nanoTime();
		movement.tick();
		perf.add(Perf.Part.MOVE, System.nanoTime() - started);
	}

	@Override
	public void awardKillScore(net.minecraft.world.entity.Entity killed, DamageSource source) {
		super.awardKillScore(killed, source);
	}

	// ---- ghost in protected chunks ------------------------------------------------------

	private boolean ghost;

	/**
	 * In a protected chunk (a base) the bot is a ghost: to the server it counts as a spectator, so
	 * everything vanilla does for spectators applies (pressure plates, tripwires and sculk sensors
	 * don't notice it, mobs don't target it, nothing pushes it, it picks nothing up). It stays in
	 * survival mode though, so players' clients still see and draw it (a real spectator is hidden
	 * from them), and it still walks by its own collision rules (see MovementController): it
	 * doesn't go through walls, it only passes through without setting anything off. Only players
	 * decide where that is.
	 */
	private void updateGhost() {
		boolean inZone = isGhost();
		if (inZone == ghost) {
			return;
		}
		ghost = inZone; // only for the log: isGhost() is what counts
		log(inZone ? "进入保护区块：灵魂状态（只路过，不碰任何东西，不触发机关，不被怪盯上）" : "离开保护区块，恢复正常");
	}

	/**
	 * Any part of it in a protected chunk, worked out whenever asked: vanilla checks what it stands
	 * on (a pressure plate) before this class gets its turn in the tick, so a flag updated once a
	 * tick was a tick late, and the first plate past the edge of a protected chunk got pressed.
	 */
	public boolean isGhost() {
		var level = level();
		if (level == null) {
			return false;
		}
		net.minecraft.world.phys.AABB box = getBoundingBox();
		for (double x : new double[]{box.minX, box.maxX}) {
			for (double z : new double[]{box.minZ, box.maxZ}) {
				if (com.vale.helperbot.guard.ProtectionZones.isProtected(level, BlockPos.containing(x, box.minY, z))) {
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean isSpectator() {
		return isGhost() || super.isSpectator();
	}

	/**
	 * Invisible only from an invisibility potion. Vanilla also makes spectators invisible whenever
	 * this runs (on joining, and when effects change), so a bot summoned inside a protected chunk
	 * was invisible from then on, only its armour showing; one walking in wasn't (this didn't run).
	 */
	@Override
	protected void updateInvisibilityStatus() {
		if (isGhost() && !super.isSpectator()) {
			if (getActiveEffects().isEmpty()) {
				removeEffectParticles();
			}
			setInvisible(Vitals.invisible(this));
			return;
		}
		super.updateInvisibilityStatus();
	}

	/** Players see it even as a ghost (vanilla doesn't send spectators to non-spectators at all). */
	@Override
	public boolean broadcastToPlayer(ServerPlayer viewer) {
		return isGhost() || super.broadcastToPlayer(viewer);
	}

	/**
	 * With portals restricted, no portal takes it anywhere, however it got in (pushed, fell, a path
	 * mistake). Paths already keep out of portal blocks (see Guard#isNoStep).
	 */
	@Override
	public boolean canUsePortal(boolean allowPassengers) {
		return !com.vale.helperbot.guard.Restrictions.noPortals() && super.canUsePortal(allowPassengers);
	}

	/** A ghost hits nothing (a spectator's "attack" would be looking through the target's eyes). */
	@Override
	public void attack(net.minecraft.world.entity.Entity target) {
		if (!isGhost()) {
			super.attack(target);
		}
	}

	// ---- who's in charge ----------------------------------------------------------------

	/**
	 * Who drives the bot this tick, most urgent first. The reflexes (lava, air, fighting back, eating,
	 * collecting drops) each decide for themselves when they're needed and when they're done; this
	 * only keeps track of who has control, says so in the log whenever it changes hands (so a
	 * tug-of-war shows up as such), and holds the rules between them: each one, once it has
	 * control, keeps it until it says it's done (see e.g. {@link #breathing}, {@link Budgets.Bot#CALM_TICKS}),
	 * and a reflex that has just handed control back doesn't grab it again for the same thing
	 * (see {@link Loot}).
	 */
	public enum Layer {
		LAVA("出岩浆"), BREATH("换气"), COMBAT("打架"), EAT("吃东西"), RESTOCK("补方块"), TASK("任务");

		final String label;

		Layer(String label) {
			this.label = label;
		}
	}

	private Layer owner = Layer.TASK;

	private void hand(Layer to) {
		if (to == owner) {
			return;
		}
		log("控制权：" + owner.label + " → " + to.label);
		com.vale.helperbot.trace.Trace.event(this, "layer", "from", owner, "to", to);
		owner = to;
	}

	// ---- restocking building blocks -----------------------------------------------------

	/** How a restock is found and done: the task layer's, set at start (see HelperBot). */
	public static Restock.Finder restockFinder;
	private Restock restocking;
	private MovementController.Lent restockLent;
	/** The task it was lent from: another one now, and the restock is off. */
	private BotTask restockFor;
	private int restockLookAt;
	/**
	 * It has had LOW or more since the last restock: "fewer than LOW" means it ran low, by laying them.
	 * A bag that never had any isn't running low: it'd stop at the start of every order to dig 64 of
	 * them, building or not. Then only a way that needs them sends it (see MovementController#wantsBlocks).
	 */
	private boolean hadBlocks;

	/**
	 * The restock reflex. Run low on building blocks (fewer than Conduct.Building#LOW, see #hadBlocks), or a way that needs
	 * building and too few for it (see MovementController#wantsBlocks), it tops up to
	 * Conduct.Building#TOP_UP from the ground around, through the gathering task (see task/RestockStep),
	 * the task waiting and its movement given back as it was. Only between steps, on firm ground (see
	 * MovementController#mayLend). With no ground in reach to dig it carries on and looks again every
	 * few seconds: no interruption, nothing to remember. Ground the gathering finds out of reach goes
	 * into what's out of reach (see task/OutOfReach), so it isn't seen as there to dig again.
	 */
	private boolean restock() {
		if (restocking != null) {
			if (task != restockFor) {
				endRestock();
				movement.dropLend(); // another task now: nothing to go back to
				return false;
			}
			BotTask.Status status = restocking.tick(this);
			if (status == BotTask.Status.RUNNING) {
				return true;
			}
			int have = com.vale.helperbot.path.BuildingBlocks.count(getInventory());
			log(status == BotTask.Status.DONE ? "方块补到 " + have + " 个，回到原来的事" : "附近没补到方块（现有 " + have + "），回到原来的事");
			MovementController.Lent lent = restockLent;
			endRestock();
			movement.takeBack(lent, status == BotTask.Status.DONE);
			restockLookAt = tickCount + Budgets.Bot.RESTOCK_LOOK_TICKS;
			return false;
		}
		boolean asked = movement.wantsBlocks();
		int blocks = com.vale.helperbot.path.BuildingBlocks.count(getInventory());
		if (blocks >= Conduct.Building.LOW) {
			hadBlocks = true;
		}
		if (!asked && (task == null || !hadBlocks || tickCount < restockLookAt || blocks >= Conduct.Building.LOW)) {
			return false;
		}
		// Asked out on its own bridge, it's run out half way: no restock from there, so say so (it
		// used to wait there for good).
		if (task == null || restockFinder == null || (asked && movement.onOwnBlocks())) {
			if (asked) {
				movement.noBlocksAround();
			}
			return false;
		}
		if (!movement.mayLend()) {
			return false;
		}
		restockLookAt = tickCount + Budgets.Bot.RESTOCK_LOOK_TICKS;
		Restock found = restockFinder.find(this, Conduct.Building.TOP_UP);
		if (found == null) {
			if (asked) {
				movement.noBlocksAround();
			}
			return false;
		}
		int have = com.vale.helperbot.path.BuildingBlocks.count(getInventory());
		log((asked ? "要搭路，方块不够（现有 " + have + "）" : "搭路的方块只剩 " + have + " 个") + "，先在附近补到 "
				+ Conduct.Building.TOP_UP + " 个");
		restockLent = movement.lend();
		restocking = found;
		restockFor = task;
		return restock();
	}

	private void endRestock() {
		restocking.end(this);
		restocking = null;
		restockLent = null;
		restockFor = null;
	}

	/** In lava: the step of the way out it's on; null: it isn't in any, or sees no way out. */
	private LavaExit.Step lavaStep;
	/** In lava since then (0: not), and no sooner than that another look for a way out from the same cell. */
	private int lavaSince, lavaLookAt;

	/**
	 * In lava, however it got in (fell, it flowed over it): out of it, before anything else, whether there's health enough for
	 * it or not, by the quickest way (see path/LavaExit); then back to what it was at. The way is looked for again from every
	 * cell it gets to. With no shore in sight the task goes on as it can: the planner finds no way from in there, and says so.
	 * Returns true while busy with that.
	 */
	private boolean leaveLava() {
		boolean in = movement.inLava();
		if (lavaStep != null ? movement.isOut(lavaStep) : !in) {
			if (lavaSince != 0) {
				log("从岩浆里出来了（" + (tickCount - lavaSince) / 20.0 + " 秒，血剩 " + (int) Math.ceil(getHealth()) + "）");
				com.vale.helperbot.trace.Trace.event(this, "lava.end", "ticks", tickCount - lavaSince, "health", getHealth(), "at", position());
				lavaSince = lavaLookAt = 0;
				lavaStep = null;
				movement.resume("从岩浆里出来了，接着走");
			}
			return false;
		}
		BlockPos feet = movement.feet();
		if (in && (tickCount >= lavaLookAt || lavaStep != null && !feet.equals(lavaStep.from()))) {
			LavaExit.Step before = lavaStep;
			lavaStep = LavaExit.from(level(), feet);
			lavaLookAt = tickCount + Budgets.Bot.LAVA_LOOK_TICKS;
			if (lavaSince == 0 || (before == null) != (lavaStep == null)) {
				log("在岩浆里，" + (lavaStep == null ? "看不到能上去的岸" : "先出去：最近的岸 " + lavaStep.shore().toShortString() + "，约 "
						+ String.format("%.1f", lavaStep.ticks() / 20) + " 秒"));
				com.vale.helperbot.trace.Trace.event(this, "lava.look", "at", position(), "health", getHealth(), "shore", lavaStep == null ? null : lavaStep.shore(),
						"ticks", lavaStep == null ? null : lavaStep.ticks());
			}
			if (lavaSince == 0) {
				lavaSince = tickCount;
			}
			if (lavaStep == null && before != null) {
				movement.resume("岩浆里看不到能上去的岸了");
			}
		}
		if (lavaStep == null) {
			return false;
		}
		movement.pause();
		movement.leaveLava(lavaStep);
		return true;
	}

	/** On its way to a breath, or having one (see {@link #breathe}). */
	private boolean breathing;
	private int breathTicks;

	/**
	 * Top survival priority, independent of what the task or path is doing. The same rule the
	 * planner follows (see {@link Air}): the air budget, health it may spend included, must cover
	 * the way back up from here. When it barely does (or the planner found nowhere to go on the air
	 * left), it goes for air: up the quickest way the planner finds, swimming. The way is the planner's
	 * alone: it plans again as it goes, steps round what fails, and says when there's no way at all.
	 * Only then, something having changed behind it (ice formed over the hole, a block put over it:
	 * plans don't go where digging is the only way out), it may dig its way out, whichever way is
	 * soonest, by the same planner: the one time it digs with its head under water. Then a full
	 * breath, and back to what it was doing. Returns true while busy with that.
	 * <p>
	 * (Digging out was a thing of its own, straight up and nothing else: with a block of dirt beside it and a cave behind,
	 * it dug at the stone overhead with its bare hands till it drowned (W77).)
	 * <p>
	 * (It also swam straight up when the planned way seemed to get no nearer for 3 seconds. That was
	 * the right way only with air straight overhead, where the planned way goes anyway; four times it
	 * took a way that was getting there for none and drowned under a roof: by the estimate of the way
	 * up, which can't see round the side of things (11-14, WB3), by the estimate and the route in one
	 * best (WB4), by the fight's old route left in hand (WB10).)
	 */
	private boolean breathe() {
		boolean underwater = movement.headUnderwater();
		if (!breathing) {
			if (!underwater) {
				return false;
			}
			int budget = Air.budget(this);
			if (budget >= Air.UNLIMITED) {
				return false;
			}
			double escape = movement.escapeTicks();
			boolean asked = movement.takeAirRequest();
			boolean low = !Air.enough(budget, escape, 0); // the planner's rule, without its slack
			if (!low && !asked) {
				return false;
			}
			breathTicks = 0;
			breathing = true;
			String plan = movement.planAirNote();
			log("该换气了（还能撑 " + budget / 20 + " 秒，上去要 "
					+ (Double.isInfinite(escape) ? "?" : String.valueOf((int) Math.ceil(escape / 20))) + " 秒；实际 " + budget + " 刻"
					+ (plan != null ? "；路线" + plan : "") + "）");
			com.vale.helperbot.trace.Trace.event(this, "breath.start", "budget", budget, "escape", escape, "air", getAirSupply(), "at", position(), "routePlan", plan);
			movement.headForAir();
			if (Double.isInfinite(movement.escapeTicks())) {
				digOut("换气表说游不出去");
			}
		}
		breathTicks++;
		if (underwater) {
			// Taken away meanwhile (a new task started, and that stops the movement): heading for air
			// again, or it stood there on the way up, its route gone, until it gave up on it.
			if (!movement.isEngaged()) {
				movement.headForAir();
			}
			movement.tick();
			if (movement.status() == MovementController.Status.FAILED) {
				if (!movement.hands().digOut()) {
					digOut("找不到游上去的路");
					movement.headForAir();
				} else if (breathTicks % Budgets.Bot.DIG_OUT_LOOK_TICKS == 0) {
					movement.headForAir(); // (what shuts it in may have changed)
				}
			}
			return true;
		}
		// Head in air: a full breath first.
		if (getAirSupply() < getMaxAirSupply()) {
			movement.tick();
			return true;
		}
		log("换好气了，继续");
		com.vale.helperbot.trace.Trace.event(this, "breath.end", "ticks", breathTicks, "air", getAirSupply(), "at", position());
		breathing = false;
		movement.hands().digOut(false);
		movement.disengage();
		movement.resume();
		return false;
	}

	/** Till it has had its breath, it may dig with its head under water, and its way out is planned so. */
	private void digOut(String why) {
		log(why + "，这次在水下也挖，哪边快往哪边");
		com.vale.helperbot.trace.Trace.event(this, "breath.digout", "why", why, "air", getAirSupply(), "health", getHealth(), "at", position());
		movement.hands().digOut(true);
	}

	private boolean inCombat;
	private int calmTicks;
	private java.util.UUID chasing;
	private int chaseTicks;
	private BlockPos chaseAim;

	/**
	 * Fight back, putting its own safety before the task. Threats are mobs (hostile or not, e.g. a
	 * polar bear guarding a cub) that target it or just hit it, and that it can see:
	 * <ul>
	 * <li>ranged attackers within {@link Conduct.Bot#RANGED_ENGAGE_RANGE} come first, since they keep shooting:
	 * it goes after them, to a spot it can hit from;</li>
	 * <li>melee mobs only once actually within reach (it reaches further than they do, so it still
	 * strikes first); before that it just keeps working.</li>
	 * </ul>
	 * The task is paused meanwhile, the weapon is taken out once and kept in hand (swapping items
	 * resets the attack charge in vanilla), and it only swings at full charge. Afterwards it goes
	 * back to what it was doing. Tamed pets are never attacked. Returns true while in combat.
	 */
	private boolean combat() {
		if (tickCount % Budgets.Bot.IGNORE_TICKS == 0) {
			memory.timed.ignoredUntil.values().removeIf(until -> until < tickCount);
		}
		Mob threat = pickThreat();
		if (threat == null) {
			if (inCombat && --calmTicks <= 0) {
				inCombat = false;
				chasing = null;
				log("周围安全了，继续任务");
				com.vale.helperbot.trace.Trace.event(this, "fight.end", "health", getHealth());
				movement.disengage();
				movement.resume();
			}
			return inCombat;
		}
		String name = threat.getType().getDescription().getString();
		if (!inCombat) {
			inCombat = true;
			log((isRanged(threat) ? "被远程怪 " : "遭到 ") + name + " 攻击，暂停任务先打它");
			com.vale.helperbot.trace.Trace.event(this, "fight.start", "threat", threat, "dist", distanceTo(threat), "ranged", isRanged(threat), "health", getHealth());
			movement.pause();
			holdWeapon();
		}
		calmTicks = Budgets.Bot.CALM_TICKS;
		movement.hands().lookAt(threat.getBoundingBox().getCenter());
		if (isWithinEntityInteractionRange(threat, 0) && hasLineOfSight(threat)) {
			movement.pause();
			chaseTicks = 0;
			// Getting here may have meant digging or placing blocks (pickaxe, dirt in hand).
			holdWeapon();
			if (getAttackStrengthScale(0.5f) >= 0.9f) {
				attack(threat);
				swing(InteractionHand.MAIN_HAND);
			}
			return true;
		}
		// Out of reach: only ranged attackers get picked like that. Go get it.
		if (!threat.getUUID().equals(chasing)) {
			chasing = threat.getUUID();
			chaseTicks = 0;
			chaseAim = null;
		}
		if (++chaseTicks > Budgets.Bot.CHASE_GIVE_UP
				|| (movement.isEngaged() && movement.status() == MovementController.Status.FAILED)) {
			com.vale.helperbot.trace.Trace.remember(this, "timed.ignoredUntil", threat, threat.blockPosition(), "chased too long or the way failed");
			memory.timed.ignoredUntil.put(threat.getUUID(), tickCount + Budgets.Bot.IGNORE_TICKS);
			log("够不着 " + name + "，先不管它");
			chasing = null;
			movement.pause();
			return true;
		}
		BlockPos at = threat.blockPosition();
		// Paused (it was within reach a moment ago, then the mob stepped back): set off again,
		// even if the mob has barely moved. Otherwise it stood there staring, "walking" on paper.
		if (chaseAim == null || chaseAim.distSqr(at) > 4 || !movement.isEngaged() || movement.isPaused()
				|| movement.status() != MovementController.Status.MOVING) {
			movement.engage(Sight.attackSpot(this, threat), at);
			chaseAim = at;
		}
		return true;
	}

	/** Ranged attackers within range first (they keep shooting), else melee mobs within reach. */
	private Mob pickThreat() {
		if (isGhost()) {
			return null; // nothing targets a ghost, and it hits nothing (a spectator's attack is "look through")
		}
		List<Mob> threats = level().getEntitiesOfClass(Mob.class, getBoundingBox().inflate(Conduct.Bot.RANGED_ENGAGE_RANGE),
				m -> m.isAlive() && (m.getTarget() == this
						|| (m == getLastHurtByMob() && tickCount - getLastHurtByMobTimestamp() < Budgets.Bot.RECENT_HIT_TICKS))
						&& !(m instanceof TamableAnimal pet && pet.isTame())
						// Like a player, it can't hit what it can't see (e.g. a mob behind the wall).
						&& hasLineOfSight(m));
		Mob best = null;
		for (Mob m : threats) {
			boolean inReach = isWithinEntityInteractionRange(m, 0);
			boolean ignored = memory.timed.ignoredUntil.getOrDefault(m.getUUID(), 0) > tickCount;
			boolean ranged = isRanged(m) && distanceTo(m) <= Conduct.Bot.RANGED_ENGAGE_RANGE && !ignored;
			if (!(inReach || ranged)) {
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
		return distanceToSqr(a) < distanceToSqr(b);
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
		ItemStack held = getMainHandItem();
		boolean swordBest = getInventory().getItem(weapon).is(ItemTags.SWORDS);
		if (held.is(ItemTags.SWORDS) || (!swordBest && held.is(ItemTags.AXES))) {
			return;
		}
		movement.hands().selectSlot(weapon);
	}

	private int bestWeaponSlot() {
		Inventory inv = getInventory();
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

	/** Eats food the player gave it when hungry, or when hurt and able to regenerate. */
	private boolean tryEat() {
		if (!movement.mayEat()) {
			return false;
		}
		int food = getFoodData().getFoodLevel();
		int slot = foodToEat();
		if (slot < 0) {
			return false;
		}
		movement.hands().selectSlot(slot);
		gameMode.useItem(this, level(), getMainHandItem(), InteractionHand.MAIN_HAND);
		if (isUsingItem()) {
			log("吃 " + getMainHandItem().getHoverName().getString() + "（饥饿值 " + food + "）");
		}
		return isUsingItem();
	}

	/**
	 * What it would eat right now, or -1. (It once was asked by hunting too, which stopped to wait
	 * for health to come back; that's gone: health comes back walking as well, on this food.)
	 *
	 * <p>It keeps enough to sprint (over 6), and when hurt 18 or more, so health regenerates. At
	 * least three quarters of what it eats must count: the biggest such food. Too hungry to sprint,
	 * anything goes, the smallest.
	 */
	private int foodToEat() {
		int food = getFoodData().getFoodLevel();
		int missing = 20 - food;
		if (food > 14 && (getHealth() >= getMaxHealth() || food >= 18)) {
			return -1;
		}
		Inventory inv = getInventory();
		// What it's collecting for someone isn't its lunch (it once ate the sweet berries it was
		// sent for). Only when starving, with health draining, is that fair game.
		boolean starving = food == 0;
		int bestSlot = -1, bestValue = -1, smallestSlot = -1, smallestValue = Integer.MAX_VALUE;
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			ItemStack stack = inv.getItem(slot);
			int value = Vitals.nutrition(stack);
			if (value < 0 || GameFacts.BAD_FOOD.contains(stack.getItem())
					|| (!starving && task != null && task.wantsPickup(stack))) {
				continue;
			}
			if (value * 3 <= missing * 4 && value > bestValue) {
				bestSlot = slot;
				bestValue = value;
			}
			if (value < smallestValue) {
				smallestSlot = slot;
				smallestValue = value;
			}
		}
		return bestSlot >= 0 ? bestSlot : food <= com.vale.helperbot.rules.GameFacts.SPRINT_FOOD ? smallestSlot : -1;
	}

	/** Vanilla physics is replaced by {@link MovementController}. */
	@Override
	public void travel(Vec3 input) {
	}

	@Override
	public void die(DamageSource cause) {
		super.die(cause);
		BotTask current = task;
		task = null;
		movement.stop();
		if (current != null) {
			current.onEnd(this, BotTask.Status.FAILED);
		}
		level().getServer().execute(() -> {
			resetAfterDeath();
			BotManager.remove(level().getServer(), "机器人死亡，已移除。用 /bot spawn 重新召唤（死亡不掉落时背包会保留）。");
		});
	}

	/**
	 * What vanilla resets when a player respawns: full health, full food and some saturation, no
	 * effects, air, fire. (It used to only refill health, and came back starving.)
	 */
	public void resetAfterDeath() {
		setHealth(getMaxHealth());
		getFoodData().setFoodLevel(20);
		getFoodData().setSaturation(5.0f);
		removeAllEffects();
		setAirSupply(getMaxAirSupply());
		clearFire();
		resetFallDistance();
	}

	public void startTask(BotTask newTask) {
		if (task != null) {
			task.onEnd(this, BotTask.Status.CANCELLED);
		}
		movement.stop();
		task = newTask;
	}

	public void cancelTask() {
		if (task != null) {
			task.onEnd(this, BotTask.Status.CANCELLED);
			task = null;
		}
		movement.stop();
	}

	public BotTask getTask() {
		return task;
	}

	/** How the last task that ended by itself ended (for the test scenarios). */
	private BotTask.Status lastTaskStatus;

	public BotTask.Status lastTaskStatus() {
		return lastTaskStatus;
	}

	public MovementController movement() {
		return movement;
	}

	public Loot loot() {
		return loot;
	}

	public boolean isDebugPath() {
		return debugPath;
	}

	public void setDebugPath(boolean debugPath) {
		this.debugPath = debugPath;
	}


	/**
	 * What the current task collects, plus (open rules) a stock of building blocks for bridges and
	 * pillars. Saplings, flowers, seeds and the like are left on the ground, so the bag doesn't
	 * fill up with stuff nobody asked for.
	 */
	public boolean wantsPickup(ItemStack stack) {
		if (taskWants(stack)) {
			return true;
		}
		if (!com.vale.helperbot.path.BuildingBlocks.isBuildingBlock(stack)) {
			return false;
		}
		// Only what it walks over: going for blocks is the restock reflex's (see #restock), from the
		// ground, not from what lies about (it once dug up the block it had just laid to fetch a
		// dropped one). And only while there's room, or it would pick up again what it just threw away.
		return com.vale.helperbot.path.BuildingBlocks.count(getInventory()) < Conduct.Building.MOST
				&& freeSlots() > Conduct.Bot.LOW_FREE_SLOTS + 1;
	}

	/** Things the current task needs: only these are worth going out of the way for (see task/DropFetch). */
	public boolean taskWants(ItemStack stack) {
		return task != null && task.wantsPickup(stack);
	}

	public void notePickedUp(Item item, int count) {
		com.vale.helperbot.trace.Trace.event(this, "pickup", "item", item, "count", count, "at", position());
		memory.pickedUp.merge(item, count, Integer::sum);
		loot.onPickup(item);
	}

	/**
	 * Make room: throw away building blocks it picked up itself beyond its stock, then anything
	 * else it picked up itself that the current task doesn't need. Never throws away what a player
	 * gave it. Returns true if at least one slot is free afterwards.
	 */
	public boolean tidyInventory() {
		Inventory inv = getInventory();
		if (inv.getFreeSlot() >= 0 && freeSlots() > Conduct.Bot.LOW_FREE_SLOTS) {
			return true;
		}
		int dropped = 0;
		for (int pass = 0; pass < 2 && freeSlots() <= Conduct.Bot.LOW_FREE_SLOTS; pass++) {
			for (int slot = Inventory.INVENTORY_SIZE - 1; slot >= 0 && freeSlots() <= Conduct.Bot.LOW_FREE_SLOTS; slot--) {
				ItemStack stack = inv.getItem(slot);
				int mine = memory.pickedUp.getOrDefault(stack.getItem(), 0);
				if (stack.isEmpty() || mine <= 0 || slot == inv.getSelectedSlot()) {
					continue;
				}
				boolean junk = pass == 0
						? com.vale.helperbot.path.BuildingBlocks.isBuildingBlock(stack)
						&& com.vale.helperbot.path.BuildingBlocks.count(inv) - stack.getCount() >= Conduct.Building.MOST / 2
						: task == null || !task.wantsPickup(stack);
				if (!junk) {
					continue;
				}
				int n = Math.min(mine, stack.getCount());
				ItemStack thrown = stack.split(n);
				memory.pickedUp.merge(thrown.getItem(), -n, Integer::sum);
				dropped += n;
				drop(thrown, false);
			}
		}
		if (dropped > 0) {
			log("背包快满了，扔掉自己捡的 " + dropped + " 个没用的东西");
		}
		return inv.getFreeSlot() >= 0;
	}

	private int freeSlots() {
		int free = 0;
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			if (getInventory().getItem(slot).isEmpty()) {
				free++;
			}
		}
		return free;
	}

	private static final int LOG_SIZE = 40;

	/**
	 * Records a decision (re-plan and why, step failures, obstacles learned, attacks...) for
	 * {@code /bot log}, so "it just stopped" can be traced to a reason.
	 */
	public void log(String event) {
		if (memory.log.size() >= LOG_SIZE) {
			memory.log.removeFirst();
		}
		memory.log.addLast(String.format("[%.1fs] ", tickCount / 20.0) + event);
		// Also into the server log (latest.log): the in-memory one is gone once the bot dies or is
		// removed, which is exactly when a rare bug needs looking into.
		com.vale.helperbot.HelperBot.LOGGER.info("[{}] {}", Players.name(this), event);
		com.vale.helperbot.trace.Trace.event(this, "log", "text", event);
		if (logTap != null) {
			logTap.accept(event);
		}
	}

	/** Test scenarios listen in on the log (see com.vale.helperbot.test). */
	public static java.util.function.Consumer<String> logTap;

	public java.util.List<String> recentLog(int n) {
		java.util.List<String> all = new java.util.ArrayList<>(memory.log);
		return all.subList(Math.max(0, all.size() - n), all.size());
	}

	/**
	 * That player as they are now, or null if they're offline. Tasks are given a player object, but
	 * dying or logging back in makes a new one, and the old one stays behind, frozen where it was.
	 */
	public ServerPlayer current(ServerPlayer player) {
		ServerPlayer listed = level().getServer().getPlayerList().getPlayer(player.getUUID());
		return listed != null ? listed : player.hasDisconnected() ? null : player;
	}

	public void say(ServerPlayer to, String message) {
		say(to, Component.literal(message));
	}

	/** Components let item and block names show in the player's own language. */
	public void say(ServerPlayer to, Component message) {
		ServerPlayer player = to == null ? null : current(to);
		if (player != null) {
			player.sendSystemMessage(Component.literal("[" + Players.name(this) + "] ").append(message));
		}
		if (logTap != null) {
			logTap.accept("说：" + message.getString());
		}
	}
}
