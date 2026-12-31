package com.vale.helperbot.test;

import com.vale.helperbot.HelperBot;
import com.vale.helperbot.bot.BotManager;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Runs the test scenes one after another on a dev server, as fast as the server can tick, then
 * writes a report and stops the server. Started by setting the environment variable
 * HELPERBOT_SCENARIOS ("all", or ids / id prefixes separated by commas); see
 * scripts/run-scenarios.ps1, which also makes the superflat test world.
 */
public final class ScenarioRunner {
	/** Scenarios are this far apart (blocks along x), so they never see each other. */
	private static final int SPACING = 1000;
	/** The time of day scenes are at, unless they say otherwise. */
	private static final int DAY = 1000;
	/** Ticks between scenes (bot removed and joined again, chunks settle). */
	private static final int GAP = 20;

	private enum Step {
		WAIT, SETUP, SETTLE, RUN
	}

	private final MinecraftServer server;
	/** The server's own, put back after each scene, however it ends: a scene may change them (E5, FT3). */
	private final int viewDistance;
	private final net.minecraft.world.Difficulty difficulty;
	private final List<Scenario> scenarios;
	private final List<String> rows = new ArrayList<>();
	private final List<String> details = new ArrayList<>();
	private final List<String> perfRows = new ArrayList<>();
	private int index = -1;
	private Step step = Step.WAIT;
	private int ticks;
	private Arena arena;
	private StringBuilder log;
	private int passed;

	private ScenarioRunner(MinecraftServer server, List<Scenario> scenarios) {
		this.server = server;
		this.viewDistance = server.getPlayerList().getViewDistance();
		this.difficulty = server.overworld().getDifficulty();
		this.scenarios = scenarios;
		if (!scenarios.isEmpty()) {
			keepLoaded(0, true);
		}
	}

	/** Which scenes this server was started for; null if it wasn't. */
	static String requested() {
		return System.getenv("HELPERBOT_SCENARIOS");
	}

	public static void startIfRequested(MinecraftServer server) {
		String wanted = requested();
		if (wanted == null || wanted.isBlank()) {
			return;
		}
		List<Scenario> chosen = new ArrayList<>();
		for (Scenario s : Scenarios.all()) {
			if (wanted.equalsIgnoreCase("all")) {
				chosen.add(s);
				continue;
			}
			for (String w : wanted.split(",")) {
				if (!w.isBlank() && s.id().toLowerCase().startsWith(w.trim().toLowerCase())) {
					chosen.add(s);
					break;
				}
			}
		}
		// The retired only by their whole id: a beginning is asked for what still counts (see RetiredScenes).
		for (Scenario s : RetiredScenes.all()) {
			if (java.util.Arrays.stream(wanted.split(",")).anyMatch(w -> w.trim().equalsIgnoreCase(s.id()))) {
				chosen.add(s);
			}
		}
		HelperBot.LOGGER.info("SCENARIOS: running {} of {}", chosen.size(), Scenarios.all().size());
		ServerLevel level = server.overworld();
		level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
		level.setDayTime(DAY);
		level.setWeatherParameters(1_000_000, 0, false, false);
		server.tickRateManager().requestGameToSprint(Integer.MAX_VALUE / 2);
		// Several times over in one go (HELPERBOT_SCENARIO_TIMES), for scenes with chance in them: each time on ground of its own.
		String times = System.getenv("HELPERBOT_SCENARIO_TIMES");
		List<Scenario> once = List.copyOf(chosen);
		for (int i = 1; times != null && i < Integer.parseInt(times); i++) {
			chosen.addAll(once);
		}
		ScenarioRunner runner = new ScenarioRunner(server, chosen);
		// The full record of this run, each line with the scene it's from (see Trace): a fresh one each run.
		java.nio.file.Path trace = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toAbsolutePath().resolve("scenario-trace.jsonl");
		try {
			java.nio.file.Files.deleteIfExists(trace);
		} catch (java.io.IOException ignored) {
			// appended to then
		}
		com.vale.helperbot.trace.Trace.open(server, trace);
		ServerTickEvents.END_SERVER_TICK.register(s -> runner.tick());
	}

	private void tick() {
		if (index >= scenarios.size()) {
			return;
		}
		if (!com.vale.helperbot.game.StructureOdds.ready()) {
			return; // like the bot, which takes no orders before (see StructureOdds)
		}
		ticks++;
		switch (step) {
			case WAIT -> {
				BotManager.remove(server, "换下一个测试场景");
				if (ticks >= GAP) {
					index++;
					if (index >= scenarios.size()) {
						finish();
						return;
					}
					step = Step.SETUP;
					ticks = 0;
				}
			}
			case SETUP -> setup(scenarios.get(index));
			case SETTLE -> settle();
			case RUN -> run(scenarios.get(index));
		}
	}

	private void setup(Scenario s) {
		ServerLevel level = server.overworld();
		BlockPos origin = originOf(index);
		// Blocks and water only tick once a chunk's entities have loaded, off the server thread: at
		// this speed that can be a good part of a scene, with water standing still over a hole.
		if (ticks < LOAD_MAX && !(level.isPositionEntityTicking(origin) && level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(origin)))) {
			return;
		}
		if (index + 1 < scenarios.size()) {
			keepLoaded(index + 1, true); // (its ground is made while this one runs)
		}
		arena = new Arena(level, origin);
		arena.clearMobs(64);
		FakePlayer requester = FakePlayer.get(level);
		requester.teleportTo(level, origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5, Set.of(), 0, 0, true);
		BotPlayer bot = BotManager.spawn(server, requester);
		if (bot == null) {
			record(s, false, "机器人召唤失败");
			return;
		}
		bot.getInventory().clearContent();
		bot.resetAfterDeath();
		log = new StringBuilder();
		BotPlayer.logTap = e -> log.append(e).append('\n');
		HelperBot.LOGGER.info("SCENARIO {} start: {}", s.id(), s.title());
		com.vale.helperbot.trace.Trace.context(s.id());
		com.vale.helperbot.trace.Trace.event(null, "scene.start", "id", s.id(), "title", s.title());
		pending = s.setup().start(arena, bot, requester);
		step = Step.SETTLE;
		ticks = 0;
	}

	/** Chunks loaded around each scene (radius, in chunks). */
	private static final int LOADED = 6;
	/** The task given by the scene's setup, started once the scene has settled. */
	private BotTask pending;

	/** A moment for the scene to settle (blocks updating, water flowing) before the task starts. */
	private void settle() {
		if (ticks < SETTLE) {
			return;
		}
		BotPlayer bot = BotManager.get();
		if (bot != null && pending != null) {
			bot.startTask(pending);
		}
		pending = null;
		step = Step.RUN;
		ticks = 0;
		startedAt = System.nanoTime();
	}

	/** Long enough for a waterfall 20 high to finish forming (water falls a block every 5 ticks). */
	private static final int SETTLE = 120;
	/** Most ticks to wait for a scene's chunks to be ticking (see setup). */
	private static final int LOAD_MAX = 6000;

	private static BlockPos originOf(int which) {
		return new BlockPos((which + 1) * SPACING, Arena.SURFACE, 0);
	}

	/**
	 * The chunks round a scene, till it ends: like those round a player who has been there a while (the bot's
	 * own view only loads over the next few ticks, and the first scan comes sooner).
	 */
	private void keepLoaded(int which, boolean on) {
		BlockPos origin = originOf(which);
		for (int cx = -LOADED; cx <= LOADED; cx++) {
			for (int cz = -LOADED; cz <= LOADED; cz++) {
				server.overworld().setChunkForced((origin.getX() >> 4) + cx, (origin.getZ() >> 4) + cz, on);
			}
		}
	}

	/** A scene may take at most this much real time (it normally runs many times faster than the game). */
	private static final long REAL_TIME_LIMIT = 3 * 60_000_000_000L;
	private long startedAt;

	private void run(Scenario s) {
		BotPlayer bot = BotManager.get();
		if (bot == null || !bot.isAlive()) {
			record(s, false, "机器人死了（" + (bot == null ? "已移除" : bot.getLastDamageSource()) + "）");
			return;
		}
		Scenario.Outcome outcome = s.check().check(new Scenario.Context(arena, bot, ticks, log.toString()));
		if (outcome != null) {
			record(s, outcome.pass(), outcome.reason());
		} else if (System.nanoTime() - startedAt > REAL_TIME_LIMIT) {
			// Ticks that slow mean the bot is doing something heavy every tick (a busy loop): a bug too.
			record(s, false, "现实时间超过 " + REAL_TIME_LIMIT / 60_000_000_000L + " 分钟，只跑了 " + ticks / 20
					+ " 秒游戏时间（每刻约 " + (System.nanoTime() - startedAt) / 1_000_000 / Math.max(1, ticks) + " 毫秒，可能在空转）");
		} else if (ticks >= s.timeout()) {
			record(s, false, "超时（" + s.timeout() / 20 + " 秒游戏时间）；任务：" + (bot.getTask() == null ? "无" : bot.getTask().describe())
					+ "；最后在 " + where(bot));
		}
	}

	/** Where the bot is, relative to the scene, and what it's in: enough to picture where it got stuck. */
	private String where(BotPlayer bot) {
		BlockPos feet = bot.blockPosition();
		var level = bot.level();
		return String.format("场景内 (%.2f, %.2f, %.2f)，脚：%s，头：%s，头顶：%s，气 %d",
				bot.getX() - arena.origin.getX(), bot.getY(), bot.getZ() - arena.origin.getZ(),
				level.getBlockState(feet).getBlock().getName().getString(),
				level.getBlockState(feet.above()).getBlock().getName().getString(),
				level.getBlockState(feet.above(2)).getBlock().getName().getString(), bot.getAirSupply());
	}

	private void record(Scenario s, boolean pass, String reason) {
		if (pass || !s.judged()) {
			passed++;
		}
		if (!s.judged()) {
			reason = (pass ? "（只量）" : "（只量，没过）") + reason;
		}
		String seconds = String.format("%.0f", ticks / 20.0);
		// "Passed" says nothing of how: going up for air every other block passes too.
		int breaths = log == null ? 0 : new Scenario.Context(arena, null, 0, log.toString()).logCount("该换气了");
		rows.add("| " + s.id() + " | " + (pass || !s.judged() ? "✅" : "❌") + " | " + s.title() + " | " + seconds + " 秒 | " + reason
				+ (breaths > 0 ? "（被迫换气 " + breaths + " 次）" : "") + " |");
		BotPlayer measured = BotManager.get();
		if (measured != null) {
			perfRows.add("| " + s.id() + " | " + seconds + " 秒 | " + measured.perf().compact() + " |");
		}
		HelperBot.LOGGER.info("SCENARIO {} {} after {} s: {}", s.id(), pass ? "PASS" : "FAIL", seconds, reason);
		com.vale.helperbot.trace.Trace.event(null, "scene.end", "id", s.id(), "pass", pass, "seconds", seconds, "reason", reason);
		if (!pass && s.judged() && log != null) {
			String[] lines = log.toString().split("\n");
			StringBuilder tail = new StringBuilder("### " + s.id() + " " + s.title() + "\n\n" + reason + "\n\n最后的日志：\n\n```\n");
			for (int i = Math.max(0, lines.length - 40); i < lines.length; i++) {
				tail.append(lines[i]).append('\n');
			}
			details.add(tail.append("```\n").toString());
		}
		if (!pass && log != null) {
			saveFailLog(s, reason, measured);
		}
		BotPlayer.logTap = null;
		server.getPlayerList().setViewDistance(viewDistance);
		server.setDifficulty(difficulty, true);
		server.overworld().setDayTime(DAY);
		keepLoaded(index, false);
		step = Step.WAIT;
		ticks = 0;
	}

	/**
	 * A failed scene's whole log, and what was round the bot when it failed, in a file of its own
	 * (fail-logs/ID-time.log by the report): the report keeps the last 40 lines, and a run again
	 * overwrote the server's log, so a scene that fails now and then was never seen whole (W70, X1).
	 */
	private void saveFailLog(Scenario s, String reason, BotPlayer bot) {
		StringBuilder out = new StringBuilder("# " + s.id() + " " + s.title() + "\n" + reason + "\n");
		if (bot != null) {
			out.append("\n## 失败时机器人周围 8 格内的实体\n");
			out.append(String.format(java.util.Locale.ROOT, "机器人 %.2f, %.2f, %.2f，血 %.1f，饥饿 %d，气 %d，姿势 %s%n", bot.getX(), bot.getY(), bot.getZ(),
					bot.getHealth(), bot.getFoodData().getFoodLevel(), bot.getAirSupply(), bot.getPose()));
			for (net.minecraft.world.entity.Entity e : bot.level().getEntities(bot, bot.getBoundingBox().inflate(8))) {
				out.append(String.format(java.util.Locale.ROOT, "%s %.2f, %.2f, %.2f%n", e.getType().getDescription().getString(), e.getX(), e.getY(), e.getZ()));
			}
		}
		out.append("\n## 这一场的全部日志\n\n").append(log);
		try {
			Path dir = server.getServerDirectory().resolve("fail-logs");
			Files.createDirectories(dir);
			String time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
			Files.writeString(dir.resolve(s.id() + "-" + time + ".log"), out.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			HelperBot.LOGGER.warn("Couldn't save the failed scene's log", e);
		}
	}

	private void finish() {
		server.tickRateManager().stopSprinting();
		StringBuilder report = new StringBuilder("# 测试场景结果\n\n通过 " + passed + " / " + rows.size() + "\n\n");
		report.append("| 编号 | 结果 | 场景 | 用时（游戏时间） | 说明 |\n|---|---|---|---|---|\n");
		rows.forEach(r -> report.append(r).append('\n'));
		report.append('\n');
		// Where the bot's time went in each scene (measuring only; see Perf).
		report.append("## 机器人耗时（每刻平均，主线程）\n\n| 编号 | 时长 | 耗时 |\n|---|---|---|\n");
		perfRows.forEach(r -> report.append(r).append('\n'));
		report.append('\n');
		details.forEach(d -> report.append(d).append('\n'));
		Path file = server.getServerDirectory().resolve("scenario-report.md");
		try {
			Files.writeString(file, report.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			HelperBot.LOGGER.error("Could not write {}", file, e);
		}
		HelperBot.LOGGER.info("SCENARIOS done: {} / {} passed, report in {}", passed, rows.size(), file.toAbsolutePath());
		server.halt(false);
	}
}
