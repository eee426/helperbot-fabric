package com.vale.helperbot.task;

import com.vale.helperbot.game.Sections;
import com.vale.helperbot.game.Terrain;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.MovementController;
import com.vale.helperbot.guard.Placement;
import com.vale.helperbot.knowledge.Habitat;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.path.PathGoal;
import com.vale.helperbot.trace.Trace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * The bot's own crafting table or furnace: put down next to it from its inventory, used, then
 * broken and picked back up, leaving nothing behind. It never uses stations other players placed.
 */
final class Station {
	private Item item;
	private Block block;
	private BlockPos pos;
	/**
	 * Going after what it broke, as after any item on the ground (see DropFetch): the way planned to
	 * it, followed as it rolls. It used to shuffle about its own cell towards it and leave it after
	 * two seconds: what popped a block and a half off was out of reach of every shuffle (U2, 4 runs in 6).
	 */
	private DropFetch fetch;
	private String failure = "";
	/** The order's record of what can't be got to (see OutOfReach). */
	private final OutOfReach unreachable;
	private final WhichOne which;

	Station(Item item, Block block, OutOfReach unreachable) {
		this.item = item;
		this.block = block;
		this.unreachable = unreachable;
		this.which = new WhichOne(unreachable);
	}

	BlockPos pos() {
		return pos;
	}

	/** What's down there turned into something else (a log stripped, powder gone to concrete): pick that up instead. */
	void became(Item item, Block block) {
		this.item = item;
		this.block = block;
	}

	String failure() {
		return failure;
	}

	/** What it's walking towards, to find room for the station (null: not walking). */
	private BlockPos heading;
	/** {@link #heading} is only where land may be (see lookForLand). */
	private boolean seeking;
	/** From the water: the search for which place with room it gets to soonest (see setOff); null: that's known, or any will do. */
	private WhichOne.WayTo<WhichOne.Source<BlockPos>> soonest;
	/** Set once it has to go looking for land. */
	private Explorer land;
	private int walks;

	/**
	 * One tick of putting it down: next to the bot if there's room; if not (in the water, walled in,
	 * in a protected chunk), walk to wherever there is, like a player would, then try there. The
	 * search says where: any spot with room will do, and it takes the one it gets to soonest (see {@link #setOff}),
	 * so a cave shut in under the sea bed loses to the shore by what it costs. One spot picked off the map
	 * first, it would go for one like that a breath at a time, for ever. If the search can't see that far, the nearest dry
	 * ground in what's loaded says which way; with none, wherever the biomes aren't water.
	 */
	BotTask.Status placeTick(BotPlayer bot) {
		if (bot.getInventory().findSlotMatchingItem(new ItemStack(item)) < 0) {
			failure = "背包里没有" + item.getName().getString();
			return BotTask.Status.FAILED;
		}
		if (land != null) {
			land.tick();
		}
		if (heading == null) {
			if (bot.movement().recentre()) {
				return BotTask.Status.RUNNING; // (see MovementController#recentre)
			}
			return place(bot) ? BotTask.Status.DONE : setOff(bot);
		}
		if (soonest != null) {
			if (bot.movement().findingWay()) {
				return BotTask.Status.RUNNING;
			}
			WhichOne.Source<BlockPos> reached = soonest.reached(s -> true);
			Trace.event(bot, "station.soonest.end", "end", bot.movement().wayEnd(), "chosen", reached == null ? null : reached.one());
			if (reached != null) {
				heading = reached.one();
				soonest.settle(reached);
				soonest = null;
			}
		}
		MovementController.Status status = bot.movement().status();
		if (status == MovementController.Status.ARRIVED) {
			arrived();
		} else if ((status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) && Stuck.here(bot)) {
			failure = Stuck.say(bot.movement().failReason());
			return BotTask.Status.FAILED;
		} else if (status == MovementController.Status.FAILED || status == MovementController.Status.IDLE) {
			if (soonest != null) {
				bot.log("这 " + which.noWayTo(bot, soonest) + " 处能放" + item.getName().getString() + "的都到不了（" + bot.movement().failReason() + "）");
				walks = Budgets.Steps.MAX_WALKS; // not the same search again: the roof of something that stands in the sea, say (W83)
			} else {
				unreachable.tripFailed(bot, heading);
				bot.log("去不了那里（" + bot.movement().failReason() + "），换一处");
			}
			arrived();
		}
		return BotTask.Status.RUNNING;
	}

	private void arrived() {
		if (seeking) {
			land.leavePlace();
		}
		heading = null; // try again from here next tick
		soonest = null;
		seeking = false;
	}

	/**
	 * Off to where there's room, whichever it gets to soonest. From the water, the nearest places there are, all given to one search, as
	 * for anything it goes for (see WhichOne#soonest). On land any cell will do, nothing said of where (see PathGoal#anywhere): it's a
	 * few steps off, and the nearest is only which way to look. Priced to that one, a spot with room a block off would be as far as the
	 * way to there (ST4, ST6, ST8, Z6). Out at sea that won't do: with nothing said of where, it would go out every way alike, down too, and
	 * run out of nodes before a shore 100 blocks off (W84).
	 */
	private BotTask.Status setOff(BotPlayer bot) {
		boolean swimming = bot.movement().isInWater();
		List<BlockPos> rooms = rooms(bot, swimming ? Budgets.Steps.SOONEST_OF : 1);
		// (Afloat, and the walks used up, or no way to any of the nearest, see placeTick: on to where there's land.)
		if (rooms.isEmpty() || swimming && walks >= Budgets.Steps.MAX_WALKS) {
			return lookForLand(bot);
		}
		String name = item.getName().getString();
		if (++walks > Budgets.Steps.MAX_WALKS) {
			failure = "附近找不到能放" + name + "的干地方";
			return BotTask.Status.FAILED;
		}
		heading = rooms.get(0);
		List<BlockPos> near = swimming ? rooms.stream().filter(bot.movement()::inSight).toList() : List.of();
		if (!near.isEmpty()) {
			bot.log("这里放不下" + name + "，附近 " + near.size() + " 处能放，去最快到的那处");
			Trace.event(bot, "station.soonest", "item", item, "targets", near);
			soonest = WhichOne.soonest(bot, near, Station::roomAt, q -> q, q -> 0, List.of(), 1, Mode.DEFAULT);
			return BotTask.Status.RUNNING;
		}
		bot.log("这里放不下" + name + "，去有地方的位置（大致朝 " + heading.toShortString() + "）");
		BlockPos here = bot.movement().feet();
		bot.movement().goTo(PathGoal.anywhere((w, p, floor) -> !p.equals(here) && roomBeside(w, p, floor)), heading, Mode.DEFAULT);
		return BotTask.Status.RUNNING;
	}

	/** No dry ground in anything loaded: off to where the biomes aren't water (see Explorer). */
	private BotTask.Status lookForLand(BotPlayer bot) {
		ServerLevel level = bot.level();
		if (land == null) {
			Map<Holder<Biome>, Double> dry = new HashMap<>();
			for (Holder<Biome> b : Terrain.possibleBiomes(level)) {
				if (!b.is(BiomeTags.IS_OCEAN) && !b.is(BiomeTags.IS_RIVER)) {
					dry.put(b, 1.0);
				}
			}
			land = new Explorer(level, bot.blockPosition(), dry, false, true, level.getServer().getPlayerList().getViewDistance() * 16,
					Mode.DEFAULT.speed());
		}
		if (!land.ready()) {
			return BotTask.Status.RUNNING;
		}
		BlockPos next = land.timeUp() ? null : land.next(level, bot.blockPosition(), null, 1);
		if (next == null) {
			failure = "方圆 " + Budgets.Explore.RADIUS + " 格内找不到能放" + item.getName().getString() + "的陆地";
			return BotTask.Status.FAILED;
		}
		bot.log("这里全是水，放不下" + item.getName().getString() + "，先往 " + next.toShortString() + " 找陆地");
		heading = next;
		seeking = true;
		walks = 0; // somewhere new: what's in sight from there gets its tries
		bot.movement().goTo(Habitat.arrived(next, Habitat.Layer.SURFACE), next, Mode.DEFAULT, true);
		return BotTask.Status.RUNNING;
	}

	/**
	 * Places with room in what's loaded, other than where it is, {@code max} of the nearest, by rings of chunks; none if it's all water. On top of the ground,
	 * and from the water also near the height of its top, wherever that is over the bot: in a cave the top of the ground is a long way up
	 * through the rock, and the ledge it can climb out on is by the water. Under a roof, near its own height alone: the top there is the bedrock.
	 */
	private List<BlockPos> rooms(BotPlayer bot, int max) {
		ServerLevel level = bot.level();
		BlockPos feet = bot.movement().feet();
		boolean ceiling = com.vale.helperbot.path.Worlds.hasCeiling(level), near = ceiling || bot.movement().isInWater();
		int height = feet.getY();
		while (BlockTable.water(level, feet.atY(height))) {
			height++;
		}
		Predicate<BlockPos> ok = q -> !q.equals(feet) && roomBeside(level, q) && !unreachable.covers(bot, q);
		List<BlockPos> found = new ArrayList<>();
		int cx = feet.getX() >> 4, cz = feet.getZ() >> 4;
		int last = level.getServer().getPlayerList().getViewDistance();
		for (int ring = 0; ring <= last; ring++) {
			boolean enough = found.size() >= max;
			for (int x = cx - ring; x <= cx + ring; x++) {
				for (int z = cz - ring; z <= cz + ring; z++) {
					LevelChunk chunk = Math.max(Math.abs(x - cx), Math.abs(z - cz)) == ring ? level.getChunkSource().getChunkNow(x, z) : null;
					if (chunk == null) {
						continue;
					}
					int[] heights = near ? heights(chunk, height) : new int[0];
					for (int i = 0; i < 16; i++) {
						for (int j = 0; j < 16; j++) {
							BlockPos top = new BlockPos(x * 16 + i, Terrain.columnTop(chunk, i, j, Terrain.Height.GROUND) + 1, z * 16 + j);
							if (!ceiling && ok.test(top)) {
								found.add(top);
							}
							for (int y : heights) {
								BlockPos q = top.atY(y);
								if ((ceiling || !q.equals(top)) && ok.test(q)) {
									found.add(q);
								}
							}
						}
					}
				}
			}
			if (enough) {
				break; // (one ring past the one that made enough: across its edge there may be nearer ones than at the far side of that)
			}
		}
		found.sort(Comparator.comparingDouble(feet::distSqr));
		return found.subList(0, Math.min(max, found.size()));
	}

	/**
	 * Up to {@link Budgets.Steps#DRY_GROUND_HEIGHT} over and under {@code y}, where there's anything in the chunk to stand on, by what its
	 * sections hold: most of a sea has nothing, and going through it cell by cell takes a third of a second.
	 */
	private static int[] heights(LevelChunk chunk, int y) {
		return IntStream.rangeClosed(y - Budgets.Steps.DRY_GROUND_HEIGHT, y + Budgets.Steps.DRY_GROUND_HEIGHT)
				.filter(h -> !chunk.isOutsideBuildHeight(h - 1) && Sections.mayHold(chunk, chunk.getSectionIndex(h - 1),
						state -> !BlockTable.empty(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO))).toArray();
	}

	/** That place alone, as one of several: where it is said too, for the search to go by (see PathGoal#measuredFrom). */
	private static PathGoal roomAt(BlockPos place) {
		return new PathGoal() {
			@Override
			public boolean test(BlockGetter world, BlockPos feet, double floor) {
				return feet.equals(place) && roomBeside(world, feet, floor);
			}

			@Override
			public Vec3 measuredFrom() {
				return Vec3.atBottomCenterOf(place);
			}
		};
	}

	/** A dry spot to stand, with room next to it for the station. Asked by searches too, of their copy of the world. */
	private static boolean roomBeside(BlockGetter level, BlockPos q) {
		return roomBeside(level, q, Double.NaN);
	}

	/**
	 * Standing here, at {@code floor} (see PathGoal#test), with a spot beside to put it on. Where it
	 * stands goes by the plan's height: a spot it stands on once it has laid a block is one. Where it
	 * puts it goes by the world: that block is really going there, it needs something under it now.
	 */
	private static boolean roomBeside(BlockGetter level, BlockPos q, double floor) {
		if (BlockTable.water(level, q) || com.vale.helperbot.path.Air.headUnder(level, q)
				|| Double.isNaN(PathGoal.floorAt(level, q, floor))) {
			return false;
		}
		for (Direction dir : Direction.Plane.HORIZONTAL) {
			BlockPos spot = q.relative(dir);
			if (Placement.allowed(level, spot, Placement.Kind.STATION) && Foothold.isSupport(level, spot.below())) {
				return true;
			}
		}
		return false;
	}

	/** Put it down next to the bot, right now. False with {@link #failure()} set if it can't. */
	boolean place(BotPlayer bot) {
		Inventory inv = bot.getInventory();
		int slot = inv.findSlotMatchingItem(new ItemStack(item));
		if (slot < 0) {
			failure = "背包里没有" + item.getName().getString();
			return false;
		}
		ServerLevel level = bot.level();
		BlockPos feet = bot.movement().feet();
		// Sand and powder fall: only onto something.
		boolean falls = block instanceof net.minecraft.world.level.block.FallingBlock;
		for (int dy = 0; dy <= 1; dy++) {
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos spot = feet.relative(d).above(dy);
				if (Placement.allowed(level, spot, Placement.Kind.STATION)
						&& ((dy == 1 && !falls) || Foothold.isSupport(level, spot.below()))
						&& tryPlace(bot, spot, slot)) {
					return true;
				}
			}
		}
		// Walled in on all sides (e.g. at the bottom of a 1x1 shaft): above our head is in reach. The
		// cell over the head, not two over the feet: standing on a path the head is in that one.
		BlockPos overhead = BlockPos.containing(bot.getX(), bot.getBoundingBox().maxY - 1e-4, bot.getZ()).above();
		if (!falls && Placement.allowed(level, overhead, Placement.Kind.STATION) && tryPlace(bot, overhead, slot)) {
			return true;
		}
		failure = "身边找不到能放" + item.getName().getString() + "的地方";
		return false;
	}

	private boolean tryPlace(BotPlayer bot, BlockPos spot, int slot) {
		Placement.Refusal refused = bot.movement().hands().place(spot, slot);
		if (refused == null && bot.level().getBlockState(spot).is(block)) {
			pos = spot;
			return true;
		}
		bot.log(spot.toShortString() + " 放不下" + item.getName().getString() + "："
				+ (refused != null ? refused.why : Placement.Refusal.NOT_PLACED.why));
		return false;
	}

	/**
	 * Break it and pick it up; call every tick. Returns DONE when it's back in the inventory (or
	 * had to be left behind, which is reported to the player).
	 */
	BotTask.Status retrieve(BotPlayer bot, net.minecraft.server.level.ServerPlayer requester) {
		if (pos == null) {
			return BotTask.Status.DONE;
		}
		ServerLevel level = bot.level();
		BlockState state = level.getBlockState(pos);
		if (state.is(block)) {
			// Some stations (furnace) only drop with the right tool: don't destroy it for nothing.
			if (!hasRightTool(bot, state)) {
				bot.say(requester, Component.literal("没有能挖回").append(state.getBlock().getName())
						.append("的工具，把它留在了 " + pos.toShortString() + "。"));
				pos = null;
				return BotTask.Status.DONE;
			}
			com.vale.helperbot.bot.Hands.MineResult result = bot.movement().hands().mineOwnBlock(pos, block);
			if (result == com.vale.helperbot.bot.Hands.MineResult.FAILED) {
				bot.say(requester, Component.literal("收不回").append(state.getBlock().getName())
						.append("，留在了 " + pos.toShortString() + "。"));
				pos = null;
				return BotTask.Status.DONE;
			}
			return BotTask.Status.RUNNING;
		}
		// Broken: go and pick up what it dropped (see #fetch).
		if (fetch == null) {
			List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3),
					e -> e.isAlive() && e.getItem().is(item));
			if (drops.isEmpty()) {
				pos = null;
				return BotTask.Status.DONE; // (picked up already)
			}
			fetch = new DropFetch(unreachable);
			fetch.start(bot, drops.get(0), Mode.DEFAULT);
		}
		if (fetch.tick(bot, Mode.DEFAULT) == DropFetch.Result.RUNNING) {
			return BotTask.Status.RUNNING;
		}
		fetch = null;
		pos = null;
		return BotTask.Status.DONE;
	}

	private static boolean hasRightTool(BotPlayer bot, BlockState state) {
		Inventory inv = bot.getInventory();
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			if (com.vale.helperbot.game.Digging.rightTool(inv.getItem(i), state)) {
				return true;
			}
		}
		return false;
	}
}
