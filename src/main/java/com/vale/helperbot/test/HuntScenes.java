package com.vale.helperbot.test;

import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

import static com.vale.helperbot.test.SceneKit.*;

/** Hunting for what mobs drop, and eating meanwhile. Being attacked is {@link FightScenes}, squid and fish {@link DiveScenes}. */
final class HuntScenes {
	/** The mobs of the scene that's on, for PR1 to PR4. */
	private static final net.minecraft.world.entity.Mob[] PREY = new net.minecraft.world.entity.Mob[2];
	/** The most nodes one search of PR2 went through. */
	private static final int[] PR2_MOST = new int[1];

	/** One that stays where it's put, grown up. */
	private static <T extends net.minecraft.world.entity.Mob> T still(Arena a, EntityType<T> type, int x, int y, int z) {
		T mob = a.spawn(type, x, y, z);
		mob.setNoAi(true);
		mob.setBaby(false);
		return mob;
	}

	private HuntScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				new Scenario("HU1", "地上有块牛肉被封在基岩盒里（到不了），旁边有能打的牛：去打牛，不把牛都当成到不了（玩家报告：地狱里岩浆膏捡不到后，岩浆怪全被判到不了）", 4 * MINUTE, (a, bot, me) -> {
					a.fill(4, Arena.SURFACE, -2, 8, Arena.SURFACE + 4, 2, Blocks.BEDROCK);
					a.fill(5, Arena.SURFACE + 1, -1, 7, Arena.SURFACE + 3, 1, Blocks.AIR);
					BlockPos in = a.at(6, Arena.SURFACE + 1, 0);
					net.minecraft.world.entity.item.ItemEntity beef = new net.minecraft.world.entity.item.ItemEntity(a.level,
							in.getX() + 0.5, in.getY(), in.getZ() + 0.5, new net.minecraft.world.item.ItemStack(Items.BEEF));
					beef.setUnlimitedLifetime();
					a.level.addFreshEntity(beef);
					for (int i = 0; i < 3; i++) {
						a.spawn(EntityType.COW, -10, Arena.SURFACE, -2 + 2 * i);
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 8);
					give(bot, Items.COBBLESTONE, 64); // as in the report: with a full stock of blocks, the search proves the drop out of reach
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.BEEF) >= 1) {
						return Scenario.Outcome.pass("打牛拿到了");
					}
					return c.log().contains("等了很久也没刷出") ? Scenario.Outcome.fail("把牛都当成到不了，原地等刷怪") : null;
				}),

				new Scenario("HU2", "唯一一只蜘蛛关在海底基岩封死的干洞里（玩家报告：打猎失败重来后，又锁回这只到不了的蜘蛛）：判过到不了就这一单不再锁它", 20 * MINUTE, (a, bot, me) -> {
					a.fill(4, Arena.SURFACE - 12, -6, 16, Arena.SURFACE - 1, 6, Blocks.WATER);
					a.fill(8, Arena.SURFACE - 10, -2, 12, Arena.SURFACE - 6, 2, Blocks.BEDROCK);
					a.fill(9, Arena.SURFACE - 9, -1, 11, Arena.SURFACE - 7, 1, Blocks.AIR);
					a.spawn(EntityType.SPIDER, 10, Arena.SURFACE - 9, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.COBBLESTONE, 64); // (none to fetch first: that has it search twice)
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.SPIDER_EYE, 1, Mode.NORMAL);
				}, c -> {
					long tries = c.log().lines().filter(l -> l.contains("盯上了 Spider") || l.contains("能拿到")).count();
					if (tries >= 2) {
						return Scenario.Outcome.fail("又去找那只到不了的蜘蛛（" + tries + " 次）");
					}
					boolean huntFailed = c.log().contains("失败（第 1 次）");
					return huntFailed && c.ticks() >= 13 * MINUTE ? Scenario.Outcome.pass("打猎重来后没再管它（去过 " + tries + " 次）") : null;
				}),

				new Scenario("HU3", "附近没有发光鱿鱼（超平坦世界里没有水）：每次打猎找满 10 分钟，失败重来时重新计时，不在同一秒连报 3 次“找了 10 分钟”就放弃整单（实测发现，种子 1003）", 40 * MINUTE, (a, bot, me) -> {
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					HU3_AT[0] = HU3_AT[1] = -1;
					return new AcquireTask(me, Items.GLOW_INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// When the first and the second search ran out: a retry searches its own 10 minutes.
					// (Its own log line, not what it says to the player, which says the same.)
					long timeUps = c.log().lines().filter(l -> l.contains("打猎没完成：找了 10 分钟")).count();
					if (timeUps >= 1 && HU3_AT[0] < 0) {
						HU3_AT[0] = c.ticks();
					}
					if (timeUps >= 2 && HU3_AT[1] < 0) {
						HU3_AT[1] = c.ticks();
						int gap = HU3_AT[1] - HU3_AT[0];
						return gap < 9 * MINUTE ? Scenario.Outcome.fail("重来以后 " + gap / 20 + " 秒就又报“找了 10 分钟”（没有重新计时）")
								: Scenario.Outcome.pass("重来以后又找了 " + gap / 1200 + " 分钟");
					}
					return c.ended() ? Scenario.Outcome.fail("没等到第二次找满（" + c.bot().lastTaskStatus() + "，找满了 " + timeUps + " 次）") : null;
				}),

				new Scenario("HU4", "45 格外、地下 27 格石头里的小水洞里有一只鱿鱼（游不进去，能挖进去）；找挖进去的路时它没了（像游走或者自己消失），同一个水洞里又来了一只：找到了路不算“到不了”，不放弃这片水、不去别处找，挖进去打（实测发现：“129 步能到”紧接着“到不了，连同它附近的这一单不打”）", 3 * MINUTE, (a, bot, me) -> {
					// Far enough that the way that digs takes the search a few ticks (it's gone meanwhile).
					a.fill(40, Arena.SURFACE - 30, -4, 48, Arena.SURFACE - 20, 4, Blocks.STONE);
					a.fill(43, Arena.SURFACE - 28, -1, 45, Arena.SURFACE - 26, 1, Blocks.WATER);
					HU4_GONE[0] = a.spawn(EntityType.SQUID, 44, Arena.SURFACE - 27, 0);
					HU4_ARENA[0] = a;
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// Gone while the way that digs is looked for: the search has just started.
					// Then another in the same water, as squid come and go: there's a way to it.
					if (HU4_GONE[0] != null && c.bot().movement().findingWay()) {
						HU4_GONE[0].discard();
						HU4_GONE[0] = null;
						HU4_ARENA[0].spawn(EntityType.SQUID, 44, Arena.SURFACE - 27, 0);
					}
					if (c.log().contains("都到不了")) {
						return Scenario.Outcome.fail("找到路以后当成到不了：" + c.log().lines().filter(l -> l.contains("都到不了")).findFirst().orElse(""));
					}
					return Scenario.has(Items.INK_SAC, 1).check(c);
				}),

				// A trip that never got going was taken for stuck only on the way to a structure: from a pocket it
				// couldn't leave, the hunt went on to the next place to explore, 410 times (soak corner-glow24, job 01).
				new Scenario("HU6", "关在石头里一个基岩小盒子里（3×3×3，没有镐也没有方块），要皮革，附近没有牛：去探索点每趟都在原地失败，第 3 次说被困住了，不一直换地方（实测：含水空洞里 22 分钟换了 410 次）", 3 * MINUTE, (a, bot, me) -> {
					a.fill(-2, 18, -2, 2, 22, 2, Blocks.BEDROCK);
					a.fill(-1, 19, -1, 1, 21, 1, Blocks.AIR);
					teleport(bot, a, 0, 19, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.LEATHER, 1, Mode.NORMAL);
				}, c -> c.logCount("换一处") > 3 ? Scenario.Outcome.fail("一直换地方（" + c.logCount("换一处") + " 次）")
						: c.log().contains("被困在这里了") ? Scenario.Outcome.pass("说了被困住了（换了 " + c.logCount("换一处") + " 次地方）")
						: c.ended() ? Scenario.Outcome.fail("任务结束了，没说被困") : null),

				// Picking which, enough lying there was fetched whatever it took; on the way, dearer than a kill was turned down:
				// it stood there minutes on end, till the item was gone (soak smooth-1222 and times-1222, job 01).
				new Scenario("HU7", "要 1 个皮革，空着手：石头盒子里正好躺着 1 个，直线很近，挖进去要十几秒；旁边有牛，打一只快得多：去打牛，不站在原地“去捡 → 太贵，先去别处 → 又去捡”（实测：为一个墨囊站了 4.8 分钟，来回 695 次）", MINUTE, (a, bot, me) -> {
					a.fill(-6, Arena.SURFACE, -2, -2, Arena.SURFACE + 4, 2, Blocks.STONE);
					a.fill(-4, Arena.SURFACE + 2, 0, -4, Arena.SURFACE + 2, 0, Blocks.AIR);
					var leather = new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() - 3.5, Arena.SURFACE + 2.1, a.origin.getZ() + 0.5,
							new ItemStack(Items.LEATHER), 0, 0, 0);
					a.level.addFreshEntity(leather);
					for (int i = 0; i < 4; i++) {
						a.spawn(EntityType.COW, 6, Arena.SURFACE, 2 * i - 3); // (a cow drops none now and then)
					}
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.LEATHER, 1, Mode.NORMAL);
				}, c -> c.logCount("去捡地上的") > 3 ? Scenario.Outcome.fail("在原地来回改主意（去捡了 " + c.logCount("去捡地上的") + " 次，第 " + c.ticks() + " 刻）")
						: Scenario.has(Items.LEATHER, 1).check(c)),

				new Scenario("HU8", "要 1 个生牛肉：东边 20 格一头不动的牛，西边 26 格地上躺着一块；两边的路按同一个速度算，打牛快一点：去打牛（以前打猎的路每格多算 1.4 刻，会去捡远的那块）", MINUTE, (a, bot, me) -> {
					a.level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(a.level, a.origin.getX() - 25.5, Arena.SURFACE + 0.1, a.origin.getZ() + 0.5,
							new ItemStack(Items.BEEF), 0, 0, 0));
					a.spawn(EntityType.COW, 20, Arena.SURFACE, 0).setNoAi(true);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					if (c.bot().getInventory().countItem(Items.BEEF) < 1) {
						return c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null;
					}
					return c.arena().level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
							new net.minecraft.world.phys.AABB(c.arena().at(-26, Arena.SURFACE, 0)).inflate(2)).isEmpty()
							? Scenario.Outcome.fail("去捡了远的那块") : Scenario.Outcome.pass("打了牛，地上那块还在");
				}),

				new Scenario("PR1", "两头不动的牛：近的 5 格外，隔着一堵左右各 30 格的基岩墙，要绕一大圈；远的 18 格外，一条直路：去打远的", MINUTE, (a, bot, me) -> {
					a.fill(3, 0, -30, 3, 80, 30, Blocks.BEDROCK);
					PREY[0] = still(a, EntityType.COW, 5, Arena.SURFACE, 0);
					PREY[1] = still(a, EntityType.COW, -18, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> !PREY[0].isAlive() ? Scenario.Outcome.fail("绕过去打了近的") : c.count(Items.BEEF) >= 1 ? Scenario.Outcome.pass("打了远的，" + c.ticks() / 20 + " 秒")
						: c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null),

				new Scenario("PR2", "最近的那头牛在 12 格高的基岩柱子顶上，上不去（没有方块）；15 格外还有一头：不为近的那头找一大圈，直接去打另一头", MINUTE, (a, bot, me) -> {
					a.fill(4, Arena.SURFACE, 0, 4, Arena.SURFACE + 11, 0, Blocks.BEDROCK);
					PREY[0] = still(a, EntityType.COW, 4, Arena.SURFACE + 12, 0);
					PREY[1] = still(a, EntityType.COW, -15, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					PR2_MOST[0] = 0;
					return new AcquireTask(me, Items.BEEF, 1, Mode.NORMAL);
				}, c -> {
					PR2_MOST[0] = Math.max(PR2_MOST[0], c.bot().movement().searchedNodes());
					// (To find that there's no way up the pillar takes the whole search, a hundred thousand and more.)
					return PR2_MOST[0] > 5000 ? Scenario.Outcome.fail("一次看了 " + PR2_MOST[0] + " 格")
							: c.count(Items.BEEF) >= 1 ? Scenario.Outcome.pass("打了另一头，一次最多看 " + PR2_MOST[0] + " 格")
							: c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null;
				}),

				new Scenario("PR3", "要 5 个皮革，空手：4 格外一头牛，另一边 45 格外地上一堆 5 个：一堆按堆叠的数量算，直接去拿那一堆", MINUTE, (a, bot, me) -> {
					drop(a, Items.LEATHER, 5, -45, Arena.SURFACE, 0);
					PREY[0] = still(a, EntityType.COW, 4, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return new AcquireTask(me, Items.LEATHER, 5, Mode.NORMAL);
				}, c -> !PREY[0].isAlive() || PREY[0].getHealth() < PREY[0].getMaxHealth() ? Scenario.Outcome.fail("先去打牛了")
						: c.count(Items.LEATHER) >= 5 ? Scenario.Outcome.pass("拿了那一堆") : c.ended() ? Scenario.Outcome.fail("没拿到就结束了") : null),

				new Scenario("PR4", "要皮革，空手：6 格外一匹 30 血的马，另一边 14 格外一头 10 血的牛，都掉皮革：打一只要多久按血量算，去打牛", MINUTE, (a, bot, me) -> {
					PREY[0] = still(a, EntityType.HORSE, 6, Arena.SURFACE, 0);
					PREY[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(30);
					PREY[0].setHealth(30);
					PREY[1] = still(a, EntityType.COW, -14, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					return new AcquireTask(me, Items.LEATHER, 1, Mode.NORMAL);
					// (Which one it goes for is all that's asked: a cow may drop none.)
				}, c -> PREY[0].getHealth() < 30 ? Scenario.Outcome.fail("先去打马了") : !PREY[1].isAlive() ? Scenario.Outcome.pass("打了牛") : null),

				new Scenario("HU5", "一片 30 格深的海（63×63，一半在地面上围起来），海底下 20 格的竖井通到一个小水洞，鱿鱼在洞里：从海面潜下去再回来一口气不够，能从岸上挖下去、从海底下面横着挖过去；全量搜索不再把整片海、每一档气都试一遍，撞到 100 万上限什么也没找到（实测 now-glow24，种子 18049787748125：九成寻路时间在这种搜索上）；找到能挖过去的路就照着走，不在原地从头再搜一遍", 6 * MINUTE, (a, bot, me) -> {
					// The sea: walled in over the ground, its bottom 15 into it; the surface at y=55.
					a.fill(8, Arena.SURFACE, -32, 72, 56, 32, Blocks.STONE);
					a.fill(9, 26, -31, 71, 55, 31, Blocks.WATER);
					a.fill(9, 56, -31, 71, 56, 31, Blocks.AIR);
					// Down from the sea bed to a cave of water (the squid's), too far down for a breath there and back.
					a.fill(40, 6, 0, 40, 25, 0, Blocks.WATER);
					a.fill(38, 2, -2, 42, 5, 2, Blocks.WATER);
					HU5_SQUID[0] = a.spawn(EntityType.GLOW_SQUID, 40, 3, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.DIAMOND_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.GLOW_INK_SAC, 1, Mode.NORMAL);
				}, c -> {
					// Vanilla takes a squid far from every player now and then (see W70): taken so, another in its
					// place; killed, not.
					net.minecraft.world.entity.Entity squid = HU5_SQUID[0];
					if (squid != null && squid.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED) {
						HU5_SQUID[0] = c.arena().spawn(EntityType.GLOW_SQUID, 40, 3, 0);
					}
					if (c.log().contains("到上限了")) {
						return Scenario.Outcome.fail("搜到上限也没找到：" + c.log().lines().filter(l -> l.contains("到上限了")).findFirst().orElse(""));
					}
					// The way it found was thrown away, and the same search done over before the first step (12 runs, 10 times, 54 s).
					if (c.logCount("（全量，能到终点）") > 1 && c.bot().position().distanceTo(c.arena().at(0, Arena.SURFACE, 0).getBottomCenter()) < 1) {
						return Scenario.Outcome.fail("找到了路，没走，在原地又从头搜了一遍");
					}
					return Scenario.has(Items.GLOW_INK_SAC, 1).check(c);
				}),

				new Scenario("HU9", "要腐肉：最近的是溺尸，在水里，可水池盖着顶，要绕到那头才下得去；另一边岸上稍远有只尸壳，走过去就是：先打尸壳（水里岸上的一起比真要走的路，不是最近的在水里就只看水里的）", 2 * MINUTE, (a, bot, me) -> {
					a.fill(2, Arena.SURFACE - 8, -3, 14, Arena.SURFACE - 1, 3, Blocks.BEDROCK);
					a.fill(3, Arena.SURFACE - 7, -2, 13, Arena.SURFACE - 2, 2, Blocks.WATER);
					a.fill(12, Arena.SURFACE - 1, -2, 13, Arena.SURFACE - 1, 2, Blocks.WATER); // the one way in
					PREY[0] = still(a, EntityType.DROWNED, 4, Arena.SURFACE - 5, 0);
					PREY[1] = still(a, EntityType.HUSK, -10, Arena.SURFACE, 0);
					teleport(bot, a, 0, Arena.SURFACE, 0);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.ROTTEN_FLESH, 1, Mode.NORMAL);
					// (Which one it goes for is all that's asked: either may drop none.)
				}, c -> c.bot().getX() > c.arena().at(8, 0, 0).getX() || PREY[0].getHealth() < PREY[0].getMaxHealth() ? Scenario.Outcome.fail("去水里打溺尸了")
						: !PREY[1].isAlive() || c.count(Items.ROTTEN_FLESH) > 0 ? Scenario.Outcome.pass("打了岸上的") : null),

				new Scenario("X2", "饿着肚子挖圆石（边干边吃，不来回抢控制权）", 4 * MINUTE, (a, bot, me) -> {
					bot.getFoodData().setFoodLevel(4);
					give(bot, Items.STONE_PICKAXE, 1);
					give(bot, Items.BREAD, 16);
					return new AcquireTask(me, Items.COBBLESTONE, 8, Mode.NORMAL);
				}, Scenario.has(Items.COBBLESTONE, 8, c -> c.logHas("吃 ") && c.logCount("控制权") <= 60,
						"没吃东西，或者控制权换手超过 60 次")),

				new Scenario("FD1", "受伤，饥饿值 17，只有金苹果（补 4 点，缺 3 点，用上 75%）：吃", 20 * 20, (a, bot, me) -> {
					hungry(bot, 6, 17);
					give(bot, Items.GOLDEN_APPLE, 1);
					return null;
				}, c -> c.count(Items.GOLDEN_APPLE) == 0 ? Scenario.Outcome.pass("吃了") : null),

				new Scenario("FD2", "受伤，饥饿值 16，只有牛排（补 8 点，缺 4 点，只用上 50%）：不吃", 20 * 20, (a, bot, me) -> {
					hungry(bot, 6, 16);
					give(bot, Items.COOKED_BEEF, 1);
					return null;
				}, c -> c.count(Items.COOKED_BEEF) == 0 ? Scenario.Outcome.fail("吃了")
						: c.ticks() > 15 * 20 ? Scenario.Outcome.pass("没吃") : null),

				new Scenario("FD3", "饥饿值 14，牛排（用上 75%）：吃，放着的小面包不动", 20 * 20, (a, bot, me) -> {
					hungry(bot, 20, 14);
					give(bot, Items.BREAD, 1);
					give(bot, Items.COOKED_BEEF, 1);
					return null;
				}, c -> c.count(Items.BREAD) == 0 ? Scenario.Outcome.fail("吃了面包，不是能吃的里最大的")
						: c.count(Items.COOKED_BEEF) == 0 ? Scenario.Outcome.pass("吃了牛排") : null),

				new Scenario("FD4", "饥饿值 16，不受伤：还不饿，不吃", 10 * 20, (a, bot, me) -> {
					hungry(bot, 20, 16);
					give(bot, Items.BREAD, 1);
					return null;
				}, c -> c.count(Items.BREAD) == 0 ? Scenario.Outcome.fail("吃了")
						: c.ticks() > 8 * 20 ? Scenario.Outcome.pass("没吃") : null),

				new Scenario("FD5", "打通石头时饿了：一口气吃完，不被挖方块打断", 4 * MINUTE, (a, bot, me) -> {
					a.set(3, 20, 3, Blocks.DIAMOND_ORE);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.BREAD, 4);
					return new AcquireTask(me, Items.DIAMOND, 1, Mode.NORMAL);
				}, c -> {
					if (c.ticks() == 80) {
						hungry(c.bot(), 20, 10); // by now it's digging
					}
					return c.logCount("吃 ") > 1 ? Scenario.Outcome.fail("吃了 " + c.logCount("吃 ") + " 次才吃完")
							: c.count(Items.DIAMOND) < 1 ? null
							: c.logCount("吃 ") == 1 ? Scenario.Outcome.pass("吃了 1 次") : Scenario.Outcome.fail("一路都没吃");
				}),

				new Scenario("FD7", "打猎时血很低、饥饿值 20（能回血）：不站着等回血，边走边回，接着打（站着会被射程外的远程怪一直射）", MINUTE, (a, bot, me) -> {
					hungry(bot, 6, 20);
					give(bot, Items.IRON_SWORD, 1);
					a.spawn(EntityType.SHEEP, 6, Arena.SURFACE, 3);
					return new AcquireTask(me, Items.MUTTON, 1, Mode.NORMAL);
				}, Scenario.has(Items.MUTTON, 1, c -> !c.logHas("回血"), "站着等回血了"))
		);
	}

	/** HU5's squid, put back if vanilla takes it (see DiveScenes#W70_FAR). */
	private static final net.minecraft.world.entity.Entity[] HU5_SQUID = {null};
	/** HU3: scene ticks when the first and second search ran out of time. */
	private static final int[] HU3_AT = {-1, -1};
	/** HU4: the squid that goes while the way to it is being looked for. */
	private static final net.minecraft.world.entity.Entity[] HU4_GONE = {null};
	private static final Arena[] HU4_ARENA = {null};
}
