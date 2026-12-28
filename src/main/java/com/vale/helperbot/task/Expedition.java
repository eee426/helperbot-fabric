package com.vale.helperbot.task;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.knowledge.Habitat;
import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.trace.Trace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.biome.Biome;

import java.util.Map;

/**
 * Off to look for what isn't around: where to next, the way there, and what to do when it's blocked.
 * One for gathering, hunting and filling containers. It takes in only that: what to look for on the
 * way, and what to do once something turns up, is each step's own.
 *
 * <p>Where to: the explorer's places, best first (see {@link Explorer}); none in its range, the
 * nearest biome that has it, once a step (see {@link FarBiome}); or a structure, which the step picks.
 *
 * <p>The way blocked, the same for every step:
 * <ol>
 * <li>stuck where it stands (see {@link Stuck}): the step fails, saying so;</li>
 * <li>one of the explorer's places: on to the next, there are more like it;</li>
 * <li>a far biome or a structure: on from where it got to, where the next stretch may well go, up to
 * {@link Budgets.Explore#TRIP_RETRIES} times;</li>
 * <li>then that one is given up: a biome, it looks around anew from where it got to; a structure, the
 * step picks another.</li>
 * </ol>
 */
final class Expedition {

	/** What it came to; what to do about it is the step's. */
	enum Result {
		/** Working out where to, or on the way. */
		UNDERWAY,
		/** There, or done with that place: look round here. */
		LOOK,
		/** It stands in the nearest biome that has it: look through everything loaded, there's nowhere else (then {@link #failure}). */
		LOOK_WIDE,
		/** Nowhere it could go beats waiting here (only if it may wait, see {@link #further}). */
		STAY,
		/** No getting to the structure: another one. */
		UNREACHED,
		/** Nowhere left to go, or stuck: see {@link #failure}. */
		FAILED
	}

	/**
	 * What it's after.
	 *
	 * @param item     what the order's explorers are kept by
	 * @param name     what isn't around, for what it says
	 * @param worth    how much of it a chunk of each biome has; not changed after this, other threads read it
	 * @param layer    where in the world it is
	 * @param landOnly it isn't what's under water: oceans and rivers are out
	 * @param sight    blocks round it the step looks through where it stops
	 */
	record Quarry(Item item, String name, Map<Holder<Biome>, Double> worth, Habitat.Layer layer, boolean landOnly, int sight) {
	}

	private enum Stage {
		MAP, LOCATE, GOING
	}

	private enum Trip {
		PLACE, BIOME, STRUCTURE
	}

	private final ServerPlayer requester;
	private final Mode mode;
	private final Quarry quarry;
	private final Habitat.Layer layer;
	/** Per item, the order's (see Memory.Order). */
	private final Map<Item, Explorer> explorers;
	/** What it remembers for the step it's part of. */
	private final Memory.Expedition memory = new Memory.Expedition();
	private Explorer explorer;
	private FarBiome locating;
	private Stage stage = Stage.MAP;
	private Trip trip;
	private BlockPos to;
	private int left;
	private boolean mayStay;
	private boolean announced;
	private String failure;

	Expedition(ServerPlayer requester, ServerLevel level, Mode mode, Quarry quarry, Map<Item, Explorer> explorers) {
		this.requester = requester;
		this.mode = mode;
		this.quarry = quarry;
		this.layer = Habitat.in(level, quarry.layer());
		this.explorers = explorers;
	}

	String failure() {
		return failure;
	}

	/** Some biome has it: there's somewhere for {@link #further} to go. If none does, only a structure may. */
	boolean biomesHaveIt() {
		return !quarry.worth().isEmpty();
	}

	/** On its way somewhere: what it passes is worth a look. */
	boolean going() {
		return stage == Stage.GOING;
	}

	/** It has looked through everything this many blocks round here: nowhere to go back to (see Explorer#look). */
	void seen(BotPlayer bot, int blocks) {
		if (explorer != null) {
			explorer.look(bot.blockPosition(), blocks);
		}
	}

	/**
	 * None around: on to the next place that may have it.
	 *
	 * @param more    how many it still wants
	 * @param looked  it has looked round here, as far as its sight goes: the next place is somewhere else
	 * @param mayStay it comes to where the bot is (monsters do): staying is a place too, weighed like the others
	 */
	Result further(BotPlayer bot, int more, boolean looked, boolean mayStay) {
		this.left = more;
		this.mayStay = mayStay;
		if (explorer == null) {
			ServerLevel level = bot.level();
			explorer = explorers.computeIfAbsent(quarry.item(), i -> new Explorer(level, bot.blockPosition(), quarry.worth(),
					layer != Habitat.Layer.SURFACE, quarry.landOnly(), quarry.sight(), mode.speed()));
			explorer.restartClock(); // this step's own time to look (see Explorer#restartClock)
		}
		if (looked) {
			seen(bot, quarry.sight());
		}
		stage = Stage.MAP;
		return next(bot);
	}

	/** Off to a structure of the step's choosing. */
	Result toStructure(BotPlayer bot, BlockPos at) {
		return setOff(bot, Trip.STRUCTURE, at);
	}

	Result tick(BotPlayer bot) {
		return switch (stage) {
			case MAP -> next(bot);
			case LOCATE -> locate(bot);
			case GOING -> going(bot);
		};
	}

	private Result next(BotPlayer bot) {
		if (!explorer.ready()) {
			return Result.UNDERWAY;
		}
		ServerLevel level = bot.level();
		BlockPos here = bot.blockPosition();
		if (mayStay && explorer.staying(level, here, quarry.worth().getOrDefault(level.getBiome(here), 0.0), left)) {
			return Result.STAY;
		}
		ServerPlayer owner = bot.current(requester);
		BlockPos next = explorer.timeUp() ? null : explorer.next(level, here, owner != null && owner.level() == level ? owner.blockPosition() : null, left);
		if (next != null) {
			if (!announced) {
				announced = true;
				bot.log("探索地图算好了，用了 " + explorer.tookMillis() + " 毫秒");
				bot.say(requester, "附近没有" + quarry.name() + "，到方圆 " + Budgets.Explore.RADIUS + " 格内可能有的地方找。");
			}
			bot.log("去 " + next.getX() + ", " + next.getZ() + " 找（" + FarBiome.name(explorer.headingBiome()) + "）");
			return setOff(bot, Trip.PLACE, next);
		}
		if (explorer.nowhereInRange() && !memory.triedFar) {
			memory.triedFar = true;
			locating = new FarBiome(level, b -> quarry.worth().getOrDefault(b, 0.0) > 0 && !(quarry.landOnly() && Explorer.water(b)), here);
			stage = Stage.LOCATE;
			return Result.UNDERWAY;
		}
		if (mayStay) {
			return Result.STAY;
		}
		return fail(bot, explorer.timeUp() ? "找了 " + explorer.seconds() / 60 + " 分钟，没找到" + quarry.name()
				: "方圆 " + Budgets.Explore.RADIUS + " 格内能去的地方都找过了，没找到" + quarry.name());
	}

	private Result locate(BotPlayer bot) {
		switch (locating.poll()) {
			case SEARCHING -> {
				return Result.UNDERWAY;
			}
			case ERROR -> {
				return fail(bot, FarBiome.errorText());
			}
			case NONE -> {
				return fail(bot, Budgets.Explore.FAR + " 格内没有哪个群系有" + quarry.name());
			}
			case FOUND -> {
			}
		}
		if (locating.here()) {
			failure = "就在会有" + quarry.name() + "的群系（" + locating.biomeName() + "）里，但附近没找到";
			return Result.LOOK_WIDE;
		}
		BlockPos at = locating.at();
		bot.say(requester, "附近没有" + quarry.name() + "，去约 " + locating.distance() + " 格外的 " + locating.biomeName() + "（" + at.getX() + ", " + at.getZ() + "）找。");
		return setOff(bot, Trip.BIOME, at);
	}

	private Result setOff(BotPlayer bot, Trip trip, BlockPos to) {
		this.trip = trip;
		this.to = to;
		memory.blocked = 0;
		stage = Stage.GOING;
		return head(bot);
	}

	/** Towards it from here, at the height what it's after is at (see Habitat). */
	private Result head(BotPlayer bot) {
		bot.movement().goTo(Habitat.arrived(to, layer), Habitat.target(bot.level(), to, layer, bot.blockPosition()), mode, !Habitat.heightKnown(layer));
		return Result.UNDERWAY;
	}

	private Result going(BotPlayer bot) {
		if (trip == Trip.PLACE) {
			explorer.tick();
		}
		MovementController.Status status = bot.movement().status();
		if (status == MovementController.Status.ARRIVED || (trip == Trip.PLACE && explorer.timeUp())) {
			return done(bot, Result.LOOK);
		}
		if (status == MovementController.Status.MOVING) {
			return Result.UNDERWAY;
		}
		String why = bot.movement().failReason();
		if (Stuck.here(bot)) {
			return fail(bot, Stuck.say(why));
		}
		if (trip == Trip.PLACE) {
			bot.log("去不了那里（" + why + "），换一处");
			return done(bot, Result.LOOK);
		}
		String there = to.getX() + ", " + to.getZ();
		if (++memory.blocked <= Budgets.Explore.TRIP_RETRIES) {
			bot.log("去 " + there + " 的路上受阻（" + why + "），从这里再走（第 " + memory.blocked + " 次）");
			return head(bot);
		}
		bot.log("去 " + there + " 的路上多次受阻（" + why + "），不去那里了");
		Trace.event(bot, "expedition.givenUp", "item", quarry.item(), "trip", trip, "to", to, "blocked", memory.blocked, "why", why);
		return done(bot, trip == Trip.STRUCTURE ? Result.UNREACHED : Result.LOOK);
	}

	private Result done(BotPlayer bot, Result result) {
		bot.movement().stop();
		if (trip == Trip.PLACE) {
			explorer.leavePlace();
		} else if (trip == Trip.BIOME) {
			explorers.remove(quarry.item()); // from here it looks around anew
			explorer = null;
		}
		return result;
	}

	private Result fail(BotPlayer bot, String why) {
		failure = why;
		bot.movement().stop();
		return Result.FAILED;
	}

	/** For /bot status. */
	String describe() {
		return switch (stage) {
			case MAP -> "看哪里有";
			case LOCATE -> "搜索远处的群系";
			case GOING -> "去 " + to.getX() + ", " + to.getZ() + (explorer == null ? "" : "（已找 " + explorer.seconds() + " 秒）");
		};
	}

	void cancel() {
		if (locating != null) {
			locating.cancel();
		}
	}
}
