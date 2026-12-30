package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

import static com.vale.helperbot.test.SceneKit.*;

/** Something is after it: does it live, and get done what it was at. And what the fighting goes by, held against the game (see {@link FightExam}). */
final class FightScenes {
	private FightScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("X1", "挖圆石时被两只尸壳打（打完接着挖，不来回抢控制权）", 6 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 2; i++) {
						// (Not as nature spawns them, Arena#spawn: now and then one brings an archer on a camel, Husk#finalizeSpawn.)
						net.minecraft.world.entity.monster.zombie.Husk husk = EntityType.HUSK.spawn(a.level, a.at(6 + i, Arena.SURFACE, 3), net.minecraft.world.entity.EntitySpawnReason.SPAWNER);
						if (husk != null) {
							husk.setTarget(bot);
						}
					}
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COBBLESTONE, 16, Mode.NORMAL);
				}, Scenario.has(Items.COBBLESTONE, 16, c -> c.logCount("控制权") <= 100, "控制权换手超过 100 次（各层在来回抢）")),

				// Fights, at night on normal (see docs/tests/REGRESSION_TESTS.md 5c).
				new Scenario("FT1", "空手，去 40 格外，路要想好几秒，一只僵尸老是凑过来：不每打一下就从头想", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					BlockPos there = a.at(40, Arena.SURFACE, 0);
					return first(() -> foe(a, bot, EntityType.ZOMBIE, -6, Arena.SURFACE, 0), toCell((w, p, floor) -> {
						// (Some 80 cells looked at: a few seconds, whatever the machine.)
						for (long until = System.nanoTime() + 60_000_000; !a.level.getServer().isSameThread() && System.nanoTime() < until; ) {
							Thread.onSpinWait();
						}
						return p.equals(there);
					}, there, Mode.NORMAL));
				}, c -> c.logHas("重新规划：") ? Scenario.Outcome.fail("把想到一半的路扔掉了")
						: fought(x -> x.ended() && c.bot().getX() > c.arena().at(38, 0, 0).getX()).check(c)),

				new Scenario("FT2", "走到一半被推进旁边 2 格深的沟里：爬上来接着走原来的路，不从头找", MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(5, 39, 3, 25, 40, 4, Blocks.AIR);
					a.set(21, 39, 3, Blocks.STONE);
					return toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL);
				}, c -> {
					Arena a = c.arena();
					if (!c.logHas("（场景）推") && c.bot().getX() > a.at(15, 0, 0).getX()) {
						c.bot().log("（场景）推了一把");
						c.bot().setPos(a.origin.getX() + 15.5, 39, a.origin.getZ() + 3.5);
					}
					return c.logCount("（全量，能到终点）") > 1 ? Scenario.Outcome.fail("从头找了路") : fought(x -> x.ended() && c.bot().getX() > a.at(39, 0, 0).getX()).check(c);
				}),

				new Scenario("FT3", "没装备，赶路 60 格，路边 3 只骷髅", 2 * MINUTE, (a, bot, me) -> trip(a, bot, 3), FightScenes::gotThere),

				new Scenario("FT3b", "同 FT3，1 只骷髅", 2 * MINUTE, (a, bot, me) -> trip(a, bot, 1), FightScenes::gotThere),

				new Scenario("FT4", "没装备，砍 6 块木头，旁边 3 只骷髅", 4 * MINUTE, (a, bot, me) -> chop(a, bot, me, 3), fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT4b", "同 FT4，1 只骷髅", 4 * MINUTE, (a, bot, me) -> chop(a, bot, me, 1), fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT5", "有石剑，砍 6 块木头，5 只僵尸围过来", 4 * MINUTE, (a, bot, me) -> {
					give(bot, Items.STONE_SWORD, 1);
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 0);
					return first(() -> {
						for (int i = 0; i < 5; i++) {
							foe(a, bot, EntityType.ZOMBIE, (int) Math.round(12 * Math.cos(i * 1.257)), Arena.SURFACE, (int) Math.round(12 * Math.sin(i * 1.257)));
						}
					}, task);
				}, fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT6", "过一座 30 格长、一格宽的石桥，底下 20 格深，两边台子上各一只骷髅在射：不掉下去", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(5, 20, -20, 35, 40, 20, Blocks.AIR);
					a.fill(5, 40, 0, 35, 40, 0, Blocks.STONE);
					return first(() -> {
						stuck(perched(a, bot, 15, 9));
						stuck(perched(a, bot, 25, -9));
					}, toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
				}, c -> offTheEdge(c, 39, x -> x.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX())),

				new Scenario("FT7", "站在 20 格高、一格宽的柱子顶上挖够得着的 6 块圆石，两边柱子上各一只骷髅在射：不掉下去", 3 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(-20, 20, -20, 20, 40, 20, Blocks.AIR);
					a.fill(0, 20, 0, 0, 40, 0, Blocks.BEDROCK);
					a.fill(2, 41, -1, 2, 42, 1, Blocks.COBBLESTONE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.WOODEN_PICKAXE, 1);
					return first(() -> {
						stuck(perched(a, bot, 0, 9));
						stuck(perched(a, bot, 0, -9));
					}, new com.vale.helperbot.bot.BotTask() {
						private int dug;

						@Override
						public Status tick(BotPlayer b) {
							BlockPos next = a.at(2, 41 + dug / 3, dug % 3 - 1);
							if (a.level.getBlockState(next).isAir()) {
								return ++dug == 6 ? Status.DONE : Status.RUNNING;
							}
							b.movement().hands().mineTarget(next, Blocks.COBBLESTONE, com.vale.helperbot.bot.Hands.AUTO_TOOL);
							return Status.RUNNING;
						}

						@Override
						public void onEnd(BotPlayer b, Status status) {
						}

						@Override
						public String describe() {
							return "在柱子上挖";
						}
					});
				}, c -> offTheEdge(c, 40.9, Scenario.Context::ended)),

				new Scenario("FT8", "3 格宽的路 30 格长，一边是岩浆，一边是 20 格深的悬崖，前面 2 只骷髅在射：不掉下去、不进岩浆", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(5, 20, -20, 35, 40, -2, Blocks.AIR);
					a.fill(5, 39, 2, 35, 40, 6, Blocks.LAVA);
					return first(() -> {
						foe(a, bot, EntityType.SKELETON, 28, Arena.SURFACE, 0);
						stuck(perched(a, bot, 20, -10));
					}, toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
				}, c -> c.bot().movement().inLava() ? Scenario.Outcome.fail("进了岩浆") : offTheEdge(c, 39, x -> x.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX())),

				new Scenario("FT9", "1×2 的窄道中间，空手挖 4 块嵌在墙里的木头，一头来 2 只骷髅，一头来 2 只僵尸", 4 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(-20, 38, -4, 20, 45, 4, Blocks.BEDROCK);
					a.fill(-18, 41, 0, 18, 42, 0, Blocks.AIR);
					a.fill(-1, 42, 1, 2, 42, 1, Blocks.OAK_LOG);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return first(() -> {
						foe(a, bot, EntityType.SKELETON, -14, Arena.SURFACE, 0);
						foe(a, bot, EntityType.SKELETON, -12, Arena.SURFACE, 0);
						foe(a, bot, EntityType.ZOMBIE, 14, Arena.SURFACE, 0);
						foe(a, bot, EntityType.ZOMBIE, 12, Arena.SURFACE, 0);
					}, new AcquireTask(me, Items.OAK_LOG, 4, Mode.NORMAL));
				}, fought(c -> c.count(Items.OAK_LOG) >= 4)),

				new Scenario("FT10", "游过 40 格宽的湖，两边水里的柱子上各一只骷髅在射", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(3, 34, -25, 43, 40, 25, Blocks.WATER);
					return first(() -> {
						stuck(perched(a, bot, 16, 9));
						stuck(perched(a, bot, 30, -9));
					}, toCell(a.at(46, Arena.SURFACE, 0), Mode.NORMAL));
				}, fought(c -> c.ended() && c.bot().getX() > c.arena().at(45, 0, 0).getX())),

				new Scenario("FT11", "12 格深的水池底下割 6 根海带，8 格外一只拿三叉戟的溺尸", 4 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(-16, 28, -16, 16, 40, 16, Blocks.WATER);
					for (int i = 0; i < 6; i++) {
						a.set(3 + i % 3 * 2, 28, i / 3 * 3 - 1, Blocks.KELP);
					}
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.BREAD, 16);
					return first(() -> foe(a, bot, EntityType.DROWNED, 11, 30, 2).setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.TRIDENT)),
							new AcquireTask(me, Items.KELP, 6, Mode.NORMAL));
				}, fought(c -> c.count(Items.KELP) >= 6)),

				new Scenario("FT12", "没装备，赶路 60 格，路边一只女巫、一只烈焰人、一只掠夺者", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					return first(() -> {
						foe(a, bot, EntityType.WITCH, 20, Arena.SURFACE, 7);
						foe(a, bot, EntityType.BLAZE, 32, Arena.SURFACE, -7);
						foe(a, bot, EntityType.PILLAGER, 44, Arena.SURFACE, 7);
					}, toCell(a.at(60, Arena.SURFACE, 0), Mode.NORMAL));
				}, FightScenes::gotThere),

				new Scenario("FT13", "空手砍 6 块木头，一只僵尸来打它，旁边站着没理它的末影人和僵尸猪灵：不惹它们", 4 * MINUTE, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 0);
					return first(() -> {
						foe(a, bot, EntityType.ZOMBIE, 9, Arena.SURFACE, 3);
						for (int i = 0; i < 4; i++) {
							net.minecraft.world.entity.Mob m = foe(a, bot, i < 2 ? EntityType.ENDERMAN : EntityType.ZOMBIFIED_PIGLIN, 3 + i, Arena.SURFACE, i % 2 * 4 - 2);
							m.setTarget(null);
							FT13_LEFT_ALONE.add(m);
						}
					}, task);
				}, c -> {
					for (net.minecraft.world.entity.Mob m : FT13_LEFT_ALONE) {
						if (m.getTarget() == c.bot() || m.getLastHurtByMob() == c.bot()) {
							return Scenario.Outcome.fail("惹了 " + m.getType().getDescription().getString());
						}
					}
					return fought(x -> x.count(Items.OAK_LOG) >= 6).check(c);
				}),

				new Scenario("FT14", "有石剑和铁镐，挖 24 块圆石，一只骷髅站在 5 格高的柱子上射，一只在 6 格宽的沟对面射，都不动；有 64 块圆石", 4 * MINUTE,
						(a, bot, me) -> outOfReach(a, bot, me, 64), fought(c -> c.ended() && c.bot().lastTaskStatus() == com.vale.helperbot.bot.BotTask.Status.DONE)),

				new Scenario("FT14b", "同 FT14，没有方块", 4 * MINUTE, (a, bot, me) -> outOfReach(a, bot, me, 0),
						fought(c -> c.count(Items.COBBLESTONE) >= 24)).measuredOnly(),

				new Scenario("FT15", "有铁镐、没有方块，挖 16 块圆石，6 格宽的沟对面一只过不来的僵尸一直盯着它：照常挖，不为它白站着", MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(4, 0, -20, 9, 40, 20, Blocks.AIR);
					a.fill(-6, 41, -6, 3, 44, 6, Blocks.STONE); // (it digs from the top of this, in sight)
					teleport(bot, a, 3, 45, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					return first(() -> foe(a, bot, EntityType.ZOMBIE, 11, Arena.SURFACE, 0), new AcquireTask(me, Items.COBBLESTONE, 16, Mode.NORMAL));
				}, fought(c -> c.count(Items.COBBLESTONE) >= 16)),

				new Scenario("FT16", "空手过一条一格宽、30 格长的窄道，一只僵尸迎面堵在里面：不一直退着躲，打死它过去", 2 * MINUTE, (a, bot, me) -> {
					fight(a);
					a.fill(3, 38, -4, 40, 45, 4, Blocks.BEDROCK);
					a.fill(3, 41, 0, 40, 42, 0, Blocks.AIR);
					return first(() -> foe(a, bot, EntityType.ZOMBIE, 20, Arena.SURFACE, 0), toCell(a.at(38, Arena.SURFACE, 0), Mode.NORMAL));
				}, fought(c -> c.ended() && c.bot().getX() > c.arena().at(37, 0, 0).getX())),

				new Scenario("FT17", "拿石剑去 40 格外，路 5 格宽、两边是墙，半路 3 只僵尸并排迎面过来，绕不开：不一直往后退，打掉它们过去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(-20, 41, 3, 45, 45, 3, Blocks.BEDROCK);
					a.fill(-20, 41, -3, 45, 45, -3, Blocks.BEDROCK);
					return abreast(a, bot, 3);
				}, c -> c.bot().getX() < c.arena().at(-3, 0, 0).getX() ? Scenario.Outcome.fail("一直往后退，退过了起点")
						: fought(x -> x.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX()).check(c)),

				new Scenario("FT17b", "同 FT17，没有墙，5 只：绕得过去", MINUTE, (a, bot, me) -> abreast(a, bot, 5), fought(c -> c.ended() && c.bot().getX() > c.arena().at(39, 0, 0).getX())),

				new Scenario("FT18", "同 FT4，满地是石楼梯：站在楼梯上也躲得了", 4 * MINUTE, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 3);
					a.fill(-8, 40, -8, 12, 40, 8, Blocks.STONE_STAIRS);
					return task;
				}, fought(c -> c.count(Items.OAK_LOG) >= 6)),

				new Scenario("FT19", "同 FT4，地面坑坑洼洼，每格随机高 0 或 1：掉在四面高一格的坑里也会跳出来躲", 4 * MINUTE, (a, bot, me) -> {
					com.vale.helperbot.bot.BotTask task = chop(a, bot, me, 3);
					java.util.Random random = new java.util.Random(5);
					for (int x = -12; x <= 16; x++) {
						for (int z = -12; z <= 12; z++) {
							if ((x != 0 || z != 0) && (x != 4 || Math.abs(z) > 4 || z == 0) && random.nextBoolean()) {
								a.set(x, Arena.SURFACE, z, Blocks.STONE);
							}
						}
					}
					return task;
				}, fought(c -> c.count(Items.OAK_LOG) >= 6)),

				// What the fighting goes by, against the game itself (see FightExam).
				new Scenario("TH1", "从四面射来 1000 支箭，靶子走走停停：每支刚看见就说会不会中、哪一刻中，跟真的对，对上 99% 以上", 10 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, -45, Arena.SURFACE, 0); // (out of it)
					return FightExam.arrows(a, 1000);
				},
						c -> FightExam.said == null ? null : FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("TH2", "僵尸、尸壳、蜘蛛、溺尸、剑骷髅从 12 格外走过来打它：走多快、隔多远打得到，跟从游戏里读的对得上", 4 * MINUTE, (a, bot, me) -> {
					fight(a);
					teleport(bot, a, -45, Arena.SURFACE, 0); // (out of it)
					return FightExam.closing(a, me, List.of(EntityType.ZOMBIE, EntityType.HUSK, EntityType.SPIDER, EntityType.DROWNED, EntityType.WITHER_SKELETON));
				}, c -> FightExam.said == null ? null : FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("TH4", "箭和三叉戟在水里、药水、烈焰弹、恶魂火球：后面 20 刻各飞到哪，算的跟真的差不到 0.05 格", MINUTE, (a, bot, me) -> {
					a.fill(-20, 28, -20, 20, 40, 20, Blocks.WATER);
					teleport(bot, a, -40, Arena.SURFACE, 0);
					return FightExam.flights(a);
				}, c -> FightExam.said == null ? null : FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said)),

				new Scenario("TH3", "打架时看脚下的地：60 块乱七八糟的地（坑、台阶、半砖、栅栏、岩浆、仙人掌、火……），每三块有一块满地楼梯，照它说的能站的地方试 24000 步，走成的一步都不悬空、不挤进方块、不碰伤人的", MINUTE, (a, bot, me) -> {
					FightExam.ground(a, bot, 60);
					return null;
				}, c -> FightExam.right ? Scenario.Outcome.pass(FightExam.said) : Scenario.Outcome.fail(FightExam.said))
		);
	}

	/** Night, so nothing burns, and the difficulty most play at; put back after the scene (see ScenarioRunner). */
	private static void fight(Arena a) {
		a.level.setDayTime(18_000);
		a.level.getServer().setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
		FT_LOWEST[0] = Float.MAX_VALUE;
		FT13_LEFT_ALONE.clear();
	}

	/** One after the bot, grown up, with what its kind fights with and nothing else on it. */
	private static net.minecraft.world.entity.Mob foe(Arena a, BotPlayer bot, EntityType<? extends net.minecraft.world.entity.Mob> type, int x, int y, int z) {
		net.minecraft.world.entity.Mob m = type.spawn(a.level, a.at(x, y, z), net.minecraft.world.entity.EntitySpawnReason.SPAWNER);
		m.setBaby(false);
		for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
			if (slot != net.minecraft.world.entity.EquipmentSlot.MAINHAND || type == EntityType.ZOMBIE) {
				m.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		m.setTarget(bot);
		return m;
	}

	/** It stays where it is, whatever hits it. */
	private static void stuck(net.minecraft.world.entity.Mob m) {
		m.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
		m.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
	}

	/** A skeleton on a pillar of its own as high as the ground around, wherever that's gone. */
	private static net.minecraft.world.entity.Mob perched(Arena a, BotPlayer bot, int x, int z) {
		a.fill(x, 20, z, x, Arena.SURFACE - 1, z, Blocks.BEDROCK);
		return foe(a, bot, EntityType.SKELETON, x, Arena.SURFACE, z);
	}

	/** FT3: 60 blocks over open ground, that many skeletons by the way. */
	private static com.vale.helperbot.bot.BotTask trip(Arena a, BotPlayer bot, int skeletons) {
		fight(a);
		return first(() -> {
			for (int i = 0; i < skeletons; i++) {
				foe(a, bot, EntityType.SKELETON, 20 + 10 * i, Arena.SURFACE, i % 2 == 0 ? 7 : -7);
			}
		}, toCell(a.at(60, Arena.SURFACE, 0), Mode.NORMAL));
	}

	private static Scenario.Outcome gotThere(Scenario.Context c) {
		return fought(x -> x.ended() && c.bot().getX() > c.arena().at(59, 0, 0).getX()).check(c);
	}

	/** FT4, FT5: two trees close by, six logs to be had with its bare hands, that many skeletons ten blocks off. */
	private static com.vale.helperbot.bot.BotTask chop(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, int skeletons) {
		fight(a);
		a.tree(4, -3, 4);
		a.tree(4, 4, 4);
		com.vale.helperbot.bot.BotTask task = new AcquireTask(me, Items.OAK_LOG, 6, Mode.NORMAL);
		return first(() -> {
			for (int i = 0; i < skeletons; i++) {
				foe(a, bot, EntityType.SKELETON, i == 0 ? -7 : 12, Arena.SURFACE, (i - 1) * 7);
			}
		}, task);
	}

	/** FT17, FT17b: 40 blocks to go, zombies side by side coming from the front, met on the way. */
	private static com.vale.helperbot.bot.BotTask abreast(Arena a, BotPlayer bot, int zombies) {
		fight(a);
		give(bot, Items.STONE_SWORD, 1);
		return first(() -> {
			for (int i = 0; i < zombies; i++) {
				foe(a, bot, EntityType.ZOMBIE, 28, Arena.SURFACE, 2 * i - zombies + 1);
			}
		}, toCell(a.at(40, Arena.SURFACE, 0), Mode.NORMAL));
	}

	/** FT14: two skeletons that stay put and shoot, one up a pillar, one over a ravine. */
	private static com.vale.helperbot.bot.BotTask outOfReach(Arena a, BotPlayer bot, net.minecraft.server.level.ServerPlayer me, int blocks) {
		fight(a);
		a.fill(4, 25, -20, 9, 40, 20, Blocks.AIR);
		a.fill(-7, 41, 3, -7, 45, 3, Blocks.BEDROCK);
		give(bot, Items.STONE_SWORD, 1);
		give(bot, Items.IRON_PICKAXE, 1);
		if (blocks > 0) {
			give(bot, Items.COBBLESTONE, blocks);
		}
		return first(() -> {
			stuck(foe(a, bot, EntityType.SKELETON, -7, 46, 3));
			stuck(foe(a, bot, EntityType.SKELETON, 10, Arena.SURFACE, 0));
		}, new AcquireTask(me, Items.COBBLESTONE, 24, Mode.NORMAL));
	}

	/** The least health the bot has had in the FT scene under way. */
	private static final float[] FT_LOWEST = {Float.MAX_VALUE};
	/** FT13: those that mind their own business. */
	private static final List<net.minecraft.world.entity.Mob> FT13_LEFT_ALONE = new java.util.ArrayList<>();

	/** The FT scenes: alive, and {@code done}. Says how it went: the health, how often it made up a way, how often it threw one away. */
	private static Scenario.Check fought(java.util.function.Predicate<Scenario.Context> done) {
		return c -> {
			FT_LOWEST[0] = Math.min(FT_LOWEST[0], c.bot().getHealth());
			String how = String.format(java.util.Locale.ROOT, "剩 %.1f 血（最低 %.1f），规划出路 %d 次，扔掉重想 %d 次", c.bot().getHealth(), FT_LOWEST[0], c.logCount("规划出 "), c.logCount("重新规划："));
			return done.test(c) ? Scenario.Outcome.pass(how) : c.ended() ? Scenario.Outcome.fail("没做成就结束了，" + how) : null;
		};
	}

	/** {@link #fought}, and never under that height. */
	private static Scenario.Outcome offTheEdge(Scenario.Context c, double height, java.util.function.Predicate<Scenario.Context> done) {
		return c.bot().getY() < height ? Scenario.Outcome.fail("掉下去了") : fought(done).check(c);
	}
}
