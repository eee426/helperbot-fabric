package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.util.Set;

/**
 * What scenes of more than one kind build and check with (the table in docs/tests/SCENES.md says which is for what). What only one kind uses is
 * in that kind's own file, and comes here when a second one needs it.
 */
final class SceneKit {
	private SceneKit() {
	}

	static final int MINUTE = 20 * 60;

	/**
	 * A stone cliff 20 high (x 10..20, top at y=60) with a spring in its face: one source block in a
	 * notch at y=58 pours out and down the face as a single sheet, one block thick, into a puddle.
	 */
	static void cliffWithWaterfall(Arena a) {
		a.fill(10, 41, -6, 20, 60, 6, Blocks.STONE);
		a.set(10, 58, 0, Blocks.WATER);
	}

	/** Has its head been under water in this scene (see the scenes that check on it)? */
	static final boolean[] WET = new boolean[1];

	/** MT, RC: from now on takes down each step done, and those of {@code which} that took a tick or more off their plan, whole or any of what's in them. */
	static void timeSteps(Arena a, java.util.function.Predicate<com.vale.helperbot.path.PathStep> which) {
		timeDoings(a, which, d -> true);
		var each = com.vale.helperbot.bot.StepInHand.stepTap;
		com.vale.helperbot.bot.StepInHand.stepTap = (step, planned, took, parts) -> {
			each.done(step, planned, took, parts);
			if (which.test(step) && Math.abs(took - planned) >= 1) {
				MT1_OFF.append(String.format(java.util.Locale.ROOT, "；%s 到 %d, %d 计划 %.1f 实际 %d", MT1_KINDS.get(MT1_KINDS.size() - 1),
						step.to().getX() - a.origin.getX(), step.to().getY(), planned, took));
			}
		};
	}

	/** The same of {@code what} is in them alone. */
	static void timeDoings(Arena a, java.util.function.Predicate<com.vale.helperbot.path.PathStep> which,
								   java.util.function.Predicate<com.vale.helperbot.path.Doing> what) {
		MT1_KINDS.clear();
		MT1_OFF.setLength(0);
		com.vale.helperbot.bot.StepInHand.stepTap = (step, planned, took, parts) -> {
			MT1_KINDS.add(step.name() + (step.digs() ? " 挖" + step.toBreak().size() : "") + (step.lays() ? " 放" : ""));
			var doings = step.doings();
			for (int i = 0; which.test(step) && i < parts.length; i++) {
				var d = doings.get(i);
				if (what.test(d) && Math.abs(parts[i] - d.ticks()) >= 1) {
					MT1_OFF.append(String.format(java.util.Locale.ROOT, "；%s 到 %d, %d 里第 %d 件 %s 计划 %.1f 实际 %d", MT1_KINDS.get(MT1_KINDS.size() - 1),
							step.to().getX() - a.origin.getX(), step.to().getY(), i + 1, d.kind(), d.ticks(), parts[i]));
				}
			}
		};
	}

	static ItemStack efficient(Arena a, Item tool, int level) {
		ItemStack stack = new ItemStack(tool);
		if (level > 0) {
			stack.enchant(a.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
					.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY), level);
		}
		return stack;
	}

	/** The kernel's own search from the bot to one cell, in a window of its own, on this thread to the end. */
	static LocalPathfinder.Result searchFor(Scenario.Context c, BlockPos target, LocalPathfinder.Limits limits) {
		return searched(c, target, limits).result();
	}

	static com.vale.helperbot.path.LocalPathfinder searched(Scenario.Context c, BlockPos target, LocalPathfinder.Limits limits) {
		return searched(c, target, (w, p, floor) -> p.equals(target), false, limits, c.bot().movement().headUnderwater());
	}

	/** The kernel's own search from the bot, gone through on this thread to the end. */
	static com.vale.helperbot.path.LocalPathfinder searched(Scenario.Context c, BlockPos target, com.vale.helperbot.path.PathGoal goal, boolean horizontalOnly,
			LocalPathfinder.Limits limits, boolean underwater) {
		BotPlayer bot = c.bot();
		var world = com.vale.helperbot.path.Snapshot.around(c.arena().level, bot.blockPosition(), limits, underwater);
		var air = com.vale.helperbot.path.Air.profile(bot, true, 0, com.vale.helperbot.path.Air.sprintBlocks(bot));
		var search = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, Mode.spareHealth(bot.getHealth()), bot.blockPosition(), bot.getY(),
				goal, target, horizontalOnly, limits, com.vale.helperbot.path.Avoided.NONE, air, LocalPathfinder.NO_ROUTE, false, null, false);
		while (!search.step(1_000_000_000L)) {
			// on this thread, to the end
		}
		return search;
	}

	/** Has the scene done to the bot what it was to yet: 0 before, 1 after (WB1: -1 before, then the plans logged by that time). */
	static final int[] POKED = {-1};
	/** MT1: the kinds of step done, and those that weren't as planned. */
	static final java.util.List<String> MT1_KINDS = new java.util.ArrayList<>();
	static final StringBuilder MT1_OFF = new StringBuilder();
	/** RG3: the water it put on the bot's head last tick, taken away the next. */
	static final BlockPos[] RG3_WATER = {null};

	/** Go to that very cell, by the movement alone. */
	static com.vale.helperbot.bot.BotTask toCell(BlockPos cell, Mode mode) {
		return toCell((w, p, floor) -> p.equals(cell), cell, mode);
	}

	static com.vale.helperbot.bot.BotTask toCell(com.vale.helperbot.path.PathGoal goal, BlockPos cell, Mode mode) {
		return new com.vale.helperbot.bot.BotTask() {
			private boolean sent;

			@Override
			public Status tick(BotPlayer b) {
				if (!sent) {
					sent = true;
					b.movement().goTo(goal, cell, mode);
				}
				var status = b.movement().status();
				if (status == com.vale.helperbot.bot.MovementController.Status.FAILED) {
					b.log("（场景）移动失败：" + b.movement().failReason());
					return Status.FAILED;
				}
				return status == com.vale.helperbot.bot.MovementController.Status.ARRIVED ? Status.DONE : Status.RUNNING;
			}

			@Override
			public void onEnd(BotPlayer b, Status status) {
			}

			@Override
			public String describe() {
				return "去 " + cell.toShortString();
			}
		};
	}

	/** That, then {@code then} (null: standing about), for what mustn't happen before the scene has settled (falling into lava, say). */
	static com.vale.helperbot.bot.BotTask first(Runnable what, com.vale.helperbot.bot.BotTask then) {
		return new com.vale.helperbot.bot.BotTask() {
			private boolean done;

			@Override
			public Status tick(BotPlayer b) {
				if (!done) {
					done = true;
					what.run();
					return Status.RUNNING;
				}
				return then == null ? Status.RUNNING : then.tick(b);
			}

			@Override
			public void onEnd(BotPlayer b, Status status) {
				if (then != null) {
					then.onEnd(b, status);
				}
			}

			@Override
			public String describe() {
				return then == null ? "站着" : then.describe();
			}

			@Override
			public boolean wantsPickup(ItemStack stack) {
				return then != null && then.wantsPickup(stack);
			}
		};
	}

	/** It sets off for a place that may have what it wants (what the steps log then). */
	static final java.util.regex.Pattern GOES_TO_LOOK = java.util.regex.Pattern.compile("去 -?\\d+, -?\\d+ 找");

	/** Each time it digs one of these on its way, water on its head, gone the next tick: as if the plan had missed water coming in. */
	static void waterOnItsHead(Scenario.Context c, java.util.function.Predicate<BlockPos> digs) {
		var level = c.arena().level;
		if (RG3_WATER[0] != null) {
			level.setBlockAndUpdate(RG3_WATER[0], Blocks.AIR.defaultBlockState());
			RG3_WATER[0] = null;
		}
		BlockPos digging = c.bot().movement().hands().breaking(), head = c.bot().blockPosition().above();
		if (digging != null && digs.test(digging) && level.getBlockState(head).isAir()) {
			level.setBlockAndUpdate(head, Blocks.WATER.defaultBlockState());
			RG3_WATER[0] = head;
		}
	}

	/** Off to {@code far} and nothing else; ends when the movement arrives or fails (and logs why). */
	static com.vale.helperbot.bot.BotTask farTrip(BlockPos far, Mode mode) {
		return trip("去远处", b -> b.movement().goTo(com.vale.helperbot.knowledge.Habitat.arrived(far, com.vale.helperbot.knowledge.Habitat.Layer.ANY),
				far, mode, true));
	}

	/** The same, to where any one of {@code blocks} can be mined from, all of them asked for at once; the nearest goes first, as the target. */
	static com.vale.helperbot.bot.BotTask tripToMine(BlockPos... blocks) {
		return trip("去挖这几个里的一个", b -> b.movement().goTo(anyToMine(b, blocks), blocks[0], Mode.NORMAL));
	}

	/** Where any of {@code blocks} can be mined from, with the quickest tool it has: what gathering asks for one (see GatherTask#goNear). */
	static com.vale.helperbot.path.PathGoal anyToMine(BotPlayer bot, BlockPos... blocks) {
		var level = bot.level();
		return com.vale.helperbot.path.PathGoal.anyOf(java.util.Arrays.stream(blocks).map(b -> com.vale.helperbot.path.MineSpot.reachGoal(b, com.vale.helperbot.path.MineSpot.reach(bot),
				com.vale.helperbot.path.MineSpot.standing(bot).eyeHeight(), com.vale.helperbot.path.MineSpot.exposed(level, b),
				!com.vale.helperbot.guard.Guard.ofTheSea(level.getBlockState(b)),
				com.vale.helperbot.path.BreakTimes.ticks(bot.getInventory(), level, b, level.getBlockState(b)))).toList());
	}

	private static com.vale.helperbot.bot.BotTask trip(String what, java.util.function.Consumer<BotPlayer> setOff) {
		return new com.vale.helperbot.bot.BotTask() {
			private boolean sent;

			@Override
			public Status tick(BotPlayer b) {
				if (!sent) {
					sent = true;
					setOff.accept(b);
				}
				var status = b.movement().status();
				if (status == com.vale.helperbot.bot.MovementController.Status.FAILED) {
					b.log("（场景）移动失败：" + b.movement().failReason());
					return Status.FAILED;
				}
				return status == com.vale.helperbot.bot.MovementController.Status.ARRIVED ? Status.DONE : Status.RUNNING;
			}

			@Override
			public void onEnd(BotPlayer b, Status status) {
			}

			@Override
			public String describe() {
				return what;
			}
		};
	}

	/** Protects the chunk holding arena cell (x, z), if it isn't already. */
	static void protect(Arena a, int x, int z) {
		com.vale.helperbot.guard.ProtectionZones.protect(a.level, new net.minecraft.world.level.ChunkPos(a.at(x, 0, z)));
	}

	/** Highest the bot got during a scene (V1, V2). */
	static final int[] MAX_Y = {Integer.MIN_VALUE};

	/** Result of the plan-only scene: [0] failure reason or null, [1] description. */
	static final String[] PLAN_RESULT = new String[2];

	static void hungry(BotPlayer bot, float health, int food) {
		bot.setHealth(health);
		bot.getFoodData().setFoodLevel(food);
		bot.getFoodData().setSaturation(0);
	}

	static void give(BotPlayer bot, Item item, int count) {
		bot.getInventory().add(new ItemStack(item, count));
	}

	/** WB5's copy of the save, this much lower than it was there (see the scene). */
	static final int WB5_DY = Arena.SURFACE - 63;

	static void teleport(BotPlayer bot, Arena a, int x, int y, int z) {
		bot.teleportTo(a.level, a.origin.getX() + x + 0.5, y, a.origin.getZ() + z + 0.5, Set.of(), 0, 0, true);
	}

	/** A pile of it lying in that cell, still. */
	static void drop(Arena a, net.minecraft.world.item.Item item, int count, int x, int y, int z) {
		a.level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() + x + 0.5, y + 0.05, a.origin.getZ() + z + 0.5,
				new net.minecraft.world.item.ItemStack(item, count), 0, 0, 0));
	}
}
