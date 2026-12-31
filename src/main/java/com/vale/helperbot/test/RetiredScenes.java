package com.vale.helperbot.test;

import com.vale.helperbot.path.LocalPathfinder;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.task.AcquireTask;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

import static com.vale.helperbot.test.SceneKit.*;

/**
 * Scenes no longer run: whatever the bot does they pass, or another asks the very same. Kept as they were, to
 * be looked up or run again by their whole id ({@code scripts\run-scenarios.ps1 TE6}); "all" and the beginning
 * of an id leave them out (see ScenarioRunner). Why each is here, and what stands in for it, is in
 * docs/tests/RETIRED_SCENES.md. Their ids aren't given out again.
 */
final class RetiredScenes {
	private RetiredScenes() {
	}

	static List<Scenario> all() {
		return List.of(
				WalkScenes.pit("ST9", "坑底是缠根泥土，要做铁镐（要放工作台）", Blocks.ROOTED_DIRT, 8),
				WalkScenes.pit("ST10", "坑底是灰化土，要做铁镐（要放工作台）", Blocks.PODZOL, 8),

				// The player's world itself: run with -Seed -8287987321081270424 (新的世界 (2)), whose Nether this
				// is, block for block as generated. From where the player found it (a fortress, by the log)
				// towards the next one, with no blocks to build with.
				new Scenario("NE5", "玩家的地狱（种子 -8287987321081270424）：从第一个要塞 -512, 51, 304 去 80, 16，身上没方块：不在悬崖边来回走", 5 * MINUTE, (a, bot, me) -> {
					if (a.level.getSeed() != PLAYER_SEED) {
						return null; // another Nether: nothing to rebuild (see the check)
					}
					net.minecraft.server.level.ServerLevel nether = a.level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
					bot.teleportTo(nether, -511.5, 51.5, 304.5, Set.of(), 0, 0, true);
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 20 * 600));
					bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, 20 * 600, 4));
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.IRON_SWORD, 1);
					give(bot, Items.BREAD, 16);
					return farTrip(new BlockPos(80, 38, 16), Mode.AGGRESSIVE);
				}, c -> {
					if (c.arena().level.getSeed() != PLAYER_SEED) {
						return Scenario.Outcome.pass("跳过：要用 -Seed " + PLAYER_SEED + " 跑才是玩家那个地狱");
					}
					int widest = c.logCount("±64 格，先走一段");
					BlockPos p = c.bot().blockPosition();
					double gone = Math.sqrt(Math.pow(-512 - 80, 2) + Math.pow(304 - 16, 2))
							- Math.sqrt(Math.pow(p.getX() - 80, 2) + Math.pow(p.getZ() - 16, 2));
					String seen = String.format(java.util.Locale.ROOT, "最大窗口的半截路线 %d 次，在 %s %s，朝目标走近了 %.0f 格，用了 %d 秒",
							widest, c.bot().level().dimension().identifier().getPath(), p.toShortString(), gone, c.ticks() / 20);
					if (!c.bot().isAlive()) {
						return Scenario.Outcome.fail("死了；" + seen);
					}
					if (gone > 250) {
						return Scenario.Outcome.pass("走出去了；" + seen);
					}
					if (widest >= 8 && gone < 30) {
						return Scenario.Outcome.fail("在原地来回走；" + seen);
					}
					return c.ended() ? Scenario.Outcome.pass("停下来说明了原因（" + c.bot().lastTaskStatus() + "）；" + seen) : null;
				}),

				new Scenario("TE6", "尺子：WB5 那块水洞的原样地形，从气孔去北边 70 多格外（到那一列 16 格内）：整片看得见的一次搜索，和水下第一档的小范围（只量估计）", 20, (a, bot, me) -> {
					if (!a.paste("glow-squid-pocket.bin", 399, -246, WB5_DY)) {
						throw new IllegalStateException("没有地形文件 scenes/glow-squid-pocket.bin");
					}
					teleport(bot, a, 403 - 399, 1 + WB5_DY, -253 + 246);
					give(bot, Items.IRON_PICKAXE, 1);
					give(bot, Items.COBBLESTONE, 64);
					hungry(bot, 20, 6);
					return null;
				}, c -> {
					BlockPos far = c.arena().at(380 - 399, WB5_DY, -177 + 246);
					com.vale.helperbot.path.PathGoal near = (w, p, floor) -> {
						double dx = p.getX() - far.getX(), dz = p.getZ() - far.getZ();
						return dx * dx + dz * dz <= 16 * 16;
					};
					// Only reported: from the pocket no one search gets there (it's out only after a breath).
					return KernelScenes.ruler(c, far, true, near, false, 0, new LocalPathfinder.Limits(80, 70, 30, Budgets.Route.WAY_NODES),
							LocalPathfinder.WATER_LEVELS[0]);
				}),

				new Scenario("FD6", "打猎时血很低，手里的吃的用不上：不站着等回血，接着打", 2 * MINUTE, (a, bot, me) -> {
					hungry(bot, 6, 16);
					give(bot, Items.COOKED_BEEF, 1);
					give(bot, Items.IRON_SWORD, 1);
					a.spawn(EntityType.SHEEP, 6, Arena.SURFACE, 3);
					return new AcquireTask(me, Items.MUTTON, 1, Mode.NORMAL);
				}, Scenario.has(Items.MUTTON, 1, c -> !c.logHas("回血"), "站着等回血了"))
		);
	}

	/** The seed of the player's world 新的世界 (2), whose Nether NE5 walks (2026-11-09 log). */
	private static final long PLAYER_SEED = -8287987321081270424L;
}
