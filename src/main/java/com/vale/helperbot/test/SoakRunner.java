package com.vale.helperbot.test;

import com.vale.helperbot.HelperBot;
import com.vale.helperbot.bot.BotManager;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.path.Mode;
import com.vale.helperbot.task.AcquireTask;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * A long run in a real world (a normal seed, nothing set up): the bot is given one order after
 * another from {@code soak-tasks.txt} in the server's folder, and whatever goes wrong on the way is
 * written down with the blocks around it, to turn into a test scene (see Arena#paste). Started by
 * the environment variable HELPERBOT_SOAK; see scripts/run-soak.ps1, which makes the folders.
 *
 * <p>Fast, but never ahead of what runs on its own time: the game sprints only while the chunks
 * around the bot are loaded and ticking, and otherwise ticks at the normal rate until they are (a
 * furnace in a chunk still loading sat cold at sprint speed). The bot's background searches get a
 * real tick's time per tick, as in the test scenes (see PathJob#paceForTests).
 *
 * <p>What it isn't testing is kept out of the way (the player's choice): food is kept full, items
 * stay with it, and killed by a monster it comes back where it fell, on the same order, as if
 * nothing happened: more than {@link #MOB_DEATHS} of those within a minute and the order counts as
 * failed (it would be stuck there). Any other death (drowning, falling, lava...) fails the order.
 *
 * <p>Everything goes into {@code soak/} next to the world: report.md, events.log, captures/.
 */
public final class SoakRunner {
	/** Chunks each way around the bot that must be ticking before it sprints. */
	private static final int READY_CHUNKS = 3;
	/** Default time for one order (game ticks): an hour. */
	private static final int DEFAULT_LIMIT = 20 * 60 * 60;
	/** A line of trouble seen this often within LOOP_WINDOW: going round in circles. */
	private static final int LOOP_REPEATS = 6;
	private static final int LOOP_WINDOW = 20 * 60 * 10;
	/** Moved less than this in STUCK_TICKS while on an order: stuck, maybe (or waiting for spawns). */
	private static final double STUCK_BLOCKS = 4;
	private static final int STUCK_TICKS = 20 * 60 * 5;
	/** Most captures of one kind for one order. */
	private static final int CAPTURES_PER_KIND = 2;
	/** Blocks around the bot in a capture. */
	private static final int CAPTURE_XZ = 40, CAPTURE_DOWN = 24, CAPTURE_UP = 40;
	/** Killed by monsters more than this often within MOB_DEATH_WINDOW: the order failed. */
	private static final int MOB_DEATHS = 5;
	private static final int MOB_DEATH_WINDOW = 20 * 60;
	/** How often its state is written down, for when it's gone (see state). */
	private static final int STATE_EVERY = 10;
	/** The kinds of log line that mean trouble when they keep coming (see onLog). */
	private static final Pattern TROUBLE = Pattern.compile("找不到路|到不了|失败|放弃|该换气了|卡住|走不通");

	private record Order(Item item, int count, int limit) {
		String name() {
			return BuiltInRegistries.ITEM.getKey(item) + " ×" + count;
		}
	}

	private final MinecraftServer server;
	private final List<Order> orders;
	private final Path out;
	private final long startedNanos = System.nanoTime();
	private FakePlayer requester;
	private int index = -1;
	private int ticks;
	private int orderTicks;
	private long orderNanos;
	private int deaths;
	private int respawnIn = -1;
	private final List<String> rows = new ArrayList<>();
	private final List<String> events = new ArrayList<>();
	private final Map<String, Integer> captured = new HashMap<>();
	private final ArrayDeque<long[]> recent = new ArrayDeque<>();
	private final Map<String, ArrayDeque<Integer>> trouble = new HashMap<>();
	private final ArrayDeque<String> tail = new ArrayDeque<>();
	private BlockPos lastPos;
	private BlockPos stuckFrom;
	private int stuckSince;
	private int sprintTicks, normalTicks;
	private int breathsAtStart;
	private int breaths;
	private int captures;
	/** Order ticks of the deaths to monsters in this order. */
	private final ArrayDeque<Integer> mobDeaths = new ArrayDeque<>();
	private int mobDeathsTotal;
	/** Health, food, air and bag a moment ago: once it's dead, the bot can't be asked. */
	private String state = "";
	/** The order failed in a way only seen as it happened (see allowDeath): ended at the next tick. */
	private String failNow;

	private SoakRunner(MinecraftServer server, List<Order> orders, Path out) {
		this.server = server;
		this.orders = orders;
		this.out = out;
	}

	public static void startIfRequested(MinecraftServer server) {
		if (System.getenv("HELPERBOT_SOAK") == null) {
			return;
		}
		Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toAbsolutePath();
		Path out = dir.resolve("soak");
		List<Order> orders = new ArrayList<>();
		try {
			Files.createDirectories(out.resolve("captures"));
			for (String line : Files.readAllLines(dir.resolve("soak-tasks.txt"), StandardCharsets.UTF_8)) {
				String l = line.strip();
				if (l.isEmpty() || l.startsWith("#")) {
					continue;
				}
				String[] p = l.split("\\s+");
				Item item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(p[0])).orElseThrow(() -> new IllegalArgumentException("没有这个物品：" + p[0]));
				int count = p.length > 1 ? Integer.parseInt(p[1]) : 1;
				int limit = p.length > 2 ? Integer.parseInt(p[2]) * 20 * 60 : DEFAULT_LIMIT;
				orders.add(new Order(item, count, limit));
			}
		} catch (IOException | RuntimeException e) {
			HelperBot.LOGGER.error("SOAK: can't read soak-tasks.txt: {}", e.toString());
			return;
		}
		SoakRunner runner = new SoakRunner(server, orders, out);
		com.vale.helperbot.trace.Trace.open(server, out.resolve("trace.jsonl"));
		BotPlayer.logTap = runner::onLog;
		server.overworld().getGameRules().set(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY, true, server);
		net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.ALLOW_DEATH.register(runner::allowDeath);
		ServerTickEvents.END_SERVER_TICK.register(s -> runner.tick());
		runner.event("开始：" + orders.size() + " 个任务，种子 " + server.overworld().getSeed() + (REALTIME ? "，不加速" : "，加速"));
	}

	private void tick() {
		if (index >= orders.size()) {
			return;
		}
		if (!com.vale.helperbot.game.StructureOdds.ready()) {
			return; // like the bot, which takes no orders before (see StructureOdds)
		}
		ticks++;
		ServerLevel level = server.overworld();
		if (requester == null) {
			requester = FakePlayer.get(level);
			BlockPos spawn = level.getRespawnData().pos();
			level.getChunk(spawn.getX() >> 4, spawn.getZ() >> 4); // loaded now, or its height reads as the bottom of the world
			int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, spawn.getX(), spawn.getZ());
			requester.teleportTo(level, spawn.getX() + 0.5, y, spawn.getZ() + 0.5, Set.of(), 0, 0, true);
			event("出生点 " + spawn.getX() + ", " + y + ", " + spawn.getZ());
			respawnIn = 0;
		}
		BotPlayer bot = BotManager.get();
		pace(bot);
		if (respawnIn >= 0) {
			if (respawnIn-- > 0) {
				return;
			}
			respawnIn = -1;
			bot = BotManager.spawn(server, requester);
			if (bot == null) {
				event("召唤失败，停止");
				finish();
				return;
			}
			// (After a death that wasn't a monster's: that order is over; on with the next, with its bag.)
			next(bot);
			return;
		}
		if (bot == null) {
			// Died of something other than a monster (it leaves the world then, see BotPlayer#die):
			// written down as it happened (see allowDeath).
			endOrder(failNow != null ? failNow : "死亡");
			failNow = null;
			respawnIn = 100;
			return;
		}
		orderTicks++;
		lastPos = bot.blockPosition();
		// Not what's being tested: kept full (the player's choice), so it never goes off for food.
		bot.getFoodData().setFoodLevel(20);
		bot.getFoodData().setSaturation(5.0f);
		if (orderTicks % STATE_EVERY == 0) {
			state = state(bot);
		}
		if (failNow != null) {
			bot.cancelTask();
			endOrder(failNow);
			failNow = null;
			next(bot);
			return;
		}
		if (bot.getTask() == null) {
			BotTask.Status s = bot.lastTaskStatus();
			endOrder(s == null ? "?" : s == BotTask.Status.DONE ? "完成" : s.name());
			next(bot);
			return;
		}
		Order order = orders.get(index);
		if (orderTicks >= order.limit()) {
			event("超时：" + order.name() + "（" + order.limit() / 1200 + " 分钟）");
			capture("超时", bot.blockPosition(), bot);
			bot.cancelTask();
			endOrder("超时");
			next(bot);
			return;
		}
		watchStuck(bot);
		if (orderTicks % 1200 == 0) {
			event(String.format("状态：%s 第 %d 分钟，有 %d 个；%s", order.name(), orderTicks / 1200,
					bot.getInventory().countItem(order.item()), state(bot)));
			writeReport(); // (while it runs too: how fast, how much of it waiting on chunks)
		}
	}

	/**
	 * Its death, before it happens (Fabric's ALLOW_DEATH): to a monster it doesn't die, it's back on
	 * full health where it stands, with everything, on the same order; too often in a minute and
	 * the order fails. Anything else, it dies, and the order fails.
	 */
	private boolean allowDeath(net.minecraft.world.entity.LivingEntity entity, net.minecraft.world.damagesource.DamageSource source, float amount) {
		if (!(entity instanceof BotPlayer bot) || index < 0 || index >= orders.size()) {
			return true;
		}
		String cause = source.getLocalizedDeathMessage(bot).getString();
		boolean monster = source.getEntity() instanceof net.minecraft.world.entity.monster.Enemy;
		deaths++;
		String before = state;
		if (!monster) {
			event("死亡（不是怪打的，算失败）：" + cause + "；半秒前 " + before);
			capture("死亡", bot.blockPosition(), bot);
			failNow = "死亡：" + cause;
			return true;
		}
		mobDeathsTotal++;
		mobDeaths.addLast(orderTicks);
		while (!mobDeaths.isEmpty() && mobDeaths.peekFirst() < orderTicks - MOB_DEATH_WINDOW) {
			mobDeaths.removeFirst();
		}
		event("被怪打死，原地复活：" + cause + "（这个任务一分钟内第 " + mobDeaths.size() + " 次）；半秒前 " + before);
		capture("被怪打死", bot.blockPosition(), bot);
		bot.setHealth(bot.getMaxHealth());
		if (mobDeaths.size() > MOB_DEATHS) {
			event("一分钟内被怪打死超过 " + MOB_DEATHS + " 次，算失败");
			failNow = "一分钟内被怪打死 " + mobDeaths.size() + " 次";
		}
		return false;
	}

	/**
	 * At the start of every order, a diamond pickaxe (Efficiency V) and a netherite sword if it hasn't
	 * one (the player's choice): what's tested is getting the thing, not making the tools first.
	 * Without them it dug down to glow squid by hand, a block every seven seconds.
	 */
	private static void kit(BotPlayer bot) {
		var inv = bot.getInventory();
		if (inv.countItem(net.minecraft.world.item.Items.DIAMOND_PICKAXE) == 0) {
			ItemStack pick = new ItemStack(net.minecraft.world.item.Items.DIAMOND_PICKAXE);
			var efficiency = bot.level().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
					.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY);
			pick.enchant(efficiency, 5);
			inv.add(pick);
		}
		if (inv.countItem(net.minecraft.world.item.Items.NETHERITE_SWORD) == 0) {
			inv.add(new ItemStack(net.minecraft.world.item.Items.NETHERITE_SWORD));
		}
	}

	/** Health, food, air, where, and the bag, in a line. */
	private static String state(BotPlayer bot) {
		StringBuilder s = new StringBuilder(String.format("血 %.1f，饥饿 %d，气 %d，在 %s，背包：", bot.getHealth(),
				bot.getFoodData().getFoodLevel(), bot.getAirSupply(), bot.blockPosition().toShortString()));
		var inv = bot.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty()) {
				s.append(BuiltInRegistries.ITEM.getKey(st.getItem()).getPath()).append('×').append(st.getCount()).append(' ');
			}
		}
		return s.toString().strip();
	}

	/** At the normal rate throughout (HELPERBOT_SOAK_REALTIME): to check that sprinting changes nothing. */
	private static final boolean REALTIME = System.getenv("HELPERBOT_SOAK_REALTIME") != null;

	/** Sprint while the bot's chunks are all there, else the normal rate until they are. */
	private void pace(BotPlayer bot) {
		boolean ready = !REALTIME && bot != null && ready(bot);
		var rate = server.tickRateManager();
		if (ready && !rate.isSprinting()) {
			rate.requestGameToSprint(Integer.MAX_VALUE / 2);
		} else if (!ready && rate.isSprinting()) {
			rate.stopSprinting();
		}
		if (rate.isSprinting()) {
			sprintTicks++;
		} else {
			normalTicks++;
		}
	}

	private static boolean ready(BotPlayer bot) {
		ServerLevel level = bot.level();
		int cx = bot.blockPosition().getX() >> 4, cz = bot.blockPosition().getZ() >> 4;
		for (int dx = -READY_CHUNKS; dx <= READY_CHUNKS; dx++) {
			for (int dz = -READY_CHUNKS; dz <= READY_CHUNKS; dz++) {
				BlockPos p = new BlockPos(((cx + dx) << 4) + 8, bot.getBlockY(), ((cz + dz) << 4) + 8);
				if (!level.isPositionEntityTicking(p) || !level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(cx + dx, cz + dz))) {
					return false;
				}
			}
		}
		return true;
	}

	private void watchStuck(BotPlayer bot) {
		BlockPos p = bot.blockPosition();
		if (stuckFrom == null || p.distSqr(stuckFrom) > STUCK_BLOCKS * STUCK_BLOCKS) {
			stuckFrom = p;
			stuckSince = orderTicks;
			return;
		}
		if (orderTicks - stuckSince >= STUCK_TICKS) {
			event("疑似卡住：" + STUCK_TICKS / 1200 + " 分钟没离开 " + stuckFrom.toShortString() + " 附近（也可能在等刷新）");
			capture("卡住", p, bot);
			stuckSince = orderTicks;
		}
	}

	private void next(BotPlayer bot) {
		index++;
		if (index >= orders.size()) {
			finish();
			return;
		}
		Order order = orders.get(index);
		orderTicks = 0;
		orderNanos = System.nanoTime();
		stuckFrom = null;
		trouble.clear();
		captured.clear();
		mobDeaths.clear();
		breathsAtStart = breaths;
		kit(bot);
		event("任务 " + (index + 1) + "/" + orders.size() + "：" + order.name() + "，背包里已有 " + bot.getInventory().countItem(order.item()));
		bot.startTask(new AcquireTask(requester, order.item(), order.count(), Mode.NORMAL));
	}

	private void endOrder(String result) {
		Order order = orders.get(index);
		BotPlayer bot = BotManager.get();
		int have = bot == null ? -1 : bot.getInventory().countItem(order.item());
		double game = orderTicks / 20.0 / 60;
		double real = (System.nanoTime() - orderNanos) / 1e9 / 60;
		rows.add(String.format("| %d | %s | %s | %s | %.1f | %.1f | %d |", index + 1, order.name(), result, have < 0 ? "?" : String.valueOf(have),
				game, real, breaths - breathsAtStart));
		event("结束：" + order.name() + " → " + result + String.format("（游戏 %.1f 分钟，真实 %.1f 分钟）", game, real));
		writeReport();
	}

	private void finish() {
		index = orders.size();
		event("全部做完，关服");
		writeReport();
		server.tickRateManager().stopSprinting();
		server.halt(false);
	}

	/** Every line the bot logs passes here (see BotPlayer#logTap). */
	private void onLog(String line) {
		tail.addLast(line);
		while (tail.size() > 400) {
			tail.removeFirst();
		}
		if (line.contains("换好气了")) {
			breaths++;
		}
		if (index < 0 || index >= orders.size() || !TROUBLE.matcher(line).find()) {
			return;
		}
		// The same trouble again and again, numbers that wander (time, breath) aside.
		String key = line.replaceAll("\\d+\\.\\d+", "#").replaceAll("实际 \\d+ 刻", "").replaceAll("还能撑 \\d+ 秒", "");
		ArrayDeque<Integer> seen = trouble.computeIfAbsent(key, k -> new ArrayDeque<>());
		seen.addLast(orderTicks);
		while (!seen.isEmpty() && seen.peekFirst() < orderTicks - LOOP_WINDOW) {
			seen.removeFirst();
		}
		if (seen.size() == LOOP_REPEATS) {
			BotPlayer bot = BotManager.get();
			event("疑似转圈：10 分钟内 " + LOOP_REPEATS + " 次“" + line + "”");
			if (bot != null) {
				capture("转圈", bot.blockPosition(), bot);
			}
		}
	}

	private void event(String text) {
		String line = String.format("[%s 游戏第 %d 刻] %s", java.time.LocalTime.now().withNano(0), ticks, text);
		events.add(line);
		HelperBot.LOGGER.info("SOAK {}", line);
		com.vale.helperbot.trace.Trace.event(null, "soak", "text", text);
		try {
			Files.writeString(out.resolve("events.log"), line + "\n", StandardCharsets.UTF_8,
					java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
		} catch (IOException e) {
			HelperBot.LOGGER.warn("SOAK: can't write events.log: {}", e.toString());
		}
	}

	/**
	 * The blocks around {@code at}, in the format Arena#paste reads (x, z and heights as they are
	 * here), with the world-generation ground of each column and what the bot had and was doing.
	 */
	private void capture(String kind, BlockPos at, BotPlayer bot) {
		int n = captured.merge(kind, 1, Integer::sum);
		if (n > CAPTURES_PER_KIND) {
			return;
		}
		ServerLevel level = server.overworld();
		String name = String.format("%02d-%s-%d", ++captures, kind, index + 1);
		int x0 = at.getX() - CAPTURE_XZ, z0 = at.getZ() - CAPTURE_XZ;
		// (Clamped both ways: it may have died out of the world, under the bottom.)
		int y0 = Math.clamp(at.getY() - CAPTURE_DOWN, level.getMinY(), level.getMaxY());
		int y1 = Math.clamp(at.getY() + CAPTURE_UP, y0, level.getMaxY());
		int sx = 2 * CAPTURE_XZ + 1, sy = y1 - y0 + 1, sz = 2 * CAPTURE_XZ + 1;
		Path dir = out.resolve("captures");
		try {
			SceneExport.write(level, x0, y0, z0, sx, sy, sz, dir.resolve(name + ".bin"));
		} catch (IOException e) {
			event("存现场失败：" + e);
			return;
		}
		StringBuilder meta = new StringBuilder();
		meta.append("种类：").append(kind).append('\n');
		meta.append("任务：").append(orders.get(index).name()).append("（第 ").append(index + 1).append(" 个，第 ").append(orderTicks / 1200).append(" 分钟）\n");
		meta.append("种子：").append(level.getSeed()).append('\n');
		meta.append("位置：").append(at.toShortString()).append('\n');
		meta.append("地形范围：x ").append(x0).append("..").append(x0 + sx - 1).append("，y ").append(y0).append("..").append(y1)
				.append("，z ").append(z0).append("..").append(z0 + sz - 1).append('\n');
		// Where it was going too, when that's off the box: what went wrong is often there (a target in a
		// sealed cave), not where it stood.
		BlockPos target = bot != null ? bot.movement().target() : null;
		if (target != null && Math.max(Math.abs(target.getX() - at.getX()), Math.abs(target.getZ() - at.getZ())) > CAPTURE_XZ) {
			int tx0 = target.getX() - CAPTURE_XZ, tz0 = target.getZ() - CAPTURE_XZ;
			int ty0 = Math.clamp(target.getY() - CAPTURE_DOWN, level.getMinY(), level.getMaxY());
			int ty1 = Math.clamp(target.getY() + CAPTURE_UP, ty0, level.getMaxY());
			try {
				SceneExport.write(level, tx0, ty0, tz0, sx, ty1 - ty0 + 1, sz, dir.resolve(name + "-target.bin"));
				meta.append("目标：").append(target.toShortString()).append("（地形另存在 ").append(name).append("-target.bin：x ").append(tx0).append("..")
						.append(tx0 + sx - 1).append("，y ").append(ty0).append("..").append(ty1).append("，z ").append(tz0).append("..").append(tz0 + sz - 1).append("）\n");
			} catch (IOException e) {
				meta.append("目标：").append(target.toShortString()).append("（地形没存下：").append(e).append("）\n");
			}
		} else if (target != null) {
			meta.append("目标：").append(target.toShortString()).append("（在上面的范围里）\n");
		}
		meta.append("现在：").append(bot != null ? state(bot) : "（已经不在了）").append('\n');
		meta.append("半秒前：").append(state).append('\n');
		// World generation's ground of each column (what the search reads, see Worlds#groundY): the
		// test world's is the flat one's, so a scene needs these to weigh things as the game did.
		meta.append("世界生成的地面高度（每行一个 z，从 x ").append(x0).append(" 起，每 4 格一个）：\n");
		for (int z = 0; z < sz; z += 4) {
			StringBuilder row = new StringBuilder();
			for (int x = 0; x < sx; x += 4) {
				row.append(com.vale.helperbot.path.Worlds.groundY(level, x0 + x, z0 + z)).append(' ');
			}
			meta.append(z0 + z).append(": ").append(row.toString().strip()).append('\n');
		}
		meta.append("\n最近的日志：\n");
		for (String l : tail) {
			meta.append(l).append('\n');
		}
		try {
			Files.writeString(dir.resolve(name + ".txt"), meta.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			event("存现场说明失败：" + e);
		}
		event("存了现场：captures/" + name + "（.bin 地形、.txt 说明）");
	}

	private void writeReport() {
		double real = (System.nanoTime() - startedNanos) / 1e9;
		StringBuilder s = new StringBuilder("# 实测报告\n\n");
		s.append("种子 ").append(server.overworld().getSeed()).append("；死了 ").append(deaths).append(" 次（其中被怪打死、原地复活 ")
				.append(mobDeathsTotal).append(" 次）；存了 ").append(captures).append(" 份现场；饥饿一直保持满的，死了不掉东西\n\n");
		s.append(String.format("游戏时间 %.1f 分钟，真实时间 %.1f 分钟，平均快 %.1f 倍（加速的刻 %d，等区块的刻 %d）%n%n",
				ticks / 1200.0, real / 60, real > 0 ? ticks / 20.0 / real : 0, sprintTicks, normalTicks));
		s.append("| # | 任务 | 结果 | 结束时背包里有 | 游戏分钟 | 真实分钟 | 换气次数 |\n|---|---|---|---|---|---|---|\n");
		for (String r : rows) {
			s.append(r).append('\n');
		}
		s.append("\n## 事件\n\n");
		for (String e : events) {
			s.append("- ").append(e).append('\n');
		}
		try {
			Files.writeString(out.resolve("report.md"), s.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			HelperBot.LOGGER.warn("SOAK: can't write report.md: {}", e.toString());
		}
	}
}
