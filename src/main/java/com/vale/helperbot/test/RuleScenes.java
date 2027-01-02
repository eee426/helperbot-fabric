package com.vale.helperbot.test;

import com.vale.helperbot.knowledge.CraftPlanner;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import com.vale.helperbot.task.ComeTask;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/** What it may not do, and orders: protected chunks, restricted blocks, the commands, names, being summoned. */
final class RuleScenes {
	private RuleScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("SO3", "资料没准备好时不接指令：/bot come 被拒绝、机器人不动；准备好以后同一条指令就接了", 20, (a, bot, me) -> {
					var commands = a.level.getServer().getCommands();
					com.vale.helperbot.game.StructureOdds.holdBackForTest(true);
					try {
						commands.performPrefixedCommand(me.createCommandSourceStack(), "bot come");
					} finally {
						com.vale.helperbot.game.StructureOdds.holdBackForTest(false);
					}
					boolean refused = bot.getTask() == null;
					commands.performPrefixedCommand(me.createCommandSourceStack(), "bot come");
					boolean taken = bot.getTask() != null;
					PLAN_RESULT[0] = !refused ? "没准备好也接了" : !taken ? "准备好了也不接" : null;
					PLAN_RESULT[1] = "没准备好时拒绝，好了以后接了";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("Z1", "穿过保护区块（里面有尸壳）到你身边：灵魂状态，不被盯上", 3 * MINUTE, (a, bot, me) -> {
					for (int x = 16; x <= 48; x += 16) {
						for (int z = -16; z <= 16; z += 16) {
							protect(a, x, z);
						}
					}
					ZONE_HUSK[0] = a.spawn(EntityType.HUSK, 30, Arena.SURFACE, 4);
					// 1.21.11 husks may come armed (a spear) and with company (a camel, a parched): this
					// scene is about the protected chunk, so just a plain husk, nothing else around.
					if (ZONE_HUSK[0] instanceof net.minecraft.world.entity.Mob husk) {
						husk.stopRiding();
						husk.ejectPassengers();
						husk.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
						for (net.minecraft.world.entity.Mob other : a.level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
								new net.minecraft.world.phys.AABB(a.at(-20, 0, -40).getCenter(), a.at(100, 80, 40).getCenter()), m -> m != husk)) {
							other.discard();
						}
					}
					ZONE_TARGETED[0] = 0;
					me.teleportTo(a.level, a.origin.getX() + 70.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					// Outside the protected chunks it fights back as usual (a husk may come with company).
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> {
					boolean inZone = com.vale.helperbot.guard.ProtectionZones.isProtected(c.arena().level, c.bot().blockPosition());
					if (inZone && ZONE_HUSK[0] instanceof net.minecraft.world.entity.Mob m && m.isAlive() && m.getTarget() == c.bot()) {
						ZONE_TARGETED[0]++;
					}
					if (ZONE_TARGETED[0] > 20) {
						return Scenario.Outcome.fail("在保护区块里还被尸壳盯着");
					}
					if (c.bot().position().distanceTo(c.arena().at(70, Arena.SURFACE, 0).getBottomCenter()) <= 3) {
						return c.logHas("进入保护区块") && c.logHas("离开保护区块") ? Scenario.Outcome.pass("穿过去了，进出都切换了灵魂状态")
								: Scenario.Outcome.fail("到了，但日志里没看到进出灵魂状态");
					}
					return c.ended() ? Scenario.Outcome.fail("任务结束了但没到") : null;
				}),

				new Scenario("Z2", "要原木：近处的树在保护区块里，不能砍；去砍远处的", 4 * MINUTE, (a, bot, me) -> {
					protect(a, 8, 0);
					a.tree(8, 0, 5); // the near tree, protected
					a.tree(40, 8, 5);
					ZONE_COUNT[0] = countLogs(a, 8, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 3, Mode.NORMAL);
				}, c -> {
					if (countLogs(c.arena(), 8, 0) != ZONE_COUNT[0]) {
						return Scenario.Outcome.fail("砍了保护区块里的树");
					}
					return c.bot().getInventory().countItem(Items.OAK_LOG) >= 3 ? Scenario.Outcome.pass("砍的是外面的树")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没拿到") : null;
				}),

				new Scenario("Z3", "站在保护区块里要圆石：走出去挖，里面一块不动", 4 * MINUTE, (a, bot, me) -> {
					protect(a, 0, 0);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					ZONE_COUNT[0] = countSolid(a, 0, 0);
					return new AcquireTask(me, Items.COBBLESTONE, 4, Mode.NORMAL);
				}, c -> {
					if (countSolid(c.arena(), 0, 0) != ZONE_COUNT[0]) {
						return Scenario.Outcome.fail("动了保护区块里的方块");
					}
					return c.bot().getInventory().countItem(Items.COBBLESTONE) >= 4 ? Scenario.Outcome.pass("在外面挖的，里面没动")
							: c.ended() ? Scenario.Outcome.fail("任务结束了没拿到") : null;
				}),

				new Scenario("Z4", "保护区块里站上压力板、走进绊线：都不触发（区块外的压力板作对照，必须触发）", 30 * 20, (a, bot, me) -> {
					protect(a, 8, 0);
					a.set(8, Arena.SURFACE, 0, Blocks.STONE_PRESSURE_PLATE);
					a.set(8, Arena.SURFACE, 3, Blocks.TRIPWIRE);
					a.set(40, Arena.SURFACE, 0, Blocks.STONE_PRESSURE_PLATE); // outside: the control
					teleport(bot, a, 8, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					ZONE_COUNT[0] = 0;
					return null;
				}, c -> {
					Arena a = c.arena();
					int t = ++ZONE_COUNT[0];
					boolean plate = a.level.getBlockState(a.at(8, Arena.SURFACE, 0)).getValue(net.minecraft.world.level.block.PressurePlateBlock.POWERED);
					boolean wire = a.level.getBlockState(a.at(8, Arena.SURFACE, 3)).getValue(net.minecraft.world.level.block.TripWireBlock.POWERED);
					if (plate || wire) {
						return Scenario.Outcome.fail("在保护区块里触发了" + (plate ? "压力板" : "绊线"));
					}
					if (t == 60) {
						teleport(c.bot(), a, 8, Arena.SURFACE, 3); // into the tripwire
					} else if (t == 120) {
						teleport(c.bot(), a, 40, Arena.SURFACE, 0); // onto the plate outside
					} else if (t > 140) {
						boolean control = a.level.getBlockState(a.at(40, Arena.SURFACE, 0)).getValue(net.minecraft.world.level.block.PressurePlateBlock.POWERED);
						return control ? Scenario.Outcome.pass("区块里压力板、绊线都没触发；区块外的压力板触发了（对照正常）")
								: Scenario.Outcome.fail("对照失败：区块外的压力板也没触发，这个测试测不出东西");
					}
					return null;
				}),

				new Scenario("R1", "临时限制黑曜石：被关在黑曜石盒子里也不挖（有钻石镐）", 2 * MINUTE, (a, bot, me) -> {
					restrictObsidian(true);
					a.fill(-2, Arena.SURFACE - 1, -2, 2, Arena.SURFACE + 3, 2, Blocks.OBSIDIAN);
					a.fill(-1, Arena.SURFACE, -1, 1, Arena.SURFACE + 2, 1, Blocks.AIR);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					me.teleportTo(a.level, a.origin.getX() + 12.5, Arena.SURFACE, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					ZONE_COUNT[0] = countObsidian(a);
					return new ComeTask(me, Mode.NORMAL);
				}, c -> countObsidian(c.arena()) != ZONE_COUNT[0] ? Scenario.Outcome.fail("挖了黑曜石")
						: c.ended() || c.logHas("过不去") ? Scenario.Outcome.pass("一块黑曜石没挖，说出不去") : null),

				new Scenario("R2", "临时限制黑曜石：要附魔台，规划里说明是被限制了（只规划）", 20, (a, bot, me) -> {
					restrictObsidian(true);
					give(bot, Items.DIAMOND, 2);
					give(bot, Items.BOOK, 1);
					CraftPlanner planner = new CraftPlanner(a.level, bot, bot.getInventory(), new HashSet<>());
					CraftPlanner.Plan plan = planner.plan(Items.ENCHANTING_TABLE, 1, CraftPlanner.counts(bot.getInventory()));
					List<String> problems = plan.problems().stream().map(x -> x.getString()).toList();
					PLAN_RESULT[0] = plan.possible() ? "居然规划出来了：" + plan.actions()
							: problems.stream().noneMatch(p -> p.contains("临时限制")) ? "失败原因里没提临时限制：" + problems : null;
					PLAN_RESULT[1] = "做不了，原因里有：" + problems.stream().filter(p -> p.contains("临时限制")).findFirst().orElse("");
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("R3", "临时限制传送门：直接站进末地传送门，也不会被传走", 10 * 20, (a, bot, me) -> {
					com.vale.helperbot.guard.Restrictions.setNoPortals(true);
					a.set(5, Arena.SURFACE - 1, 0, Blocks.END_PORTAL);
					bot.teleportTo(a.level, a.origin.getX() + 5.5, Arena.SURFACE - 0.6, a.origin.getZ() + 0.5, Set.of(), 0, 0, true);
					give(bot, Items.BREAD, 16);
					return null;
				}, c -> c.bot().level().dimension() != net.minecraft.world.level.Level.OVERWORLD
						? Scenario.Outcome.fail("被传送到了 " + c.bot().level().dimension().identifier())
						: c.ticks() >= 8 * 20 ? Scenario.Outcome.pass("在传送门里待了 8 秒，还在主世界") : null),

				new Scenario("P1", "遥控地图用的指令：批量保护、查询；普通玩家不能取消保护，服务器后台可以按 ID 取消", 20, (a, bot, me) -> {
					var server = a.level.getServer();
					net.minecraft.world.level.ChunkPos base = new net.minecraft.world.level.ChunkPos(a.at(0, 0, 0));
					int bx = base.x + 3, bz = base.z + 3;
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack(),
							"bot protect chunks " + bx + "," + bz + " " + (bx + 1) + "," + bz + " " + bx + "," + (bz + 1));
					int id = com.vale.helperbot.guard.ProtectionZones.idOf(a.level, new net.minecraft.world.level.ChunkPos(bx, bz));
					boolean three = id != 0
							&& com.vale.helperbot.guard.ProtectionZones.isProtected(a.level, new net.minecraft.world.level.ChunkPos(bx + 1, bz))
							&& com.vale.helperbot.guard.ProtectionZones.isProtected(a.level, new net.minecraft.world.level.ChunkPos(bx, bz + 1));
					// The query answers with the marked line.
					StringBuilder reply = new StringBuilder();
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack()
									.withSource(new net.minecraft.commands.CommandSource() {
										public void sendSystemMessage(net.minecraft.network.chat.Component message) {
											reply.append(message.getString());
										}

										public boolean acceptsSuccess() {
											return true;
										}

										public boolean acceptsFailure() {
											return true;
										}

										public boolean shouldInformAdmins() {
											return false;
										}
									}),
							"bot protect query " + bx + " " + bz + " 2");
					boolean answered = reply.toString().startsWith(com.vale.helperbot.command.BotCommands.ZONES_MARKER)
							&& reply.toString().contains(id + "," + bx + "," + bz + ";");
					// A player (no operator rights) may not take protection off; the console may.
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack(), "bot protect remove " + id);
					boolean stillAfterPlayer = com.vale.helperbot.guard.ProtectionZones.idOf(a.level, new net.minecraft.world.level.ChunkPos(bx, bz)) == id;
					server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "bot protect remove " + id);
					boolean goneAfterConsole = !com.vale.helperbot.guard.ProtectionZones.isProtected(a.level, new net.minecraft.world.level.ChunkPos(bx, bz));
					PLAN_RESULT[0] = !three ? "批量保护没生效" : !answered ? "查询的回复不对：" + reply
							: !stillAfterPlayer ? "普通玩家取消了保护" : !goneAfterConsole ? "后台按 ID 取消没生效" : null;
					PLAN_RESULT[1] = "批量保护 3 个、查询回复正确、玩家取消被拒、后台按 ID " + id + " 取消成功";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("WH1", "遥控选物品用的指令 /bot where：烈焰棒在地狱，末地石在末地，鞘翅拿不到，铁锭在主世界，钻石矿在主世界但要精准采集", 20, (a, bot, me) -> {
					var server = a.level.getServer();
					StringBuilder reply = new StringBuilder();
					server.getCommands().performPrefixedCommand(me.createCommandSourceStack()
									.withSource(new net.minecraft.commands.CommandSource() {
										public void sendSystemMessage(net.minecraft.network.chat.Component message) {
											reply.append(message.getString());
										}

										public boolean acceptsSuccess() {
											return true;
										}

										public boolean acceptsFailure() {
											return true;
										}

										public boolean shouldInformAdmins() {
											return false;
										}
									}),
							"bot where");
					String r = reply.toString();
					int n = r.indexOf("n="), e = r.indexOf(";e="), x = r.indexOf(";x="), sk = r.indexOf(";s=");
					PLAN_RESULT[0] = !r.startsWith(com.vale.helperbot.command.BotCommands.WHERE_MARKER) || n < 0 || e < 0 || x < 0 || sk < 0 ? "回复格式不对：" + r.substring(0, Math.min(80, r.length()))
							: !r.substring(n, e).contains("minecraft:blaze_rod,") ? "烈焰棒不在地狱里"
							: !r.substring(e, x).contains("minecraft:end_stone,") ? "末地石不在末地里"
							: !r.substring(x, sk).contains("minecraft:elytra,") ? "鞘翅不在拿不到里"
							: r.substring(x, sk).contains("minecraft:diamond_ore,") || !r.substring(sk).contains("minecraft:diamond_ore,") ? "钻石矿（要精准采集）没放回主世界、标成要精准采集"
							: r.contains("minecraft:iron_ingot,") ? "铁锭不该在列表里（列表里只有主世界以外的）" : null;
					PLAN_RESULT[1] = "回复 " + r.length() + " 个字符";
					return null;
				}, c -> PLAN_RESULT[0] == null ? Scenario.Outcome.pass(PLAN_RESULT[1]) : Scenario.Outcome.fail(PLAN_RESULT[0])),

				new Scenario("Z5", "在保护区块里召唤（或药水效果变化）：不会变隐身", 6 * 20, (a, bot, me) -> {
					protect(a, 0, 0);
					// Vanilla works out "invisible?" on joining and whenever effects change: a short effect
					// coming and going inside the protected chunk sets that off, like being summoned there.
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SPEED, 40));
					give(bot, Items.BREAD, 16);
					return null;
				}, c -> c.bot().isInvisible() ? Scenario.Outcome.fail("在保护区块里变成隐身了（只看得见装备）")
						: c.ticks() >= 5 * 20 ? Scenario.Outcome.pass("效果加上、消失后都没隐身") : null),

				new Scenario("N1", "叫机器人名字的玩家/假人会被处死；同名的生物（命名牌）不受影响", 8 * 20, (a, bot, me) -> {
					var server = a.level.getServer();
					// An impostor in the player list (like a Carpet fake player): "helperbot", another case.
					var impostor = com.vale.helperbot.game.Players.fake(server, a.level, "helperbot");
					impostor.teleportTo(a.level, a.origin.getX() + 5.5, Arena.SURFACE, a.origin.getZ() + 5.5, Set.of(), 0, 0, true);
					impostor.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
					impostor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
					NAME_TEST[0] = impostor;
					// A mob with the same name tag: must be left alone.
					var golem = a.spawn(EntityType.IRON_GOLEM, -5, Arena.SURFACE, -5);
					golem.setCustomName(Component.literal("HelperBot"));
					NAME_TEST[1] = golem;
					return null;
				}, c -> {
					var impostor = (net.minecraft.server.level.ServerPlayer) NAME_TEST[0];
					var golem = (net.minecraft.world.entity.LivingEntity) NAME_TEST[1];
					if (golem.getHealth() < golem.getMaxHealth()) {
						return Scenario.Outcome.fail("同名的铁傀儡（命名牌）也受了伤");
					}
					if (!c.bot().isAlive()) {
						return Scenario.Outcome.fail("真机器人也被打了");
					}
					if (!impostor.isAlive() || impostor.isDeadOrDying()) {
						var chest = impostor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
						// Out of the player list, or the next scenes can't summon the bot ("name taken").
						c.arena().level.getServer().getPlayerList().remove(impostor);
						return Scenario.Outcome.pass("冒名假人死了（下界合金胸甲耐久没掉：" + (chest.isEmpty() ? "已掉落" : chest.getDamageValue() == 0) + "）；同名铁傀儡和真机器人都没事");
					}
					return c.ticks() >= 6 * 20 ? Scenario.Outcome.fail("冒名假人 6 秒还活着") : null;
				}),

				new Scenario("P2", "回到主人身边，途中主人死了重生到别处：跟到新位置（玩家报告）", MINUTE, (a, bot, me) -> {
					var server = a.level.getServer();
					var owner = com.vale.helperbot.game.Players.fake(server, a.level, "Owner");
					owner.setPos(a.origin.getX() + 10.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					teleport(bot, a, 0, Arena.SURFACE, 0);
					NAME_TEST[0] = owner;
					NAME_TEST[1] = null;
					return new ComeTask(owner, Mode.NORMAL);
				}, c -> {
					var players = c.arena().level.getServer().getPlayerList();
					if (NAME_TEST[1] == null && c.ticks() >= 20) {
						// What dying does: a new player object, the old one left where it was.
						var fresh = players.respawn((net.minecraft.server.level.ServerPlayer) NAME_TEST[0], false,
								net.minecraft.world.entity.Entity.RemovalReason.KILLED);
						NAME_TEST[1] = fresh;
					}
					if (NAME_TEST[1] == null) {
						return null;
					}
					var fresh = (net.minecraft.server.level.ServerPlayer) NAME_TEST[1];
					// Held where it "respawned", away from the world spawn: the old object ends up at the
					// spawn, so the old code heads the other way (a fake player has no client for teleports).
					fresh.setPos(c.arena().origin.getX() + 25.5, Arena.SURFACE, c.arena().origin.getZ() + 0.5);
					boolean there = c.bot().distanceTo(fresh) <= 4;
					if (there || c.ended()) {
						players.remove(fresh); // out of the list, like N1
						return there ? Scenario.Outcome.pass("跟到了重生后的位置")
								: Scenario.Outcome.fail("任务结束了，没到新位置，最后 x=" + (c.bot().getBlockX() - c.arena().origin.getX()));
					}
					if (c.ticks() >= 45 * 20) {
						players.remove(fresh);
						return Scenario.Outcome.fail("45 秒没到新位置，最后 x=" + (c.bot().getBlockX() - c.arena().origin.getX()));
					}
					return null;
				}),

				new Scenario("Z6", "大保护区中间，要用工作台：走出去再放，不连败 3 次放弃", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("Z13", "保护区里的一池水，浮在中间要放工作台：游上岸、走出保护区再放", 3 * MINUTE, (a, bot, me) -> {
					for (int cx = -2; cx <= 2; cx++) {
						for (int cz = -2; cz <= 2; cz++) {
							protect(a, cx * 16, cz * 16);
						}
					}
					a.fill(-10, 34, -10, 10, 40, 10, Blocks.WATER);
					teleport(bot, a, 0, 40, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("Z7", "大保护区中间，树在区外，脚下的群系就长树：走出去才看得到", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					a.tree(110, 0, 5);
					a.tree(-110, 0, 5);
					a.tree(0, 110, 5);
					a.tree(0, -110, 5);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 1)),

				new Scenario("Z8", "回字形保护区：旁边的洞不算出去，要走到真外面", 5 * MINUTE, (a, bot, me) -> {
					for (int cx = -5; cx <= 5; cx++) {
						for (int cz = -5; cz <= 5; cz++) {
							if (cx != 2 || cz != 0) {
								protect(a, cx * 16, cz * 16); // the chunk two along is a hole
							}
						}
					}
					a.tree(100, 0, 5);
					a.tree(-100, 0, 5);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.OAK_LOG, 1, Mode.NORMAL);
				}, Scenario.has(Items.OAK_LOG, 1)),

				new Scenario("Z9", "凹字形保护区，从缺口里面穿过到对面：不原路进出来回", 5 * MINUTE, (a, bot, me) -> {
					for (int cx = -4; cx <= 4; cx++) {
						for (int cz = -5; cz <= 5; cz++) {
							if (cx >= -1 || Math.abs(cz) > 1) {
								protect(a, cx * 16, cz * 16); // open to the west, closed to the east
							}
						}
					}
					teleport(bot, a, -30, Arena.SURFACE, 0);
					me.setPos(a.origin.getX() + 110.5, Arena.SURFACE, a.origin.getZ() + 0.5); // not a teleport: no client to answer it
					return new ComeTask(me, Mode.NORMAL);
				}, c -> c.ended() ? (c.bot().getX() - c.arena().origin.getX() > 90 ? Scenario.Outcome.pass("穿过去了")
						: Scenario.Outcome.fail("没到")) : null),

				new Scenario("Z10", "保护区比视距大得多（中心到边 200 多格）：一段一段走出去", 6 * MINUTE, (a, bot, me) -> {
					// These tests see 112 blocks out: the first searches can't reach the edge at all.
					for (int cx = -13; cx <= 13; cx++) {
						for (int cz = -13; cz <= 13; cz++) {
							protect(a, cx * 16, cz * 16);
						}
					}
					a.fill(60, 41, -30, 60, 44, 30, Blocks.STONE); // in the way of the shortest way out, east
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.CRAFTING_TABLE, 1);
					give(bot, Items.OAK_PLANKS, 3);
					give(bot, Items.STICK, 2);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WOODEN_PICKAXE, 1, Mode.NORMAL);
				}, Scenario.has(Items.WOODEN_PICKAXE, 1)),

				new Scenario("Z11", "大保护区中间打猎，牛在区外：走出去打", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					for (int i = 0; i < 3; i++) {
						a.spawn(EntityType.COW, -118, 41, -2 + i * 2);
						a.spawn(EntityType.COW, 118, 41, -2 + i * 2);
						a.spawn(EntityType.COW, -2 + i * 2, 41, 118);
						a.spawn(EntityType.COW, -2 + i * 2, 41, -118);
					}
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, Scenario.has(Items.BEEF, 1)),

				new Scenario("Z12", "大保护区中间打水，水在区外：走出去打", 5 * MINUTE, (a, bot, me) -> {
					zoneWithDeadEnds(a);
					a.fill(-120, 40, -3, -115, 40, 3, Blocks.WATER);
					a.fill(115, 40, -3, 120, 40, 3, Blocks.WATER);
					a.fill(-3, 40, 115, 3, 40, 120, Blocks.WATER);
					a.fill(-3, 40, -120, 3, 40, -115, Blocks.WATER);
					teleport(bot, a, 3, Arena.SURFACE, 0);
					give(bot, Items.BUCKET, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.WATER_BUCKET, 1, Mode.NORMAL);
				}, Scenario.has(Items.WATER_BUCKET, 1)),

				new Scenario("GD1", "不关游戏，退出存档再进来：上次开档记下的群系表不能接着用（里面的群系是上次的，跟新的对不上，去哪找方块都说没有）", MINUTE, (a, bot, me) -> null, c -> {
					var before = com.vale.helperbot.game.BiomeHints.table(c.arena().level);
					com.vale.helperbot.HelperBot.readGame(c.arena().level.getServer()); // what opening a world does
					return com.vale.helperbot.game.BiomeHints.table(c.arena().level) != before ? Scenario.Outcome.pass("重新读了") : Scenario.Outcome.fail("还是上次那张");
				})
		);
	}

	/** N1: [0] the impostor, [1] the golem with the bot's name. */
	private static final net.minecraft.world.entity.Entity[] NAME_TEST = new net.minecraft.world.entity.Entity[2];

	private static final net.minecraft.world.entity.Entity[] ZONE_HUSK = new net.minecraft.world.entity.Entity[1];
	private static final int[] ZONE_TARGETED = {0};
	private static final int[] ZONE_COUNT = {0};

	/** 13 by 13 protected chunks (past the view distance of these tests), walls making dead ends to the east and north. */
	private static void zoneWithDeadEnds(Arena a) {
		for (int cx = -6; cx <= 6; cx++) {
			for (int cz = -6; cz <= 6; cz++) {
				protect(a, cx * 16, cz * 16);
			}
		}
		// A pocket open to the west only: the nearest edges of the area, east and north, are behind its wall.
		a.fill(40, 41, -40, 40, 44, 40, Blocks.STONE);
		a.fill(-20, 41, -40, 40, 44, -40, Blocks.STONE);
		a.fill(-20, 41, 40, 40, 44, 40, Blocks.STONE);
	}

	/** Oak logs in the chunk holding arena cell (x, z), surface and up. */
	private static int countLogs(Arena a, int x, int z) {
		return count(a, x, z, Arena.SURFACE, Arena.SURFACE + 12, s -> s.is(Blocks.OAK_LOG));
	}

	/** Non-air blocks in the chunk holding arena cell (x, z), from a few blocks down to a few up. */
	private static int countSolid(Arena a, int x, int z) {
		return count(a, x, z, Arena.SURFACE - 8, Arena.SURFACE + 3, s -> !s.isAir());
	}

	private static int count(Arena a, int x, int z, int y0, int y1, java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> what) {
		net.minecraft.world.level.ChunkPos chunk = new net.minecraft.world.level.ChunkPos(a.at(x, 0, z));
		int n = 0;
		for (BlockPos p : BlockPos.betweenClosed(chunk.getMinBlockX(), y0, chunk.getMinBlockZ(), chunk.getMaxBlockX(), y1, chunk.getMaxBlockZ())) {
			if (what.test(a.level.getBlockState(p))) {
				n++;
			}
		}
		return n;
	}

	private static void restrictObsidian(boolean on) {
		if (com.vale.helperbot.guard.Restrictions.isBlocked(Blocks.OBSIDIAN) != on) {
			com.vale.helperbot.guard.Restrictions.toggle(Blocks.OBSIDIAN);
		}
	}

	private static int countObsidian(Arena a) {
		int n = 0;
		for (BlockPos p : BlockPos.betweenClosed(a.at(-2, Arena.SURFACE - 1, -2), a.at(2, Arena.SURFACE + 3, 2))) {
			if (a.level.getBlockState(p).is(Blocks.OBSIDIAN)) {
				n++;
			}
		}
		return n;
	}
}
