package com.vale.helperbot.test;

import com.vale.helperbot.knowledge.CraftPlanner;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/** Getting items: what the planner makes of it, what it makes, uses and fills, where it looks for what isn't near. */
final class TaskScenes {
	private TaskScenes() {
	}

	/** PL2: the most cells one whole search looked at. */
	private static final int[] PL2_MOST = {0};
	private static final int[] FL2_MOST = {0};
	/** Where the bot was a tick ago, and how many ticks it has stood there (DF2). */
	private static final double[] DF2 = new double[2];

	static List<Scenario> all() {
		return List.of(
				// 2026-11-30 (S1s now and then out of time): a dirt block mined by the ravine rolled in, and the
				// bot went after it, digging down bare-handed, with dirt all round it on the surface.
				new Scenario("DF1", "要 4 块泥土，没工具（安全模式），站在一块石头台子上，草地在几格外：去捡的那块泥土落进台子上 21 格深的竖井，去捡它要徒手挖石头下去：不追下去，去挖草地", 150 * 20, (a, bot, me) -> {
					a.fill(-1, 37, -4, 7, 40, 4, Blocks.STONE); // a stone platform, the grass beyond it
					a.fill(3, 20, 0, 3, 40, 0, Blocks.AIR); // a shaft in it, 1 by 1, 21 deep
					a.set(3, 40, 0, Blocks.GLASS); // a lid for now, the dirt lying on it: taken away once the bot is after it
					DF1_LID[0] = a.at(3, 40, 0);
					var dirt = new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() + 3.5, 41.1, a.origin.getZ() + 0.5,
							new ItemStack(Items.DIRT), 0, 0, 0);
					a.level.addFreshEntity(dirt);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DIRT, 4, Mode.SAFE);
				}, c -> {
					if (DF1_LID[0] != null && c.logHas("去捡地上的")) {
						// It's after the dirt: now it falls down the shaft, as one rolling off the edge did.
						c.arena().level.setBlock(DF1_LID[0], Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_ALL);
						DF1_LID[0] = null;
					}
					BlockPos at = c.bot().blockPosition();
					if (at.getX() - c.arena().origin.getX() >= -1 && at.getY() <= 39) {
						return Scenario.Outcome.fail("追着井里的泥土往石头台子里挖，到了 " + at.toShortString());
					}
					return c.count(Items.DIRT) >= 4 ? Scenario.Outcome.pass("拿到 4 块，没往台子里挖")
							: c.ended() ? Scenario.Outcome.fail("任务结束了，只有 " + c.count(Items.DIRT) + " 块") : null;
				}),

				new Scenario("DF2", "要 1 个原木，附近没有树：6 格外地上一个，在冰上往外滑，滑十几格：边滑边追，不走到原来的地方站着等它停", MINUTE, (a, bot, me) -> {
					a.fill(3, 40, -2, 45, 40, 2, Blocks.PACKED_ICE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					DF2[0] = DF2[1] = 0;
					return new com.vale.helperbot.task.GatherTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, c -> {
					if (c.ticks() == 1) {
						c.arena().level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(c.arena().level, c.arena().origin.getX() + 6.5, Arena.SURFACE + 0.05,
								c.arena().origin.getZ() + 0.5, new ItemStack(Items.OAK_LOG), 0.6, 0, 0));
					}
					double x = c.bot().getX() - c.arena().origin.getX();
					DF2[1] = x > 3 && Math.abs(x - DF2[0]) < 0.01 ? DF2[1] + 1 : 0;
					DF2[0] = x;
					return c.count(Items.OAK_LOG) >= 1 ? Scenario.Outcome.pass("追上了，" + c.ticks() + " 刻") : DF2[1] > 20 ? Scenario.Outcome.fail("站着等了一秒多，在 " + (int) x + " 格处")
							: c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null;
				}),

				new Scenario("C35s", "安全模式：空背包做石镐", 10 * MINUTE, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.tree(5, -8, 6);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.STONE_PICKAXE, 1, Mode.SAFE);
				}, Scenario.has(Items.STONE_PICKAXE, 1)),

				new Scenario("C35", "空背包做石镐（木棍要用木板做）", 10 * MINUTE, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.tree(5, -8, 6);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.STONE_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.STONE_PICKAXE, 1, c -> !c.logHas("采集 Stick") && !c.logHas("采集 木棍"),
						"计划里出现了\"采集木棍\"（去挖树叶）")),

				new Scenario("C41", "空背包做石镐，第一次规划时间不够（像真实世界里开服后第一次看周围很慢）：超时不算想不出来，再想一次接着做，不开局就放弃（实测发现：三个世界里烤海带都在第 2 刻放弃）", 10 * MINUTE, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					give(bot, Items.BREAD, 16);
					com.vale.helperbot.knowledge.CraftPlanner.nextPlanLimitNanos = 1_000_000; // the first plan: 1 ms
					return new AcquireTask(me, Items.STONE_PICKAXE, 1, Mode.NORMAL);
				}, c -> {
					if (c.logHas("规划超时（物品链太复杂）")) {
						return Scenario.Outcome.fail("第一次规划超时就放弃了");
					}
					if (!c.logHas("规划超时（")) {
						return c.ended() ? Scenario.Outcome.fail("第一次规划没超时，这个场景没测到（" + c.bot().lastTaskStatus() + "）") : null;
					}
					return Scenario.has(Items.STONE_PICKAXE, 1).check(c);
				}),

				new Scenario("C36", "空背包规划钻石镐（只规划，看快不快、对不对）", 20, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.fill(3, 30, -3, 4, 31, -2, Blocks.IRON_ORE);
					a.fill(-3, 32, 3, -2, 33, 4, Blocks.COAL_ORE);
					a.fill(0, -40, 0, 1, -40, 1, Blocks.DIAMOND_ORE);
					give(bot, Items.BREAD, 16);
					CraftPlanner planner = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>());
					long start = System.nanoTime();
					CraftPlanner.Plan plan = planner.plan(Items.DIAMOND_PICKAXE, 1, CraftPlanner.counts(bot.getInventory()));
					long ms = (System.nanoTime() - start) / 1_000_000;
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: ms > 500 ? "太慢：" + ms + " 毫秒，" + planner.stats()
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Gather g && g.item() == Items.DIAMOND)
							? "计划里没有挖钻石"
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt)
							? "计划里要打怪（例如打僵尸掉铁锭，一个要打约 30 只）：" + plan.actions().stream()
									.filter(x -> x instanceof CraftPlanner.Hunt).toList() : null;
					PLAN_RESULT[1] = ms + " 毫秒，" + (plan.possible() ? plan.actions().size() : 0) + " 步";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C38", "空背包要 1 个红石粉：挖红石矿，不去等女巫（女巫只占怪物刷新的 1%）（只规划）", 20, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.fill(3, 30, -3, 4, 31, -2, Blocks.IRON_ORE);
					a.fill(-3, 32, 3, -2, 33, 4, Blocks.COAL_ORE);
					a.fill(-4, 20, 4, -3, 20, 5, Blocks.REDSTONE_ORE);
					give(bot, Items.BREAD, 16);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>())
							.plan(Items.REDSTONE, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt)
							? "计划里要打怪：" + plan.actions().stream().filter(x -> x instanceof CraftPlanner.Hunt).toList()
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Gather g && g.item() == Items.REDSTONE)
							? "计划里没有挖红石" : null;
					PLAN_RESULT[1] = (plan.possible() ? plan.actions().size() : 0) + " 步，预计 " + (int) (plan.ticks() / 20) + " 秒";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("NE2", "在地狱里要岩浆膏：打岩浆怪，不去找史莱姆（玩家报告：地狱里用的是主世界的刷怪表）（只规划）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					// The Overworld's lists first, as on a server that asked there before.
					com.vale.helperbot.game.MobDrops.spawnBiomes(a.level, EntityType.SLIME);
					bot.teleportTo(nether, 0.5, 100, 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(nether, bot, bot.getInventory(), new HashSet<>(), Mode.NORMAL)
							.plan(Items.MAGMA_CREAM, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt h && h.sources().containsKey(EntityType.SLIME))
							? "要去找史莱姆：" + plan.actions()
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Hunt h && h.sources().containsKey(EntityType.MAGMA_CUBE))
							? "计划里没有打岩浆怪：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("打岩浆怪") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("NE3", "在末地要皮革：不打牛（末地没有牛，刷怪表按维度分开）（只规划）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel end = a.level.getServer().getLevel(net.minecraft.world.level.Level.END);
					com.vale.helperbot.game.MobDrops.spawnBiomes(a.level, EntityType.COW);
					bot.teleportTo(end, 100.5, 50, 0.5, Set.of(), 0, 0, true);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(end, bot, bot.getInventory(), new HashSet<>(), Mode.NORMAL)
							.plan(Items.LEATHER, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = plan.possible() && plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt h && h.sources().containsKey(EntityType.COW))
							? "在末地要去打牛：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("不打牛") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("DR1", "一块橡木原木掉在 4 格高的石柱顶上，上面压着一块石头（柱顶站不了）：在旁边垫方块上去捡，不判到不了（玩家报告：砍完树，原木挂在树上，搜了一分多钟说找不到路）", 2 * MINUTE, (a, bot, me) -> {
					// Every spot it could pick it up from is in the air beside the pillar: only standing on
					// blocks it lays first. The cap keeps it off the top (one block of room there).
					a.fill(5, Arena.SURFACE, 0, 5, Arena.SURFACE + 3, 0, Blocks.STONE);
					a.set(5, Arena.SURFACE + 5, 0, Blocks.STONE);
					BlockPos on = a.at(5, Arena.SURFACE + 4, 0);
					net.minecraft.world.entity.item.ItemEntity log = new net.minecraft.world.entity.item.ItemEntity(a.level,
							on.getX() + 0.5, on.getY(), on.getZ() + 0.5, new net.minecraft.world.item.ItemStack(Items.OAK_LOG));
					log.setUnlimitedLifetime();
					log.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
					a.level.addFreshEntity(log);
					// A log block further off, as there was when it was found: gathering didn't look at what
					// lay on the ground with no block around at all (DR2).
					a.set(-25, Arena.SURFACE, 0, Blocks.OAK_LOG);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.COBBLESTONE, 16);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, c -> {
					if (c.logHas("那里的路找不到")) {
						return Scenario.Outcome.fail("说到不了，不去捡");
					}
					return c.count(Items.OAK_LOG) >= 1 ? Scenario.Outcome.pass("垫上去捡到了")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没捡到") : null;
				}),

				new Scenario("DR2", "附近一块橡木方块都没有，地上 6 格外躺着 2 块橡木原木：要 2 个，去捡，不跑去远处找树", MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 2; i++) {
						BlockPos at = a.at(6, Arena.SURFACE, i);
						net.minecraft.world.entity.item.ItemEntity log = new net.minecraft.world.entity.item.ItemEntity(a.level,
								at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new net.minecraft.world.item.ItemStack(Items.OAK_LOG));
						log.setUnlimitedLifetime();
						log.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
						a.level.addFreshEntity(log);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 8);
					return new AcquireTask(me, Items.OAK_LOG, 2, Mode.NORMAL);
				}, c -> {
					if (c.logHas("，到方圆 ")) {
						return Scenario.Outcome.fail("没看地上的，去远处找树了");
					}
					return c.count(Items.OAK_LOG) >= 2 ? Scenario.Outcome.pass("捡到了")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没捡到") : null;
				}),

				new Scenario("SI1", "地狱里哪些结构刷凋零骷髅：下界要塞有，猪灵堡垒没有（玩家报告：找凋零骷髅去了堡垒；两者在同一个结构组里，刷怪规则被共享了）（只查知识）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					var where = com.vale.helperbot.game.StructureIndex.spawning(nether, EntityType.WITHER_SKELETON).stream()
							.map(h -> h.unwrapKey().map(k -> k.identifier().getPath()).orElse("?")).sorted().toList();
					PLAN_RESULT[0] = !where.contains("fortress") ? "要塞里没有凋零骷髅：" + where
							: where.contains("bastion_remnant") ? "堡垒也算刷凋零骷髅：" + where : null;
					PLAN_RESULT[1] = where.toString();
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("SI2", "地狱里哪些结构有地狱疣、镶金黑石：要塞有地狱疣（代码生成，手写），镶金黑石只在堡垒，不再算到要塞头上（玩家报告：找地狱疣去了堡垒；同一结构组的方块被共享了）（只查知识）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					java.util.function.Function<net.minecraft.world.level.block.Block, List<String>> where = b ->
							com.vale.helperbot.game.StructureIndex.holding(nether, List.of(b)).stream()
									.map(h -> h.unwrapKey().map(k -> k.identifier().getPath()).orElse("?")).sorted().toList();
					var wart = where.apply(Blocks.NETHER_WART);
					var gilded = where.apply(Blocks.GILDED_BLACKSTONE);
					PLAN_RESULT[0] = !wart.contains("fortress") ? "要塞里没有地狱疣：" + wart
							: gilded.contains("fortress") ? "镶金黑石还算在要塞头上：" + gilded
							: !gilded.contains("bastion_remnant") ? "堡垒里没有镶金黑石：" + gilded : null;
					PLAN_RESULT[1] = "地狱疣 " + wart + "，镶金黑石 " + gilded;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				// 2026-11-10 player's game: "正在挖 … 这一步已 0.0 秒" for minutes, nothing in the log. It stood on
				// a dirt path (saved at y 62.9375), ore at one across, two down, two along. The plan's "within
				// reach" put the eye on the cell's bottom (3.86 off: in reach), the mining on the path's top
				// (4.63: out): "go there", "you're there", every tick.
				new Scenario("RE1", "站在土径上（脚比格子底高 15/16），铁矿在斜下方：“够得着”规划和挖用同一个眼睛高度，不原地来回，挖到（玩家报告）", MINUTE, (a, bot, me) -> {
					a.set(0, Arena.SURFACE, 0, Blocks.DIRT_PATH);
					a.set(-1, Arena.SURFACE - 2, 2, Blocks.IRON_ORE);
					// Buried (dirt over it): no line of sight to ask for, only how far.
					bot.teleportTo(a.level, a.origin.getX() + 0.5, Arena.SURFACE + 0.9375, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 1, Mode.NORMAL);
				}, Scenario.has(Items.RAW_IRON, 1)),

				new Scenario("SO1", "结构里有它的机会（开服时让游戏在内存里拼 100 次统计）：地狱疣在要塞里大多有，在堡垒里约四分之一（只查知识）", 20, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					var reg = nether.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
					java.util.function.Function<String, Double> odds = name -> com.vale.helperbot.game.StructureOdds.share(nether,
							reg.get(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.STRUCTURE,
									net.minecraft.resources.Identifier.withDefaultNamespace(name))).orElseThrow(), List.of(Blocks.NETHER_WART));
					double fortress = odds.apply("fortress"), bastion = odds.apply("bastion_remnant");
					PLAN_RESULT[1] = String.format(java.util.Locale.ROOT, "地狱疣：要塞 %.2f，堡垒 %.2f", fortress, bastion);
					PLAN_RESULT[0] = fortress < 0.6 ? "要塞太少" : bastion < 0.1 || bastion > 0.45 ? "堡垒不像四分之一" : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0] + "：" + PLAN_RESULT[1])),

				new Scenario("SO2", "结构表存盘：写下来读得回；文件坏了、被删了都不用（重建），再写一次又好了（只查知识）", 20, (a, bot, me) -> {
					var server = a.level.getServer();
					var path = com.vale.helperbot.game.StructureOdds.fileFor(server);
					String why = null;
					try {
						if (!com.vale.helperbot.game.StructureOdds.writeNow(server) || !com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
							why = "写下来读不回";
						} else if (java.nio.file.Files.exists(path.resolveSibling(path.getFileName() + ".tmp"))) {
							why = "临时文件没收掉";
						} else {
							String whole = java.nio.file.Files.readString(path);
							java.nio.file.Files.writeString(path, whole.substring(0, whole.length() / 2)); // cut off half way
							if (com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
								why = "写了一半的文件也拿来用了";
							} else {
								java.nio.file.Files.delete(path);
								if (com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
									why = "文件删了还说能用";
								} else if (!com.vale.helperbot.game.StructureOdds.writeNow(server) || !com.vale.helperbot.game.StructureOdds.fileReadable(server)) {
									why = "删了以后再写，读不回";
								}
							}
						}
					} catch (java.io.IOException e) {
						why = e.toString();
					}
					PLAN_RESULT[0] = why;
					PLAN_RESULT[1] = "写、读、写一半、删掉、再写，都对";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C39", "打猎拿线失败过：还会去挖蜘蛛网（打猎失败不连带封掉采集）（只规划）", 20, (a, bot, me) -> {
					a.fill(5, Arena.SURFACE, 5, 6, Arena.SURFACE, 6, Blocks.COBWEB);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>(), java.util.Set.of(Items.STRING), Mode.AGGRESSIVE)
							.plan(Items.STRING, 2, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Gather) ? "没有去挖蜘蛛网：" + plan.actions() : null;
					PLAN_RESULT[1] = plan.possible() ? plan.actions().toString() : "";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("挖蜘蛛网") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C40", "蜘蛛在地下 30 格的洞里，蜘蛛网在地下 15 格：去挖蜘蛛网，不当蜘蛛就在手边（只规划）", 20, (a, bot, me) -> {
					a.fill(10, 10, 0, 12, 12, 2, Blocks.AIR);
					a.spawn(EntityType.SPIDER, 11, 10, 1);
					a.spawn(EntityType.SPIDER, 11, 10, 1);
					a.fill(-8, 25, 0, -7, 25, 1, Blocks.COBWEB);
					give(bot, Items.IRON_SWORD, 1);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>(), Mode.AGGRESSIVE)
							.plan(Items.STRING, 2, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt) ? "去打蜘蛛了：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("挖蜘蛛网") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("U1", "要 2 个去皮橡木原木，背包里有橡木原木和铁斧：放下、去皮、挖回来", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.OAK_LOG, 2);
					give(bot, Items.IRON_AXE, 1);
					return new AcquireTask(me, Items.STRIPPED_OAK_LOG, 2, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.STRIPPED_OAK_LOG) >= 2) {
						return nothingLeftAround(c, Blocks.STRIPPED_OAK_LOG, Blocks.OAK_LOG) ? Scenario.Outcome.pass("拿到了，地上没留东西")
								: Scenario.Outcome.fail("拿到了，但地上留了原木");
					}
					return null;
				}),

				new Scenario("U2", "要白桦展示架（要去皮白桦原木），背包里只有白桦原木、铁斧和工作台", 2 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BIRCH_LOG, 6);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.IRON_AXE, 1);
					return new AcquireTask(me, Items.BIRCH_SHELF, 1, Mode.NORMAL);
				}, Scenario.has(Items.BIRCH_SHELF, 1)),

				new Scenario("U3", "要 2 个白色混凝土，有粉末、水桶、铁镐：倒水、收水、挖回来，不留水", MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.WHITE_CONCRETE_POWDER, 2);
					give(bot, Items.WATER_BUCKET, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					return new AcquireTask(me, Items.WHITE_CONCRETE, 2, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.WHITE_CONCRETE) >= 2) {
						if (!nothingLeftAround(c, Blocks.WATER, Blocks.WHITE_CONCRETE, Blocks.WHITE_CONCRETE_POWDER)) {
							return Scenario.Outcome.fail("拿到了，但地上留了水或方块");
						}
						return c.bot().getInventory().countItem(Items.WATER_BUCKET) >= 1 ? Scenario.Outcome.pass("拿到了，水也收回来了")
								: Scenario.Outcome.fail("拿到了，但水桶没了");
					}
					return null;
				}),

				new Scenario("U4", "要 1 个红色混凝土，只有红色粉末、空桶和铁镐，旁边有水：先装水", 2 * MINUTE, (a, bot, me) -> {
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.RED_CONCRETE_POWDER, 1);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					return new AcquireTask(me, Items.RED_CONCRETE, 1, Mode.NORMAL);
				}, Scenario.has(Items.RED_CONCRETE, 1)),

				new Scenario("U5", "要岩浆桶，旁边地上有个岩浆池：站在旁边装，不掉进去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(5, Arena.SURFACE - 2, -2, 9, Arena.SURFACE - 1, 2, Blocks.STONE);
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.LAVA);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().isOnFire() || c.bot().isInLava()) {
						return Scenario.Outcome.fail("掉进岩浆了");
					}
					return c.bot().getInventory().countItem(Items.LAVA_BUCKET) >= 1 ? Scenario.Outcome.pass("装到了，没着火") : null;
				}),

				new Scenario("U6", "要细雪桶，旁边有一片细雪：站在旁边装，不踩进去", 2 * MINUTE, (a, bot, me) -> {
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.POWDER_SNOW);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					return new AcquireTask(me, Items.POWDER_SNOW_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().isInPowderSnow) {
						return Scenario.Outcome.fail("踩进细雪里了");
					}
					return c.bot().getInventory().countItem(Items.POWDER_SNOW_BUCKET) >= 1 ? Scenario.Outcome.pass("装到了") : null;
				}),

				// Which of them to fill at is what the way there says, all asked for at once (see ScoopStep#goToSoonest), 2027-01-01.
				new Scenario("FL1", "两处岩浆：近的 6 格外，隔着一堵左右各 30 格的基岩墙，要绕一大圈；远的 18 格外，一条直路：去远的装", MINUTE, (a, bot, me) -> {
					a.fill(3, 0, -30, 3, 80, 30, Blocks.BEDROCK);
					lavaAt(a, 6);
					lavaAt(a, -18);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> !c.arena().level.getBlockState(c.arena().at(6, Arena.SURFACE - 1, 0)).is(Blocks.LAVA) ? Scenario.Outcome.fail("绕过去装了近的")
						: c.count(Items.LAVA_BUCKET) >= 1 ? Scenario.Outcome.pass("装了远的，" + c.ticks() / 20 + " 秒") : c.ended() ? Scenario.Outcome.fail("没装到就结束了") : null),

				new Scenario("FL2", "最近的 9 格岩浆在 12 格高的基岩柱子顶上，上不去（没有方块）；20 格外地上还有一格：不为近的那些找一大圈，直接去装地上的", MINUTE, (a, bot, me) -> {
					a.fill(3, Arena.SURFACE, -2, 7, Arena.SURFACE + 11, 2, Blocks.BEDROCK);
					a.fill(4, Arena.SURFACE + 11, -1, 6, Arena.SURFACE + 11, 1, Blocks.LAVA);
					lavaAt(a, -20);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					FL2_MOST[0] = 0;
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					FL2_MOST[0] = Math.max(FL2_MOST[0], c.bot().movement().searchedNodes());
					// (To find that there's no way up the pillar takes the whole search.)
					return FL2_MOST[0] > 5000 ? Scenario.Outcome.fail("一次看了 " + FL2_MOST[0] + " 格")
							: c.count(Items.LAVA_BUCKET) >= 1 ? Scenario.Outcome.pass("装了地上的，一次最多看 " + FL2_MOST[0] + " 格")
							: c.ended() ? Scenario.Outcome.fail("没装到就结束了") : null;
				}),

				new Scenario("U7", "要 2 桶牛奶，附近有一头牛，背包里有 2 个空桶", 2 * MINUTE, (a, bot, me) -> {
					a.spawn(EntityType.COW, 8, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 2);
					return new AcquireTask(me, Items.MILK_BUCKET, 2, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.MILK_BUCKET) >= 2) {
						return c.arena().level.getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class, c.bot().getBoundingBox().inflate(32)).isEmpty()
								? Scenario.Outcome.fail("拿到了，但牛被打死了") : Scenario.Outcome.pass("挤到了，牛还在");
					}
					return null;
				}),

				new Scenario("U8", "要一桶鳕鱼，水池里有鳕鱼，背包里有水桶", 3 * MINUTE, (a, bot, me) -> {
					a.fill(5, Arena.SURFACE - 3, -3, 11, Arena.SURFACE - 1, 3, Blocks.WATER);
					a.spawn(EntityType.COD, 8, Arena.SURFACE - 2, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.WATER_BUCKET, 1);
					return new AcquireTask(me, Items.COD_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.COD_BUCKET, 1)),

				new Scenario("U9", "要一张地图，背包里有空地图：拿在手上用", 20, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.MAP, 1);
					return new AcquireTask(me, Items.FILLED_MAP, 1, Mode.NORMAL);
				}, Scenario.has(Items.FILLED_MAP, 1)),

				new Scenario("U10", "要一瓶水，有玻璃瓶，旁边有水", MINUTE, (a, bot, me) -> {
					a.fill(6, Arena.SURFACE - 1, -1, 8, Arena.SURFACE - 1, 1, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.GLASS_BOTTLE, 1);
					return new AcquireTask(me, Items.POTION, 1, Mode.NORMAL);
				}, Scenario.has(Items.POTION, 1)),

				new Scenario("U11", "要蛋糕（要 3 桶牛奶）：规划里有挤奶（只规划）", 20, (a, bot, me) -> {
					a.spawn(EntityType.COW, 8, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 3);
					give(bot, Items.SUGAR, 2);
					give(bot, Items.WHEAT, 3);
					give(bot, Items.EGG, 1);
					CraftPlanner.Plan plan = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>(), Mode.NORMAL)
							.plan(Items.CAKE, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Use u && u.way().result() == Items.MILK_BUCKET)
							? "计划里没有挤奶：" + plan.actions() : null;
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass("会去挤奶") : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("C37", "镐都快坏了（耐久 1）还要钻石镐：规划里要先做新铁镐（只规划）", 20, (a, bot, me) -> {
					a.tree(6, 6, 5);
					a.tree(-7, 5, 5);
					a.fill(3, 30, -3, 4, 31, -2, Blocks.IRON_ORE);
					a.fill(-3, 32, 3, -2, 33, 4, Blocks.COAL_ORE);
					a.fill(0, -40, 0, 1, -40, 1, Blocks.DIAMOND_ORE);
					for (Item pick : List.of(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE)) {
						ItemStack worn = new ItemStack(pick);
						worn.setDamageValue(worn.getMaxDamage() - 1);
						bot.getInventory().add(worn);
					}
					give(bot, Items.BREAD, 16);
					CraftPlanner planner = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>());
					CraftPlanner.Plan plan = planner.plan(Items.DIAMOND_PICKAXE, 1, CraftPlanner.counts(bot.getInventory()));
					PLAN_RESULT[0] = !plan.possible() ? whyNoPlan(plan)
							: plan.actions().stream().noneMatch(x -> x instanceof CraftPlanner.Craft c && c.recipe().result() == Items.IRON_PICKAXE)
							? "计划里没有做新铁镐（把快坏的那把当成能用的了）"
							: plan.actions().stream().anyMatch(x -> x instanceof CraftPlanner.Hunt) ? "计划里要打怪拿铁锭" : null;
					PLAN_RESULT[1] = plan.possible() ? plan.actions().size() + " 步，含做新铁镐" : "";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("T22", "挖 10 个钻石：一处 4 个的矿堆要挖干净再去下一处", 8 * MINUTE, (a, bot, me) -> {
					a.fill(5, -50, 5, 6, -50, 6, Blocks.DEEPSLATE_DIAMOND_ORE); // 4, the nearer vein
					a.fill(25, -50, 25, 28, -49, 25, Blocks.DEEPSLATE_DIAMOND_ORE); // 8, further off
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DIAMOND, 10, Mode.NORMAL);
				}, c -> {
					int leftNear = 0;
					for (BlockPos p : BlockPos.betweenClosed(c.arena().at(5, -50, 5), c.arena().at(6, -50, 6))) {
						if (c.arena().level.getBlockState(p).is(Blocks.DEEPSLATE_DIAMOND_ORE)) {
							leftNear++;
						}
					}
					if (c.bot().getInventory().countItem(Items.DIAMOND) >= 10) {
						return leftNear == 0 ? Scenario.Outcome.pass("拿到 10 个，近处矿堆挖干净了")
								: Scenario.Outcome.fail("拿到 10 个，但近处矿堆还剩 " + leftNear + " 个");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了，只有 " + c.bot().getInventory().countItem(Items.DIAMOND)
							+ " 个；近处矿堆剩 " + leftNear + " 个") : null;
				}),

				new Scenario("GP1", "石头里两块钻石：一块 7 格外、埋着，一块 13 格外、隔着石头、旁边有个小空洞：挖近的，隔着的石头两块都算（玩家报告：4 格外的绿宝石不挖）", MINUTE, (a, bot, me) -> {
					a.fill(-1, 0, -1, 1, 2, 1, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					a.set(7, 0, 0, Blocks.DIAMOND_ORE);
					a.set(-13, 0, 0, Blocks.DIAMOND_ORE);
					a.fill(-13, 0, 1, -13, 2, 1, Blocks.AIR);
					a.set(-13, 1, 0, Blocks.AIR); // (it's seen from there)
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, c -> c.bot().getX() < c.arena().at(-4, 0, 0).getX() ? Scenario.Outcome.fail("去挖远的那块了") : c.count(Items.DIAMOND) >= 1 ? Scenario.Outcome.pass("挖了近的") : null),

				new Scenario("GP2", "要木板：埋在地下的木板旁边都挨着水，去了也不会挖；60 格外有棵树：直接去砍树（玩家报告：做钻石剑不砍树，去挖沉船里的木板，一块没拿到）", 2 * MINUTE, (a, bot, me) -> {
					for (int z = -3; z <= 3; z += 2) {
						a.set(5, 37, z, Blocks.OAK_PLANKS);
						a.set(5, 36, z, Blocks.WATER);
					}
					a.tree(-60, 0, 5);
					give(bot, Items.IRON_AXE, 1);
					give(bot, Items.IRON_SHOVEL, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					return new AcquireTask(me, Items.OAK_PLANKS, 4, Mode.NORMAL);
				}, c -> c.logCount("附近没有能站着伸手够到的位置") > 0 ? Scenario.Outcome.fail("先去挖了那些挖不了的木板") : c.count(Items.OAK_PLANKS) >= 4 ? Scenario.Outcome.pass("砍了树") : null),

				// Which block to go for is what the way there says, all of them asked for at once (see GatherTask#goToSoonest), 2026-12-31.
				new Scenario("WO1", "两块煤：近的 5 格外，隔着一堵左右各 30 格的基岩墙，要绕一大圈；远的 18 格外，一条直路：去远的", MINUTE, (a, bot, me) -> {
					a.fill(3, 0, -30, 3, 80, 30, Blocks.BEDROCK);
					a.set(5, Arena.SURFACE, 0, Blocks.COAL_ORE);
					a.set(-18, Arena.SURFACE, 0, Blocks.COAL_ORE);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> !c.arena().level.getBlockState(c.arena().at(5, Arena.SURFACE, 0)).is(Blocks.COAL_ORE) ? Scenario.Outcome.fail("绕过去挖了近的") : c.count(Items.COAL) >= 1 ? Scenario.Outcome.pass("挖了远的") : null),

				new Scenario("WO2", "石头里两块煤，只有木镐：近的 7 格外，埋着，正对面是一大块基岩，要从旁边挖过去；远的 30 格外，过道走到头就是：去远的", MINUTE, (a, bot, me) -> {
					a.fill(-30, 20, 0, 1, 21, 0, Blocks.AIR);
					a.fill(3, 12, -8, 4, 29, 8, Blocks.BEDROCK);
					a.set(7, 21, 0, Blocks.COAL_ORE);
					a.set(-31, 21, 0, Blocks.COAL_ORE);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.WOODEN_PICKAXE, 1);
					return new AcquireTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> !c.arena().level.getBlockState(c.arena().at(7, 21, 0)).is(Blocks.COAL_ORE) ? Scenario.Outcome.fail("挖过去拿了近的") : c.count(Items.COAL) >= 1 ? Scenario.Outcome.pass("挖了远的") : null),

				new Scenario("WO3", "要木棍：3 格外一丛树叶（平均三四十片才掉一根），15 格外几棵枯死的灌木（一挖就有）：去挖灌木", MINUTE, (a, bot, me) -> {
					BlockPos.betweenClosed(4, Arena.SURFACE, -2, 5, Arena.SURFACE + 2, 2).forEach(p -> a.set(p.getX(), p.getY(), p.getZ(),
							Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true)));
					for (int z = -2; z <= 2; z++) {
						a.set(-15, Arena.SURFACE, z, Blocks.DEAD_BUSH);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return new com.vale.helperbot.task.GatherTask(me, Items.STICK, 1, Mode.NORMAL);
				}, c -> {
					for (BlockPos p : BlockPos.betweenClosed(c.arena().at(4, Arena.SURFACE, -2), c.arena().at(5, Arena.SURFACE + 2, 2))) {
						if (!c.arena().level.getBlockState(p).is(Blocks.OAK_LEAVES)) {
							return Scenario.Outcome.fail("挖了树叶");
						}
					}
					for (int z = -2; z <= 2; z++) {
						if (!c.arena().level.getBlockState(c.arena().at(-15, Arena.SURFACE, z)).is(Blocks.DEAD_BUSH)) {
							return Scenario.Outcome.pass("挖了灌木");
						}
					}
					return c.ended() ? Scenario.Outcome.fail("一棵灌木也没挖就结束了") : null;
				}),

				new Scenario("WO4", "基岩屋子里 8 块煤，各自封在一小块基岩里：一次搜完就知道都去不了，不一块一块地试", MINUTE, (a, bot, me) -> {
					a.fill(-12, 38, -12, 12, 46, 12, Blocks.BEDROCK);
					a.fill(-10, 41, -10, 10, 43, 10, Blocks.AIR);
					for (int x = -6; x <= 6; x += 6) {
						for (int z = -6; z <= 6; z += 6) {
							if (x != 0 || z != 0) {
								a.fill(x - 1, 41, z - 1, x + 1, 43, z + 1, Blocks.BEDROCK);
								a.set(x, 42, z, Blocks.COAL_ORE);
							}
						}
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					return new com.vale.helperbot.task.GatherTask(me, Items.COAL, 1, Mode.NORMAL);
				}, c -> c.logHas("走不到") ? Scenario.Outcome.fail("一块一块地试") : c.logHas("这 8 处") ? Scenario.Outcome.pass("一次就知道都去不了")
						: c.ended() ? Scenario.Outcome.fail("没说 8 处都到不了就结束了") : null),

				new Scenario("PL1", "要 1 个原木，空手：身边石头里封着 1 个掉落的，50 格外有树，隔着一堵左右各 30 格的基岩墙：去砍树，不在“去挖”和“去捡”之间来回变", MINUTE, (a, bot, me) -> {
					a.fill(-6, Arena.SURFACE, -2, -2, Arena.SURFACE + 4, 2, Blocks.STONE);
					a.set(-4, Arena.SURFACE + 2, 0, Blocks.AIR);
					drop(a, Items.OAK_LOG, 1, -4, Arena.SURFACE + 2, 0);
					a.fill(46, 8, -30, 46, Arena.SURFACE + 14, 30, Blocks.BEDROCK);
					for (int i = 0; i < 12; i++) {
						a.set(50, Arena.SURFACE, i, Blocks.OAK_LOG);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return new com.vale.helperbot.task.GatherTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, c -> {
					String how = c.ticks() / 20 + " 秒";
					return !c.arena().level.getBlockState(c.arena().at(-2, Arena.SURFACE, 0)).is(Blocks.STONE) ? Scenario.Outcome.fail("去凿石头了")
							: c.count(Items.OAK_LOG) < 1 ? (c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null)
							// (30 s is half as long again as with nothing lying there.)
							: c.ticks() < 30 * 20 ? Scenario.Outcome.pass("砍了树，" + how) : Scenario.Outcome.fail("砍了树，可是花了 " + how);
				}),

				new Scenario("PL2", "要 6 个原木，空手，树就在旁边；5 格外一个封死的基岩笼子，里面一堆 32 个：挑哪个的时候就知道笼子里的拿不到，不为它找一大圈", MINUTE, (a, bot, me) -> {
					a.fill(4, Arena.SURFACE, -1, 6, Arena.SURFACE + 2, 1, Blocks.BEDROCK);
					a.set(5, Arena.SURFACE + 1, 0, Blocks.AIR);
					drop(a, Items.OAK_LOG, 32, 5, Arena.SURFACE + 1, 0);
					a.tree(-3, 0, 6);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					PL2_MOST[0] = 0;
					return new com.vale.helperbot.task.GatherTask(me, Items.OAK_LOG, 6, Mode.NORMAL);
				}, c -> {
					PL2_MOST[0] = Math.max(PL2_MOST[0], c.bot().movement().searchedNodes());
					// (Out of reach by the cost map, it takes some dozens; taken for in reach from beside the cage, 15 000 and more.)
					return PL2_MOST[0] > 5000 ? Scenario.Outcome.fail("一次看了 " + PL2_MOST[0] + " 格")
							: c.count(Items.OAK_LOG) >= 6 ? Scenario.Outcome.pass("砍了 6 块，一次最多看 " + PL2_MOST[0] + " 格")
							: c.ended() ? Scenario.Outcome.fail("任务结束了，只有 " + c.count(Items.OAK_LOG) + " 个") : null;
				}),

				new Scenario("PL3", "要 10 个原木，空手：旁边就有树，25 格外地上一堆 10 个：一堆按堆叠的数量算，直接去拿那一堆", MINUTE, (a, bot, me) -> {
					drop(a, Items.OAK_LOG, 10, 25, Arena.SURFACE, 0);
					a.tree(-3, 0, 6);
					a.tree(-3, 4, 6);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return new com.vale.helperbot.task.GatherTask(me, Items.OAK_LOG, 10, Mode.NORMAL);
				}, c -> !c.arena().level.getBlockState(c.arena().at(-3, Arena.SURFACE, 0)).is(Blocks.OAK_LOG) ? Scenario.Outcome.fail("先去砍树了")
						: c.count(Items.OAK_LOG) >= 10 ? Scenario.Outcome.pass("拿了那一堆") : c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null),

				new Scenario("C33", "白色地毯：做好的不拿去染色", 5 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 4; i++) {
						// White: spawned sheep get random colours, and only white ones drop white wool.
						a.spawn(EntityType.SHEEP, 6 + i, Arena.SURFACE, 4).setColor(net.minecraft.world.item.DyeColor.WHITE);
					}
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WHITE_CARPET, 3, Mode.NORMAL);
				}, Scenario.has(Items.WHITE_CARPET, 3, c -> !c.logHas("Blue Carpet") && !c.logHas("蓝色地毯")
						&& !c.logHas("Blue Dye") && !c.logHas("蓝色染料"), "计划里出现了染色")),

				new Scenario("H1", "在深矿洞里（y=-40）要生羊肉（羊在地面上）", 6 * MINUTE, (a, bot, me) -> {
					// A cave room 81 blocks down: deeper than it can see mobs (64), like a real deep cave.
					a.fill(-2, -40, -2, 2, -38, 2, Blocks.AIR);
					teleport(bot, a, 0, -40, 0);
					// A few groups 90 blocks out in every direction: out of sight from the cave (and
					// from right above it), so it has to go up and look around on the surface.
					for (int[] d : new int[][]{{90, 0}, {-90, 0}, {0, 90}, {0, -90}}) {
						for (int i = 0; i < 3; i++) {
							a.spawn(EntityType.SHEEP, d[0] + i, Arena.SURFACE, d[1] + i);
						}
					}
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.MUTTON, 1, Mode.NORMAL);
				}, Scenario.has(Items.MUTTON, 1)),

				new Scenario("H2", "在矿洞里要原木（树在地面上，40 格外）", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-2, 0, -2, 2, 2, 2, Blocks.AIR);
					teleport(bot, a, 0, 0, 0);
					a.tree(40, 0, 5);
					a.tree(43, 4, 5);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 3, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 3))
				,

				new Scenario("H4", "在地面上要铁（铁矿在地下 25 格）", 6 * MINUTE, (a, bot, me) -> {
					a.fill(6, 14, 6, 7, 15, 7, Blocks.IRON_ORE);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 3, Mode.NORMAL);
				}, Scenario.has(Items.RAW_IRON, 3)),

				new Scenario("D1", "采牡丹（两格高的花：先够到的是上半截）", 2 * MINUTE, (a, bot, me) -> {
					// A step one block up, so the flowers' top halves are level with its feet: the
					// nearest part of each is the top. The top's own loot is empty; breaking it takes
					// the bottom with it, which drops the flower.
					a.fill(2, 41, -1, 4, 41, 1, Blocks.STONE);
					for (int i = 0; i < 2; i++) {
						net.minecraft.world.level.block.state.BlockState lower = Blocks.PEONY.defaultBlockState();
						a.set(6, 41, i * 2 - 1, lower);
						a.set(6, 42, i * 2 - 1, lower.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF,
								net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
					}
					teleport(bot, a, 4, 42, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.PEONY, 2, Mode.NORMAL);
				}, Scenario.has(Items.PEONY, 2, c -> !c.logHas("重新选工具"), "说手里的东西挖不出（拿上半截当没有掉落）")),

				new Scenario("E1", "脚下的群系就长树，树在 250 格外：走出去找，不说“这里已经是这个群系”就放弃", 12 * MINUTE, (a, bot, me) -> {
					a.tree(250, 0, 5);
					a.tree(-250, 0, 5);
					a.tree(0, 250, 5);
					a.tree(0, -250, 5);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 1)),

				new Scenario("E2", "牛在 300 格外：探索找到，一圈圈往外扩", 12 * MINUTE, (a, bot, me) -> {
					for (int i = 0; i < 2; i++) {
						a.spawn(EntityType.COW, 300, 41, i);
						a.spawn(EntityType.COW, -300, 41, i);
						a.spawn(EntityType.COW, i, 41, 300);
						a.spawn(EntityType.COW, i, 41, -300);
					}
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, Scenario.has(Items.BEEF, 1)),

				new Scenario("E4", "要蒲公英，附近没有，先往 480 格外的玩家那边找；快到时玩家换到半路旁边 60 格处：路过那里时只看了 48 格，没看过的不能算看过，下一处就该去那里", 3 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() - 479.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					E4_PLAYER[0] = me;
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DANDELION, 1, Mode.NORMAL);
				}, c -> {
					// It goes by the shortest way there and on to the player. It crossed off 96 blocks round all along the way.
					if (c.bot().getX() < c.arena().origin.getX() - 300) {
						E4_PLAYER[0].setPos(c.arena().origin.getX() - 239.5, Arena.SURFACE, c.arena().origin.getZ() + 60.5);
					}
					var to = java.util.regex.Pattern.compile("去 (-?\\d+), (-?\\d+) 找").matcher(c.log());
					if (!to.find() || !to.find()) {
						return null;
					}
					int along = Integer.parseInt(to.group(1)) - c.arena().origin.getX(), off = Integer.parseInt(to.group(2)) - c.arena().origin.getZ();
					String said = "下一处去了 " + along + ", " + off;
					return off == 48 && along > -380 && along < -100 ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
				}),

				new Scenario("E5", "要蒲公英，附近没有，服务器视距只有 3 个区块（48 格）：只看得到 48 格，下一处就该在 96 格以内，不能把没加载的也当看过了", MINUTE, (a, bot, me) -> {
					bot.level().getServer().getPlayerList().setViewDistance(3);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.DANDELION, 1, Mode.NORMAL);
				}, c -> {
					var to = java.util.regex.Pattern.compile("去 (-?\\d+), (-?\\d+) 找").matcher(c.log());
					if (!to.find() && c.ticks() < 45 * 20) {
						return null;
					}
					if (!c.logHas(" 找")) {
						return Scenario.Outcome.fail("没去找");
					}
					double far = Math.hypot(Integer.parseInt(to.group(1)) - c.arena().origin.getX(), Integer.parseInt(to.group(2)) - c.arena().origin.getZ());
					String said = "下一处在 " + (int) far + " 格外";
					return far < 96 ? Scenario.Outcome.pass(said) : Scenario.Outcome.fail(said);
				}),

				new Scenario("E7", "有个空桶，要岩浆桶，周围几百格都没有：找满 10 分钟这一步失败，重试时重新计时、接着去下一处，不是一去就算时间到了", 14 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.BREAD, 64);
					return new AcquireTask(me, Items.LAVA_BUCKET, 1, Mode.NORMAL);
				}, c -> {
					int first = c.log().indexOf("失败（第 1 次）"), second = c.log().indexOf("失败（第 2 次）");
					if (first < 0) {
						return c.ended() ? Scenario.Outcome.fail("没到第一次失败就结束了") : null;
					}
					return second >= 0 ? Scenario.Outcome.fail("第 2 次没出门就失败了")
							: GOES_TO_LOOK.matcher(c.log()).find(first) ? Scenario.Outcome.pass("第 2 次又出去找了（第 " + c.ticks() / 20 + " 秒）") : null;
				}),

				blockedOnTheWay("E8", "要地狱疣（只有结构里有），每趟走出去 2 秒就被拦下来：从走到的地方再走 3 次，还不行就换下一个结构，这一步不算失败", Items.NETHER_WART, "它在结构里才有"),

				blockedOnTheWay("E9", "同上，要烈焰棒（打猎）：再走 3 次才换，不是一拦就换", Items.BLAZE_ROD, "的结构里找（这一单"),

				new Scenario("TF1", "基岩小岛，身上没方块，要 2 个粗铁：近的铁矿隔着 5 格宽的沟，要搭桥才过得去，远的就在岛上。挖到远的以后玩家给 64 块圆石：回去搭桥挖近的，不当它这一单都到不了", 5 * MINUTE, (a, bot, me) -> {
					gulf(a);
					a.set(11, Arena.SURFACE, 0, Blocks.IRON_ORE);
					a.set(-12, Arena.SURFACE, 0, Blocks.IRON_ORE);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 2, Mode.NORMAL);
				}, TaskScenes::backWithBlocks),

				new Scenario("TF2", "同 TF1，近的是沟那头地上的一个粗铁：给了圆石以后回去捡", 5 * MINUTE, (a, bot, me) -> {
					gulf(a);
					var lying = new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() + 11.5, Arena.SURFACE, a.origin.getZ() + 0.5, new ItemStack(Items.RAW_IRON), 0, 0, 0);
					lying.setUnlimitedLifetime();
					a.level.addFreshEntity(lying);
					a.set(-12, Arena.SURFACE, 0, Blocks.IRON_ORE);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.RAW_IRON, 2, Mode.NORMAL);
				}, TaskScenes::backWithBlocks),

				new Scenario("TF3", "基岩大屋子里要一桶水：近处三处水都封在基岩盒子里，23 格外有个水坑：三处够不着不等于被困住，去水坑装", 6 * MINUTE, (a, bot, me) -> {
					a.fill(-14, Arena.SURFACE - 2, -26, 14, Arena.SURFACE + 4, 14, Blocks.BEDROCK); // (roofed: a small search, three times over)
					a.fill(-13, Arena.SURFACE, -25, 13, Arena.SURFACE + 3, 13, Blocks.AIR);
					for (int[] at : new int[][] {{9, 0}, {-9, 0}, {0, 9}}) {
						a.fill(at[0] - 2, Arena.SURFACE - 1, at[1] - 2, at[0] + 2, Arena.SURFACE + 3, at[1] + 2, Blocks.BEDROCK);
						a.fill(at[0] - 1, Arena.SURFACE + 1, at[1] - 1, at[0] + 1, Arena.SURFACE + 2, at[1] + 1, Blocks.AIR);
						a.set(at[0], Arena.SURFACE, at[1], Blocks.WATER);
					}
					a.fill(-1, Arena.SURFACE - 1, -24, 1, Arena.SURFACE - 1, -22, Blocks.WATER);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, c -> c.log().contains("被困在这里了") ? Scenario.Outcome.fail("说被困住了（第 " + c.ticks() + " 刻）")
						: c.count(Items.WATER_BUCKET) > 0 ? Scenario.Outcome.pass("装到了，" + c.ticks() / 20 + " 秒")
						: c.ended() ? Scenario.Outcome.fail("没装到就结束了") : null),

				new Scenario("TF4", "矿洞里要牛肉：22 格外石头里封着一头牛，路上每挖一格场景就往它头上倒一格水（挖不了）；通道那头 30 格外还有一头。同一头失败 3 次就换那一头", 5 * MINUTE, (a, bot, me) -> {
					a.fill(-30, 20, 0, 0, 21, 0, Blocks.AIR);
					a.fill(22, 20, 0, 23, 21, 0, Blocks.AIR);
					((net.minecraft.world.entity.Mob) a.spawn(EntityType.COW, 22, 20, 0)).setNoAi(true);
					((net.minecraft.world.entity.Mob) a.spawn(EntityType.COW, -30, 20, 0)).setNoAi(true);
					teleport(bot, a, 0, 20, 0);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					RG3_WATER[0] = null;
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					waterOnItsHead(c, b -> true);
					int trips = c.logCount("次都挖不了");
					return c.count(Items.BEEF) > 0 ? Scenario.Outcome.pass("换了一头，拿到了（那头试了 " + trips + " 趟）")
							: trips > 4 ? Scenario.Outcome.fail("同一头试了 " + trips + " 趟，还在试") : c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null;
				}),

				new Scenario("NE6", "地狱里要末影珍珠，站在末影人很少刷的群系（下界荒地或灵魂沙峡谷），附近有诡异森林：去诡异森林，不原地等（玩家报告）", MINUTE, (a, bot, me) -> {
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> warped =
							b -> b.is(net.minecraft.world.level.biome.Biomes.WARPED_FOREST);
					java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> poor =
							b -> b.is(net.minecraft.world.level.biome.Biomes.NETHER_WASTES) || b.is(net.minecraft.world.level.biome.Biomes.SOUL_SAND_VALLEY);
					var forest = nether.findClosestBiome3d(warped, new BlockPos(0, 64, 0), 2000, 32, 32);
					var start = forest == null ? null : nether.findClosestBiome3d(poor, forest.getFirst(), 400, 8, 16);
					PLAN_RESULT[0] = forest == null ? "2000 格内没有诡异森林" : start == null ? "诡异森林旁边没有下界荒地或灵魂沙峡谷" : null;
					if (PLAN_RESULT[0] != null) {
						return null;
					}
					// Somewhere to stand there, in that biome.
					BlockPos at = null;
					BlockPos c0 = start.getFirst();
					search:
					for (int r = 0; r <= 24; r += 4) {
						for (int dx = -r; dx <= r; dx += 4) {
							for (int dz = -r; dz <= r; dz += 4) {
								nether.getChunk((c0.getX() + dx) >> 4, (c0.getZ() + dz) >> 4); // generated and loaded
								for (int y = 110; y > 32; y--) {
									BlockPos q = new BlockPos(c0.getX() + dx, y, c0.getZ() + dz);
									if (!Double.isNaN(com.vale.helperbot.path.Foothold.floorHeight(nether, q)) && poor.test(nether.getBiome(q))
											&& !nether.getBlockState(q.below()).is(Blocks.LAVA)) {
										at = q;
										break search;
									}
								}
							}
						}
					}
					if (at == null) {
						PLAN_RESULT[0] = "那一片没有能站的地方";
						return null;
					}
					PLAN_RESULT[1] = nether.getBiome(at).unwrapKey().map(k -> k.identifier().getPath()).orElse("?") + " " + at.toShortString()
							+ "，诡异森林在 " + forest.getFirst().toShortString();
					bot.teleportTo(nether, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, Set.of(), 0, 0, true);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, 20 * 600, 4));
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.ENDER_PEARL, 4, Mode.NORMAL);
				}, c -> {
					if (PLAN_RESULT[0] != null) {
						return Scenario.Outcome.fail(PLAN_RESULT[0]);
					}
					if (c.logHas("在这里等它们刷出来")) {
						return Scenario.Outcome.fail("原地等末影人（" + PLAN_RESULT[1] + "）");
					}
					if (c.logHas("找（warped_forest）") || c.logHas("盯上了 末影人")) {
						return Scenario.Outcome.pass("去找了（" + PLAN_RESULT[1] + "）");
					}
					return c.ended() ? Scenario.Outcome.fail("没去找就结束了（" + PLAN_RESULT[1] + "）") : null;
				}),

				new Scenario("F1", "装一桶水：地面上，9 格外有个小水池（血不多）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 39, 4, 12, 40, 6, Blocks.WATER); // a pond 3x3, 2 deep, in the grass
					teleport(bot, a, 1, Arena.SURFACE, 0);
					bot.setHealth(8);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.WATER_BUCKET, 1, c -> !c.logHas("找不到路"), "说找不到路")),

				new Scenario("F2", "装一桶水：在地下小坑里，水池在斜上方（玩家报告）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(10, 39, 4, 12, 40, 6, Blocks.WATER);
					// A pocket it dug, under the ground and beside the pond, a block lower than its bottom.
					a.fill(8, 37, 5, 8, 38, 5, Blocks.AIR);
					teleport(bot, a, 8, 37, 5);
					bot.setHealth(8);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 32);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.WATER_BUCKET, 1, c -> !c.logHas("找不到路"), "说找不到路"))
		);
	}

	/** E4's player, who goes elsewhere while it's on the way. */
	private static final net.minecraft.server.level.ServerPlayer[] E4_PLAYER = {null};

	/**
	 * In the nether, on a floor of its own, after what only structures have: every trip there is cut short
	 * on the way.
	 *
	 * @param setsOff what the step logs each time it sets off for a structure
	 */
	private static Scenario blockedOnTheWay(String id, String title, Item item, String setsOff) {
		return new Scenario(id, title, MINUTE, (a, bot, me) -> {
			net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
			BlockPos c0 = new BlockPos(0, 90, 3000);
			for (BlockPos p : BlockPos.betweenClosed(c0.offset(-20, -1, -20), c0.offset(20, 4, 20))) {
				nether.setBlock(p, (p.getY() < c0.getY() ? Blocks.NETHERRACK : Blocks.AIR).defaultBlockState(), 2);
			}
			bot.teleportTo(nether, c0.getX() + 0.5, c0.getY(), c0.getZ() + 0.5, Set.of(), 0, 0, true);
			give(bot, Items.IRON_SWORD, 1);
			give(bot, Items.BREAD, 16);
			return new AcquireTask(me, item, 1, Mode.NORMAL);
		}, c -> {
			if (c.ticks() % 40 == 0) {
				c.bot().movement().stop();
			}
			String log = c.log();
			int second = log.indexOf(setsOff, log.indexOf(setsOff) + 1);
			boolean failed = c.ended() || log.contains("失败（第 1 次）");
			if (second < 0 && !failed) {
				return null;
			}
			int again = (int) java.util.regex.Pattern.compile("从这里再走").matcher(second < 0 ? log : log.substring(0, second)).results().count();
			return second < 0 ? Scenario.Outcome.fail("再走了 " + again + " 次，没换别的结构，这一步就失败了")
					: again == 3 ? Scenario.Outcome.pass("再走了 3 次，换了下一个结构") : Scenario.Outcome.fail("再走了 " + again + " 次就换了");
		});
	}

	/** One cell of lava sunk in the ground there, stone round it. */
	private static void lavaAt(Arena a, int x) {
		a.fill(x - 1, Arena.SURFACE - 2, -1, x + 1, Arena.SURFACE - 1, 1, Blocks.STONE);
		a.set(x, Arena.SURFACE - 1, 0, Blocks.LAVA);
	}

	/** A pit walled and floored with bedrock, in it a bedrock island from -14 to 3 and another from 9 to 13, their tops level with the plain. */
	private static void gulf(Arena a) {
		a.fill(-20, 19, -20, 21, Arena.SURFACE - 1, 20, Blocks.BEDROCK);
		a.fill(-19, 20, -19, 20, Arena.SURFACE - 1, 19, Blocks.AIR);
		a.fill(-14, 20, -2, 3, Arena.SURFACE - 1, 2, Blocks.BEDROCK);
		a.fill(9, 20, -2, 13, Arena.SURFACE - 1, 2, Blocks.BEDROCK);
	}

	/** Two raw iron: the near one is over the gulf, too far without blocks; with the other in the bag, the scene gives the blocks. */
	private static Scenario.Outcome backWithBlocks(Scenario.Context c) {
		int got = c.count(Items.RAW_IRON);
		if (got == 1 && !c.logHas("给了圆石")) {
			give(c.bot(), Items.COBBLESTONE, 64);
			c.bot().log("（场景）给了圆石");
		}
		return got >= 2 ? Scenario.Outcome.pass("两个都拿到了，" + c.ticks() / 20 + " 秒") : c.ended() ? Scenario.Outcome.fail("只拿到 " + got + " 个就结束了") : null;
	}

	/** DF1: the glass over the shaft, till the bot goes for the dirt on it. */
	private static final BlockPos[] DF1_LID = {null};

	private static String whyNoPlan(CraftPlanner.Plan plan) {
		return "规划失败：" + plan.problems().stream().limit(4).map(x -> x.getString()).toList();
	}

	/** None of these blocks within 4 of the bot: it took back what it put down. */
	private static boolean nothingLeftAround(Scenario.Context c, net.minecraft.world.level.block.Block... blocks) {
		BlockPos at = c.bot().blockPosition();
		for (BlockPos p : BlockPos.betweenClosed(at.offset(-4, -2, -4), at.offset(4, 3, 4))) {
			for (net.minecraft.world.level.block.Block b : blocks) {
				if (c.arena().level.getBlockState(p).is(b)) {
					return false;
				}
			}
		}
		return true;
	}
}
