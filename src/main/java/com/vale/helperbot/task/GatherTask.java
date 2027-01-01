package com.vale.helperbot.task;

import com.vale.helperbot.memory.Memory;
import com.vale.helperbot.game.Vitals;
import com.vale.helperbot.rules.Estimates;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.Hands;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.guard.Guard;
import com.vale.helperbot.game.BiomeHints;
import com.vale.helperbot.path.BreakTimes;
import com.vale.helperbot.game.DropAnalysis;
import com.vale.helperbot.knowledge.Obtainability;
import com.vale.helperbot.path.MineCost;
import com.vale.helperbot.path.MineSpot;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.stream.Stream;

/**
 * Collect N of any item that comes from breaking a block: works out which blocks drop it and
 * which of the player's tools work (from the real loot tables), finds them nearby or in the
 * right biome far away, mines them like a player and picks up the drops. A step of an order (see
 * {@link AcquireTask}), done where the items are: the way back, and telling the player it's all there, are the order's.
 */
public class GatherTask implements BotTask {

	private enum Phase {
		PREPARE, FIND, AWAY, WAY, APPROACH, MINE, FETCH
	}

	private final ServerPlayer requester;
	private final Mode mode;
	private final Item item;
	private final int wanted;
	private Phase phase = Phase.PREPARE;
	/** Items on the ground are sources too (see DropFetch): the one it's fetching, in FETCH. */
	private final DropFetch drops;
	/** What this step remembers (see Memory.Gathering), and about the block it's going for (Memory.Target). */
	private final Memory.Gathering memory = new Memory.Gathering();
	private Memory.Target forTarget = new Memory.Target();
	private int startCount;
	/** The last block mined, to see afterwards whether it dropped what it should have. */
	private BlockPos lastBreak;
	private Block lastBreakBlock;
	private int lastBreakTick;
	/**
	 * Breaks in a row that should have dropped the item (checked beforehand) and didn't. That
	 * means a bug somewhere or another mod changing drops: reported in detail, not guessed at.
	 */
	private int anomalies;
	/** What's out of reach, for the whole order: a new gathering step starting over would only find it out again. */
	private final OutOfReach unreachable;
	private final WhichOne which;
	/** See the constructor: null for an ordinary gathering. */
	private final Set<Block> onlyFrom;
	/** For this item, the whole order long (see Explorer). */
	private final Map<Item, Explorer> explorers;

	/** Search nodes left for this place: spent on what turns out out of reach, whole again once it gets somewhere. */
	private int budget = Budgets.Movement.LOCK_NODES;

	/** Blocks that drop the item with a tool we have, and the inventory slot (or HAND) to use. */
	private final Map<Block, Integer> toolFor = new HashMap<>();
	/** The item that was in each tool slot when it was chosen, to notice the player moving it. */
	private final Map<Block, Item> toolItems = new HashMap<>();
	private List<BlockPos> targets = new ArrayList<>();
	private BlockPos current;
	private Block currentBlock;

	/** Looking further off, once there's none around (see #lookFurther). */
	private Expedition away;
	/** For /bot status: how long the current phase has been running. */
	private Phase lastPhase;
	private int phaseTicks;
	private int blocksMined;

	/** On its own, of no order (it ends where it is, like any): for a scene. */
	public GatherTask(ServerPlayer requester, Item item, int wanted, Mode mode) {
		this(requester, item, wanted, mode, new OutOfReach(), new HashMap<>(), new ArrayList<>(), null);
	}

	/**
	 * @param structuresDone see {@link #structuresDone}: the order's, for this item
	 * @param onlyFrom null, or the blocks it may get the item from (of those that drop it): the ground,
	 *                 for building blocks (see RestockStep), not a player's farmland for dirt. With
	 *                 it, it gathers near here only: when what's around runs out, it's done with what
	 *                 it has, never off to explore.
	 */
	GatherTask(ServerPlayer requester, Item item, int wanted, Mode mode, OutOfReach unreachable, Map<Item, Explorer> explorers,
			   List<BlockPos> structuresDone, Set<Block> onlyFrom) {
		this.structuresDone = structuresDone;
		this.onlyFrom = onlyFrom;
		this.unreachable = unreachable;
		this.which = new WhichOne(unreachable);
		this.drops = new DropFetch(unreachable, which);
		this.explorers = explorers;
		this.requester = requester;
		this.item = item;
		this.wanted = wanted;
		this.mode = mode;
	}

	@Override
	public boolean wantsPickup(ItemStack stack) {
		return stack.is(item);
	}

	@Override
	public Status tick(BotPlayer bot) {
		if (phase != lastPhase) {
			lastPhase = phase;
			phaseTicks = 0;
		} else {
			phaseTicks++;
		}
		if (lastBreak != null && bot.tickCount - lastBreakTick >= Budgets.Gather.DROP_CHECK_TICKS) {
			Status s = checkDrop(bot);
			if (s != null) {
				return s;
			}
		}
		if (phase != Phase.PREPARE) {
			if (collected(bot) >= wanted) {
				bot.movement().stop();
				return Status.DONE;
			}
			if (inventoryFull(bot) && (!bot.tidyInventory() || inventoryFull(bot))) {
				return giveUp(bot, "背包满了（扔掉自己捡的杂物后还是满的，剩下的都是你给的东西或任务要的东西）");
			}
		}
		return switch (phase) {
			case PREPARE -> prepare(bot);
			case FIND -> find(bot);
			case AWAY -> away(bot);
			case WAY -> way(bot);
			case APPROACH -> approach(bot);
			case MINE -> mine(bot);
			case FETCH -> fetch(bot);
		};
	}

	// ---- planning -----------------------------------------------------------------------

	private Status prepare(BotPlayer bot) {
		ServerLevel level = bot.level();
		startCount = bot.getInventory().countItem(item);
		String refusal = Obtainability.refusal(level, item);
		if (refusal != null) {
			bot.say(requester, refusal);
			return Status.FAILED;
		}
		Map<Block, List<String>> candidates = DropAnalysis.candidates(level, bot, item);
		if (onlyFrom != null) {
			candidates = new HashMap<>(candidates);
			candidates.keySet().retainAll(onlyFrom);
		}
		if (candidates.isEmpty()) {
			bot.say(requester, Component.literal("没有哪种方块挖了会掉").append(item.getName())
					.append("。它可能要靠合成、熔炼、打怪、交易或钓鱼获得（这些还不支持），也可能生存模式里本来就拿不到。"));
			return Status.FAILED;
		}
		if (!refreshTools(bot, candidates.keySet())) {
			bot.say(requester, Component.literal("要采").append(item.getName()).append("，需要："
					+ DropAnalysis.describeOptions(candidates) + "。请右键我，放进我的背包。"));
			return Status.FAILED;
		}
		MutableComponent sources = Component.empty();
		int shown = 0;
		for (Block block : toolFor.keySet()) {
			if (shown++ == 3) {
				sources.append(" 等");
				break;
			}
			if (shown > 1) {
				sources.append("、");
			}
			sources.append(block.getName());
		}
		bot.say(requester, Component.literal("目标：").append(item.getName()).append(" ×" + wanted + "。来源：")
				.append(sources).append("。开始找。"));
		phase = Phase.FIND;
		return Status.RUNNING;
	}

	/** Recomputes which of our tools work for which blocks (tools wear out). False if none do. */
	private boolean refreshTools(BotPlayer bot, Set<Block> blocks) {
		toolFor.clear();
		toolItems.clear();
		for (Block block : blocks) {
			int slot = DropAnalysis.toolSlotFor(bot.level(), bot, bot.getInventory(), block, item);
			if (slot != DropAnalysis.NONE) {
				toolFor.put(block, slot == DropAnalysis.HAND ? Hands.HAND : slot);
				if (slot >= 0) {
					toolItems.put(block, bot.getInventory().getItem(slot).getItem());
				}
			}
		}
		return !toolFor.isEmpty();
	}

	// ---- finding ------------------------------------------------------------------------

	private Status find(BotPlayer bot) {
		if (onlyFrom != null && scanned) {
			// Near here only: one look round. What it didn't get from that is for the restock to
			// start over on (see RestockStep), not for scanning on and on through all the ground in
			// sight: boxed in, it went through every block of dirt under the floor, one by one.
			return giveUp(bot, "附近能挖的都试过了");
		}
		scanned = true;
		targets = scan(bot, Budgets.Gather.SCAN_CHUNKS);
		bot.log("附近扫描到 " + targets.size() + " 处" + item.getName().getString() + "（不算记下到不了的 " + unreachable.size() + " 处）");
		// What lies on the ground is a source too, blocks or none: with no block of it around it went
		// off looking far away, past the logs of the tree it had just felled. (Not for a restock: that's
		// the ground around, dug, see RestockStep.)
		if (!targets.isEmpty() || (onlyFrom == null && which.lying(bot, item, Budgets.Gather.DROP_RANGE) > 0)) {
			return nextTarget(bot);
		}
		return lookFurther(bot);
	}

	private List<BlockPos> scan(BotPlayer bot, int chunkRadius) {
		ServerLevel level = bot.level();
		return which.blocks(bot, chunkRadius, this::gives,
				pos -> Guard.canBreak(level, pos, level.getBlockState(pos)) && (onlyFrom == null || !bot.movement().hands().laid(pos)) // not its own bridge
						&& DropFetch.landsAt(level, pos, item) != null,
				64);
	}

	/** It has looked round once (see #find). */
	private boolean scanned;

	private Status nextTarget(BotPlayer bot) {
		if (!refreshTools(bot, new HashSet<>(toolFor.keySet()))) {
			return toolsGone(bot);
		}
		ServerLevel level = bot.level();
		drops.stop();
		behind = null;
		List<ItemEntity> lying = which.items(bot, item, Budgets.Gather.DROP_RANGE);
		targets.removeIf(p -> !stillGood(bot, p));
		if (targets.isEmpty()) {
			if (!lying.isEmpty()) {
				return goToSoonest(bot, List.of(), lying);
			}
			phase = Phase.FIND;
			return Status.RUNNING;
		}
		// By the sum (see WhichOne#cost): what only the sea has or not, and that or an item on the ground. Which block or item, the way there says.
		WhichOne.OfBlocks blocks = which.cheapest(bot, targets, cost(bot));
		BlockPos best = blocks.block();
		int needed = wanted - collected(bot);
		WhichOne.OnTheGround ground = which.onTheGround(bot, item, Budgets.Gather.DROP_RANGE, needed);
		com.vale.helperbot.trace.Trace.event(bot, "gather.pick", "item", item, "compared", blocks.compared(), "cheapest", best, "cost", blocks.cost(),
				"drop", ground.item(), "dropCost", ground.cost(), "lying", ground.lying(), "needed", needed, "targetsLeft", targets.size());
		if (!blocks.cant().isEmpty()) {
			bot.log(blocks.cant().size() + " 处判断为不去（附近没有能站着伸手够到的位置，或者挖的时候头在水下，或者一口气不够），跳过");
		}
		if (best == null) {
			return nextTarget(bot); // all of those were out of reach: look at the next few
		}
		boolean intoTheSea = Guard.ofTheSea(level.getBlockState(best)) && !ground.beats(blocks.cost());
		if (intoTheSea && !bot.movement().headUnderwater()) {
			return findWay(bot);
		}
		List<BlockPos> inSight = targets.stream().filter(p -> !Guard.ofTheSea(level.getBlockState(p)) && bot.movement().inSight(p)).toList();
		if (!intoTheSea && !(inSight.isEmpty() && lying.isEmpty())) {
			return goToSoonest(bot, inSight, lying);
		}
		// That one alone: down there already for what only the sea has, or none near enough to be searched for whole.
		takeOn(bot, best);
		goNear(bot, current);
		return Status.RUNNING;
	}

	/** That's the one it's going for now. */
	private void takeOn(BotPlayer bot, BlockPos block) {
		targets.remove(block);
		current = block;
		currentBlock = bot.level().getBlockState(block).getBlock();
		forTarget = new Memory.Target(); // (a new block: what the last one did doesn't count against it)
		phase = Phase.APPROACH;
	}

	/** Still one to go for: not found out of reach, nor changed since the scan (berries picked, crop trampled; or what's under it dug away, over lava). */
	private boolean stillGood(BotPlayer bot, BlockPos p) {
		return gives(bot.level().getBlockState(p)) && !unreachable.covers(bot, p) && DropFetch.landsAt(bot.level(), p, item) != null;
	}

	/** Mined with a tool it has, this gives the item. */
	private boolean gives(BlockState state) {
		return toolFor.containsKey(state.getBlock()) && DropAnalysis.dropsFrom(item, state);
	}

	/** What a block costs, from here, with the breath it has now: for one round of picking. */
	private ToDoubleFunction<BlockPos> cost(BotPlayer bot) {
		MineCost mining = new MineCost(bot.level(), bot, bot.movement().airProfile(), bot.movement().newEscape());
		return p -> cost(bot, p, mining);
	}

	/**
	 * Rough ticks to get {@code p}, per item it gives (a dead bush, about a stick each, before leaves, 1 in 50); NaN: it can't be, or it
	 * won't mine it (see {@link MineCost}). What being in water takes on top is counted for all that's still wanted: near but under
	 * water loses to dry land further off, unless it's only a block or two more.
	 */
	private double cost(BotPlayer bot, BlockPos p, MineCost mining) {
		int dig = dig(bot, p);
		if (dig == Integer.MAX_VALUE) {
			return Double.NaN;
		}
		int blocks = blocksLeft(bot, p);
		double work = mining.work(p, dig, blocks) - (blocks - 1) * dig; // (its own, and all the water adds)
		return WhichOne.cost(bot, p, toolFor.keySet(), work, Math.min(1, perBlock(bot, p)));
	}

	/** Ticks to mine it standing, with the tool it will really use for it (not just the fastest in the bag); MAX_VALUE: it can't be. */
	private int dig(BotPlayer bot, BlockPos p) {
		BlockState state = bot.level().getBlockState(p);
		int slot = toolFor.getOrDefault(state.getBlock(), Hands.HAND);
		return BreakTimes.ticksWith(bot.getInventory(), slot >= 0 ? bot.getInventory().getItem(slot) : ItemStack.EMPTY, bot.level(), p, state);
	}

	/** How many it gives, on average. */
	private double perBlock(BotPlayer bot, BlockPos p) {
		return Math.max(0.01, DropAnalysis.rate(item, bot.level().getBlockState(p).getBlock()));
	}

	/** Blocks like it to mine for all that's still wanted, on average. */
	private int blocksLeft(BotPlayer bot, BlockPos p) {
		return (int) Math.ceil(Math.max(1, wanted - collected(bot)) / perBlock(bot, p));
	}

	/** One to go for: a block to mine, or an item on the ground, and where it lay when the way was looked for. */
	private record Source(BlockPos block, ItemEntity item, Vec3 lay) {
		static Source of(BlockPos block) {
			return new Source(block, null, null);
		}

		static Source of(ItemEntity item) {
			return new Source(null, item, item.position());
		}

		BlockPos at() {
			return item == null ? block : item.blockPosition();
		}
	}

	/** What round here it's looking for a way to, or has looked for one (see goToSoonest, findWay). */
	private WhichOne.WayTo<Source> wayTo;

	/** Ticks of mining for one more, once at a block: as many like it as that takes on average (ten blocks of gravel for a flint). */
	private double oneMore(BotPlayer bot, BlockPos p) {
		return dig(bot, p) / Math.min(1, perBlock(bot, p));
	}

	/**
	 * Off to the one of those it has one more from soonest: the way there, and, at a block, the mining, and up to what that drops (see #spot). Not what all that's still wanted
	 * takes: each block is a way of its own, and for 64 of dirt, 3 ticks quicker a block to dig than the grass it stood on, it would go through
	 * the grass to what's buried under it, 35 ticks a block. Afloat, what each takes longer does count for all that's wanted, or it'd stay there
	 * for them (F2).
	 *
	 * <p>A pile on the ground counts for its stack, as far as that's wanted: what it has over one is as many blocks the less to mine, so it may
	 * lie further off by what the quickest of them take.
	 */
	private Status goToSoonest(BotPlayer bot, List<BlockPos> blocks, List<ItemEntity> lying) {
		com.vale.helperbot.trace.Trace.event(bot, "gather.way", "item", item, "targets", blocks, "lying", lying);
		int needed = wanted - collected(bot);
		double one = blocks.stream().mapToDouble(p -> oneMore(bot, p)).min().orElse(0);
		List<Source> any = Stream.concat(lying.stream().map(Source::of), blocks.stream().map(Source::of)).toList();
		wayTo = new WhichOne.WayTo<>(bot, any, s -> s.item != null ? DropFetch.pickupSpot(bot, s.item) : spot(bot, s.block, blocksLeft(bot, s.block)), Source::at,
				s -> s.item != null ? -one * (WhichOne.gives(s.item, needed) - 1) : oneMore(bot, s.block), mode);
		bot.movement().limitSearch(budget);
		phase = Phase.WAY;
		return Status.RUNNING;
	}

	/**
	 * What the sea has is in the water or nowhere, so whether it can be got at decides: before going
	 * in, one search for all of it in sight (see WhichOne.WayTo).
	 */
	private Status findWay(BotPlayer bot) {
		ServerLevel level = bot.level();
		List<BlockPos> ofTheSea = targets.stream().filter(p -> Guard.ofTheSea(level.getBlockState(p))).toList();
		com.vale.helperbot.trace.Trace.event(bot, "gather.way", "item", item, "targets", ofTheSea);
		wayTo = new WhichOne.WayTo<>(bot, ofTheSea.stream().map(Source::of).toList(), s -> spot(bot, s.block, 0), Source::at, mode);
		bot.movement().limitSearch(budget);
		phase = Phase.WAY;
		return Status.RUNNING;
	}

	private Status way(BotPlayer bot) {
		if (bot.movement().findingWay()) {
			return Status.RUNNING;
		}
		Source reached = wayTo.reached(s -> s.item != null ? s.item.isAlive() : stillGood(bot, s.block));
		com.vale.helperbot.trace.Trace.event(bot, "gather.way.end", "end", bot.movement().wayEnd(), "chosen", reached == null ? null : reached.at(),
				"drop", reached == null ? null : reached.item);
		if (reached != null && reached.item != null) {
			drops.startOnTheWay(bot, reached.item, reached.lay);
			wayTo.settle(reached);
			phase = Phase.FETCH;
			return fetch(bot);
		}
		if (reached != null) {
			takeOn(bot, reached.block);
			wayTo.settle(reached);
			return approach(bot); // (within reach as it stood, it's there already)
		}
		if (wayTo.reached(s -> true) != null) {
			return nextTarget(bot); // (the one it gets to is gone meanwhile)
		}
		List<Source> none = wayTo.lookedFor();
		bot.log("这 " + none.size() + " 处" + item.getName().getString() + "都到不了（" + bot.movement().failReason() + "）");
		none.forEach(s -> {
			if (s.item != null) {
				unreachable.tripFailed(bot, s.item);
			} else {
				unreachable.tripFailed(bot, s.block);
			}
		});
		bot.movement().stop();
		return spent(bot);
	}

	/**
	 * Where it can be mined from: within arm's reach, and, with a face open to air or water, in sight, like a player has to see what
	 * they mine: within reach isn't enough from the bottom of a hole, with the floor in between
	 * (it would stop there, set about mining the floor as "in the way", and give the block up).
	 * Buried ones (ore in rock) have no such spot: getting close and digging through is the way.
	 * Not from inside a protected chunk: it can't do anything there (see ProtectionZones).
	 *
	 * <p>It has the item once it has picked it up, not once the block is mined: what it takes to walk up to that counts from each such place.
	 * Else it would stand and mine all within its reach, and with it what the drops lie on and what it's to walk away over (RB3).
	 *
	 * @param blocks how many like it to count, where it's afloat or under water, what each takes longer there for; 0: any place will do
	 */
	private PathGoal spot(BotPlayer bot, BlockPos p, int blocks) {
		ServerLevel level = bot.level();
		return PathGoal.withLeft(MineSpot.reachGoal(p, MineSpot.reach(bot), MineSpot.standing(bot).eyeHeight(), MineSpot.exposed(level, p),
				!Guard.ofTheSea(level.getBlockState(p)), (double) dig(bot, p) * blocks), 0, DropFetch.toDropOf(bot, p, item, mode));
	}

	/** Walk to any spot from which the block is within arm's reach. */
	private void goNear(BotPlayer bot, BlockPos block) {
		bot.movement().goTo(spot(bot, block, 1), block, mode);
		bot.movement().limitSearch(budget);
	}

	/** None around: on to where there may be some (see Expedition). */
	private Status lookFurther(BotPlayer bot) {
		if (onlyFrom != null) {
			return giveUp(bot, "附近的挖完了"); // near here only (see the constructor)
		}
		ServerLevel level = bot.level();
		if (away == null) {
			// How much a chunk of each biome has, on average, by how the game makes it (see BiomeHints).
			away = new Expedition(requester, level, mode, new Expedition.Quarry(item, item.getName().getString(), new HashMap<>(BiomeHints.perChunk(level, toolFor.keySet())),
					BiomeHints.layerFor(level, toolFor.keySet()), !seaOnly(), Budgets.Gather.SCAN_CHUNKS * 16), explorers);
		}
		budget = Budgets.Movement.LOCK_NODES;
		phase = Phase.AWAY;
		if (away.biomesHaveIt()) {
			return went(bot, away.further(bot, Math.max(1, wanted - collected(bot)), true, false));
		}
		// No biome generates it: the structures built with it, nearest first.
		var built = com.vale.helperbot.game.StructureIndex.holding(level, toolFor.keySet());
		if (structureTrip != null) {
			// Back to looking further after going there: nothing (more) to be had from it.
			doneWith(bot, "那里没有（更多）能采的了");
		}
		BlockPos at = structuresDone.size() >= Budgets.Gather.MAX_STRUCTURES ? null
				// Not just the nearest: the best by distance over the chance one has it (a bastion has
				// nether wart one time in four, a fortress nine in ten; see StructureOdds).
				: com.vale.helperbot.game.StructureOdds.nearestWorthIt(level, built, toolFor.keySet(), bot.blockPosition(), structuresDone);
		if (at == null) {
			return giveUp(bot, built.isEmpty() ? "附近已加载的区域里没有，也不知道该去哪找" : "去过的结构里都没找到");
		}
		structureTrip = at;
		bot.say(requester, Component.literal("它在结构里才有，去 " + at.getX() + ", " + at.getZ() + " 找。"));
		return went(bot, away.toStructure(bot, at));
	}

	/** All it comes from is what the sea alone has (see Guard#ofTheSea): the one thing to go to the sea for. */
	private boolean seaOnly() {
		return toolFor.keySet().stream().allMatch(b -> Guard.ofTheSea(b.defaultBlockState()));
	}

	/**
	 * Structures done with for this item, the whole order long: got there and found none it could
	 * take, or never got there (the way kept being blocked: a lava lake its windows couldn't see
	 * round, say; maybe there's a way, but not one it finds). Not the ones it got some from: another
	 * step may go back for more. It used to be this step's alone: a new step after a failed one went
	 * back to the bastion it had just been through, then on to the one it couldn't reach, and round.
	 * The next order starts afresh.
	 */
	private final List<BlockPos> structuresDone;
	/** The structure it's on its way to or at, until it's done with it (see #doneWith). */
	private BlockPos structureTrip;

	private void doneWith(BotPlayer bot, String why) {
		bot.log("这一单不再去 " + structureTrip.getX() + ", " + structureTrip.getZ() + " 的结构找" + item.getName().getString() + "（" + why + "）");
		structuresDone.add(structureTrip);
		structureTrip = null;
	}

	private Status away(BotPlayer bot) {
		// (Swimming over the sea bed it's on its way somewhere better: what's under it isn't worth a search.)
		if (phaseTicks > 0 && phaseTicks % Budgets.Gather.TRAVEL_SCAN_INTERVAL == 0 && away.going() && (!bot.movement().isInWater() || seaOnly())) {
			List<BlockPos> found = scan(bot, Budgets.Gather.TRAVEL_SCAN_CHUNKS);
			if (!found.isEmpty()) {
				targets = found;
				bot.movement().stop();
				return nextTarget(bot);
			}
			// Only what it has looked through is seen, less than where it stops.
			away.seen(bot, Budgets.Gather.TRAVEL_SCAN_CHUNKS * 16);
		}
		return went(bot, away.tick(bot));
	}

	private Status went(BotPlayer bot, Expedition.Result result) {
		switch (result) {
			case LOOK -> phase = Phase.FIND;
			case LOOK_WIDE -> {
				targets = scan(bot, Budgets.Explore.WIDE_SCAN_CHUNKS);
				return targets.isEmpty() ? giveUp(bot, away.failure()) : nextTarget(bot);
			}
			case UNREACHED -> {
				doneWith(bot, "去不了，路上多次受阻");
				phase = Phase.FIND;
			}
			case FAILED -> {
				if (structureTrip != null) {
					doneWith(bot, "被困在半路");
				}
				return giveUp(bot, away.failure());
			}
			default -> {
			}
		}
		return Status.RUNNING;
	}

	/** That search came to nothing: on to the next target, or with the budget gone, somewhere else. */
	private Status spent(BotPlayer bot) {
		budget -= bot.movement().searchedNodes();
		if (budget > 0) {
			return nextTarget(bot);
		}
		bot.log("这里搜够了，都到不了，换个地方");
		targets.clear();
		return lookFurther(bot);
	}

	// ---- mining and collecting ----------------------------------------------------------

	private Status approach(BotPlayer bot) {
		if (!bot.level().getBlockState(current).is(currentBlock)) {
			// Someone else got it (or, if it was only in the way, it's gone: good).
			return behind != null ? backToTarget(bot) : nextTarget(bot);
		}
		MovementController.Status status = bot.movement().status();
		if (status == MovementController.Status.ARRIVED) {
			budget = Budgets.Movement.LOCK_NODES;
			phase = Phase.MINE;
		} else if (status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) {
			bot.log("走不到 " + current.toShortString() + "（" + bot.movement().failReason() + "），换下一个目标");
			unreachable.tripFailed(bot, realTarget());
			behind = null;
			bot.movement().stop();
			return spent(bot);
		}
		return Status.RUNNING;
	}


	private Status mine(BotPlayer bot) {
		ServerLevel level = bot.level();
		Vec3 eye = bot.getEyePosition();
		Vec3 center = Vec3.atCenterOf(current);
		if (eye.distanceTo(center) > bot.blockInteractionRange()) {
			return notAsPlanned(bot, "差 " + String.format(java.util.Locale.ROOT, "%.2f", eye.distanceTo(center) - bot.blockInteractionRange()) + " 格");
		}
		BlockPos blocker = MineSpot.blockerOf(level, eye, current);
		if (blocker != null) {
			return clearTheView(bot, blocker);
		}
		forTarget.reachBounces = 0;
		// Mining what was only in the way: the best tool for it, nothing to check about its drops.
		boolean obstacle = behind != null;
		BlockPos aim = current;
		Block aimBlock = currentBlock;
		int tool = obstacle ? Hands.AUTO_TOOL : toolFor.getOrDefault(currentBlock, Hands.HAND);
		// The slot was worked out earlier; the player may have rearranged the bag since.
		if (tool >= 0 && bot.getInventory().getItem(tool).getItem() != toolItems.get(currentBlock)) {
			return toolMoved(bot);
		}
		// Before the first hit: with what's actually in hand, on the block as it actually is, would
		// it drop the item? The plan says so; this catches the hand drifting from the plan for any
		// reason, before a block is wasted, instead of guessing afterwards. Checked inside the mining
		// step, after it took the tool out: taking it out again here would swap it back.
		BlockState targetState = level.getBlockState(current);
		int plannedTool = tool;
		java.util.function.Predicate<ItemStack> handOk = obstacle ? null : held -> handFits(bot, targetState, held, plannedTool);
		Hands.MineResult result = bot.movement().hands().mineTarget(aim, aimBlock, tool, handOk);
		return afterHit(bot, result, aim, aimBlock, tool, obstacle, targetState);
	}

	/** Like a player, the bot has to see the block: what's in the way is the next job. */
	private Status clearTheView(BotPlayer bot, BlockPos blocker) {
		ServerLevel level = bot.level();
		BlockState blockerState = level.getBlockState(blocker);
		// What's in the way was planned with the route (see PathGoal#toClear): whether it's all right
		// to mine it from here (not its own floor, the head out of the water when it goes, one breath)
		// is the plan's to say, checked for all of it at once. Not among what it checked (off the middle
		// of the cell, sand fell in, someone put a block there): ask the plan again, from here.
		java.util.List<BlockPos> planned = bot.movement().work();
		if (planned == null || !planned.contains(blocker)) {
			return notAsPlanned(bot, "被 " + blocker.toShortString() + " 的" + blockerState.getBlock().getName().getString() + "挡着");
		}
		// (Not counted as getting on: only a block mined is. Reset here, a plan that kept missing a
		// block went round and round for good: V1.)
		if (behind == null && gives(blockerState) && Guard.canBreak(level, blocker, blockerState)) {
			// The blocker is something we want too: take it first, and the one behind it next
			// (back on the list: it was taken off when picked, and used to be forgotten, leaving
			// part of an ore vein behind).
			if (!targets.contains(current)) {
				targets.add(current);
			}
			targets.remove(blocker);
			current = blocker;
			currentBlock = blockerState.getBlock();
			return Status.RUNNING;
		}
		if (!Guard.canBreak(level, blocker, blockerState)) {
			bot.log(blocker.toShortString() + " 的" + blockerState.getBlock().getName().getString() + "挡着"
					+ realTarget().toShortString() + "，又不能挖，换下一个目标");
			dropTarget(bot);
			return nextTarget(bot);
		}
		// Mined from here, as planned, with the target next. (It used to be a job of its own, a spot
		// to stand and a route for each block, judged on the world as it was then: see IC2.)
		if (behind == null) {
			behind = current;
			behindBlock = currentBlock;
		}
		bot.log(blocker.toShortString() + " 的" + blockerState.getBlock().getName().getString() + "挡着"
				+ item.getName().getString() + "，先挖它");
		current = blocker;
		currentBlock = blockerState.getBlock();
		return Status.RUNNING;
	}

	/**
	 * Just "arrived" and out of reach or sight all the same: plan again from here. Once or twice it's
	 * the world (sand fell into the gap). Again and again, the plan's idea of where it can mine from
	 * isn't what the mining finds: a bug to fix there; here, said out loud and left, instead of going
	 * between the two without a word (it stood still for minutes so).
	 */
	private Status notAsPlanned(BotPlayer bot, String what) {
		if (++forTarget.reachBounces > Budgets.Gather.MAX_REACH_BOUNCES) {
			bot.log("异常：规划说站在这里够得着 " + realTarget().toShortString() + "，实际" + what
					+ "（机器人 " + String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f", bot.getX(), bot.getY(), bot.getZ())
					+ "）。这是 bug，请把这段日志发给开发者；先换下一个");
			forTarget.reachBounces = 0;
			dropTarget(bot);
			return nextTarget(bot);
		}
		BlockPos target = realTarget();
		current = target;
		currentBlock = behind != null ? behindBlock : currentBlock;
		behind = null;
		goNear(bot, current);
		phase = Phase.APPROACH;
		return Status.RUNNING;
	}

	/** The tool isn't where it was (the player rearranged the bag): work it out again. */
	private Status toolMoved(BotPlayer bot) {
		bot.log("工具位置变了，重新确认工具");
		if (!refreshTools(bot, new HashSet<>(toolFor.keySet()))) {
			return toolsGone(bot);
		}
		if (!toolFor.containsKey(currentBlock)) {
			reject(bot, current);
			return nextTarget(bot); // no tool left for this kind of block, but for others
		}
		return Status.RUNNING;
	}

	/** What came of this tick's mining. */
	private Status afterHit(BotPlayer bot, Hands.MineResult result, BlockPos aim, Block aimBlock, int tool,
							boolean obstacle, BlockState targetState) {
		if (result == Hands.MineResult.WRONG_HAND) {
			ItemStack held = bot.getMainHandItem();
			bot.log("手里的东西挖不出" + item.getName().getString() + "：计划用 " + toolName(bot, tool) + "，手里是 "
					+ (held.isEmpty() ? "空手" : held.getHoverName().getString()) + "，方块 " + targetState + "；重新选工具");
			refreshTools(bot, new HashSet<>(toolFor.keySet()));
			if (!toolFor.containsKey(currentBlock) || ++memory.handFixes > 2) {
				bot.log("还是不行，跳过这一块（这是个 bug，请把这段日志发给开发者）");
				memory.handFixes = 0;
				dropTarget(bot);
				return nextTarget(bot);
			}
			return Status.RUNNING;
		}
		if (result == Hands.MineResult.RUNNING) {
			memory.handFixes = 0;
		}
		if (result == Hands.MineResult.FAILED) {
			bot.log("挖不了 " + aim.toShortString() + "（" + aimBlock.getName().getString() + "），换下一个目标");
			dropTarget(bot);
			return nextTarget(bot);
		}
		if (obstacle && (result == Hands.MineResult.DONE || result == Hands.MineResult.GONE)) {
			return backToTarget(bot); // out of the way
		}
		if (result == Hands.MineResult.GONE) {
			// Changed or went by itself (fell off with its root, turned into another block,
			// someone else took it): not its break, so nothing to record or check.
			bot.log(current.toShortString() + " 的方块自己变了/没了，换下一个");
			return nextTarget(bot);
		}
		if (result == Hands.MineResult.DONE) {
			blocksMined++;
			// Noted to check it dropped what it should (see checkDrop); what came out is a source
			// like any other now, and the nearest, so usually picked up next.
			int brokeAt = bot.movement().hands().lastBreakTick();
			bot.loot().onBreak(current, brokeAt);
			lastBreak = current;
			lastBreakBlock = currentBlock;
			lastBreakTick = brokeAt;
			return nextTarget(bot);
		}
		return Status.RUNNING;
	}

	/** The hand as far as drops go: plain items act like a bare hand, tools by kind and enchantments. */
	private record HandKey(BlockState state, Item tool, Object enchantments) {
		static HandKey of(BlockState state, ItemStack held) {
			boolean plain = !held.isDamageableItem() && !held.isEnchanted();
			return plain ? new HandKey(state, null, null)
					: new HandKey(state, held.getItem(), Vitals.enchantments(held));
		}
	}

	/** Simulation results, per block state and hand: the answer never changes within a task. */
	private final Map<HandKey, Boolean> dropCheck = new HashMap<>();

	/**
	 * Is what's in hand right for this block? For drops that always come, simulate the break
	 * with exactly this hand (once per state and hand, then remembered). For chance drops (apples
	 * from leaves) a simulation can come up empty by bad luck, so check instead that the hand holds
	 * what the plan chose: the plan already worked out that it can drop the item.
	 */
	private boolean handFits(BotPlayer bot, BlockState state, ItemStack held, int tool) {
		if (DropAnalysis.rate(item, state.getBlock()) >= Estimates.Gather.SURE_DROP_RATE) {
			return dropCheck.computeIfAbsent(HandKey.of(state, held),
					k -> DropAnalysis.wouldDrop(bot.level(), bot, state, held, item));
		}
		if (tool == Hands.HAND) {
			return !held.isDamageableItem() && !held.isEnchanted();
		}
		return held.getItem() == toolItems.get(currentBlock);
	}

	private String toolName(BotPlayer bot, int tool) {
		if (tool == Hands.HAND) {
			return "空手";
		}
		if (tool == Hands.AUTO_TOOL) {
			return "自动选择";
		}
		return bot.getInventory().getItem(tool).getHoverName().getString();
	}

	/**
	 * A few ticks after a break: did it drop the item? It was checked beforehand that it should,
	 * so if a block that (nearly) always drops it gave nothing, something is wrong in the code (or
	 * another mod changes the drop): log the details, skip it and carry on; stop only if it keeps
	 * happening.
	 */
	private Status checkDrop(BotPlayer bot) {
		BlockPos pos = lastBreak;
		lastBreak = null;
		if (bot.loot().dropped(pos, lastBreakTick, item)) {
			anomalies = 0;
			return null;
		}
		if (DropAnalysis.rate(item, lastBreakBlock) < Estimates.Gather.SURE_DROP_RATE) {
			return null; // a chance drop (flint from gravel, apples): nothing to read into
		}
		anomalies++;
		bot.log("异常：挖掉 " + pos.toShortString() + " 的" + lastBreakBlock.getName().getString() + "，按掉落表应该掉"
				+ item.getName().getString() + "，实际没掉（手里：" + (bot.getMainHandItem().isEmpty() ? "空手"
				: bot.getMainHandItem().getHoverName().getString()) + "）");
		if (anomalies >= Budgets.Gather.MAX_ANOMALIES) {
			return giveUp(bot, "连续 " + anomalies + " 块该掉" + item.getName().getString() + "却没掉，可能是 bug 或者别的模组改了掉落（详情见 /bot log）");
		}
		return null;
	}

	/** Fetching an item from the ground; once it's picked up (or out of reach, or has rolled off elsewhere), the next source. */
	private Status fetch(BotPlayer bot) {
		if (drops.tick(bot, mode) == DropFetch.Result.RUNNING) {
			return Status.RUNNING;
		}
		return nextTarget(bot);
	}

	private void reject(BotPlayer bot, BlockPos pos) {
		if (pos != null) {
			unreachable.refused(bot, pos, "couldn't be mined from where it stood");
		}
	}

	// ---- bookkeeping --------------------------------------------------------------------

	/** True once it stopped because no tool it has can mine any source any more (worn out, taken). */
	private boolean toolsGone;
	/**
	 * The target waiting behind the block it's on now, when that block is only in the way (dirt
	 * over clay): what's in the way is a job like any other, planned and mined on its own (a breath
	 * for it, a spot to stand), and then the target is next. It used to be mined on the spot as an
	 * "obstacle", counted with the target as one piece of work: under deep water that never fit one
	 * breath, and the target was given up.
	 */
	private BlockPos behind;
	private Block behindBlock;

	/** The block it's really after: the one behind what's in the way, or the current one. */
	private BlockPos realTarget() {
		return behind != null ? behind : current;
	}

	/** Can't do this target now (and whatever was in its way goes with it). */
	private void dropTarget(BotPlayer bot) {
		reject(bot, realTarget());
		behind = null;
	}

	/** What was in the way is gone: on to the target behind it, from right here if that's where the plan has it mined from. */
	private Status backToTarget(BotPlayer bot) {
		current = behind;
		currentBlock = behindBlock;
		behind = null;
		if (bot.movement().work() != null) {
			phase = Phase.MINE;
			return Status.RUNNING;
		}
		goNear(bot, current);
		phase = Phase.APPROACH;
		return Status.RUNNING;
	}

	boolean toolsGone() {
		return toolsGone;
	}

	/**
	 * The tools for this ran out (worn out, or taken from the bag). Not a failure of the source:
	 * the plan can make a new tool and carry on.
	 */
	private Status toolsGone(BotPlayer bot) {
		toolsGone = true;
		return giveUp(bot, "能挖" + item.getName().getString() + "的工具用坏了（或者被拿走了）");
	}

	/** Stops, with what it has: done if that's anything. */
	private Status giveUp(BotPlayer bot, String reason) {
		int got = collected(bot);
		bot.say(requester, Component.literal(reason + "（").append(item.getName()).append(" 采到 " + got + "/" + wanted + "）。"));
		bot.movement().stop();
		return got > 0 ? Status.DONE : Status.FAILED;
	}

	private int collected(BotPlayer bot) {
		return Math.max(0, bot.getInventory().countItem(item) - startCount);
	}

	private boolean inventoryFull(BotPlayer bot) {
		Inventory inv = bot.getInventory();
		return inv.getFreeSlot() < 0 && inv.getSlotWithRemainingSpace(new ItemStack(item)) < 0;
	}

	@Override
	public void onEnd(BotPlayer bot, Status status) {
		if (away != null) {
			away.cancel();
		}
	}

	@Override
	public String describe() {
		String what = item.getName().getString() + " ×" + wanted;
		return describePhase(what) + "（这一步已 " + String.format("%.1f", phaseTicks / 20.0) + " 秒，已挖 " + blocksMined + " 块）";
	}

	private String describePhase(String what) {
		return switch (phase) {
			case PREPARE -> "采集 " + what + "：分析中";
			case FIND -> "采集 " + what + "：在附近找";
			case AWAY -> "采集 " + what + "：" + away.describe();
			case WAY -> "采集 " + what + "：想去哪一处";
			case APPROACH -> "采集 " + what + "：走向 " + current.toShortString();
			case MINE -> "采集 " + what + "：正在挖 " + current.toShortString();
			case FETCH -> "采集 " + what + "：捡地上的";
		};
	}
}
