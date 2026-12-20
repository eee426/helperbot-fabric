package com.vale.helperbot.test;

import com.vale.helperbot.HelperBot;
import com.vale.helperbot.bot.BotManager;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.Sight;
import com.vale.helperbot.path.*;
import com.vale.helperbot.rules.Estimates;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Debugging: the whole searches of a soak's trace again, on its own saved world (HELPERBOT_REPLAY: the list's file). */
public final class Replay {
	private static final int MAX = Integer.parseInt(System.getenv().getOrDefault("HELPERBOT_MAX", "1000000"));

	private Replay() {
	}

	public static void startIfRequested(MinecraftServer server) {
		String file = System.getenv("HELPERBOT_REPLAY");
		if (file == null) {
			return;
		}
		boolean[] ran = {false};
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> {
			if (!ran[0] && s.getTickCount() > 20) {
				ran[0] = true;
				try {
					for (String line : Files.readAllLines(Path.of(file))) {
						one(s, line.trim().split(" "));
					}
				} catch (Exception e) {
					HelperBot.LOGGER.error("REPLAY failed", e);
				}
				s.halt(false);
			}
		});
	}

	private static int n(String s) {
		return Integer.parseInt(s);
	}

	private static void one(MinecraftServer server, String[] a) {
		ServerLevel level = server.overworld();
		BlockPos from = new BlockPos(n(a[1]), n(a[2]), n(a[3])), to = new BlockPos(n(a[5]), n(a[6]), n(a[7]));
		double floor = Double.parseDouble(a[4]);
		var limits = new LocalPathfinder.Limits(n(a[8]), n(a[9]), n(a[10]), MAX);
		int r = n(a[8]) + 48;
		for (int cx = (from.getX() - r) >> 4; cx <= (from.getX() + r) >> 4; cx++) {
			for (int cz = (from.getZ() - r) >> 4; cz <= (from.getZ() + r) >> 4; cz++) {
				level.setChunkForced(cx, cz, true);
				level.getChunk(cx, cz);
			}
		}
		FakePlayer me = FakePlayer.get(level);
		me.teleportTo(level, from.getX() + 0.5, floor, from.getZ() + 0.5, Set.of(), 0, 0, true);
		BotPlayer bot = BotManager.spawn(server, me);
		bot.resetAfterDeath();
		bot.teleportTo(level, from.getX() + 0.5, floor, from.getZ() + 0.5, Set.of(), 0, 0, true);
		bot.getInventory().clearContent();
		for (String it : a[12].split(",")) {
			String[] kv = it.split("=");
			int left = n(kv[1]);
			while (left > 0) {
				ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(kv[0])));
				stack.setCount(Math.min(left, stack.getMaxStackSize()));
				left -= stack.getCount();
				bot.getInventory().add(stack);
			}
		}
		var squid = EntityType.GLOW_SQUID.create(level, EntitySpawnReason.COMMAND);
		squid.setPos(to.getX() + 0.5, to.getY(), to.getZ() + 0.5);
		PathGoal goal = Sight.attackSpot(bot, squid);
		var world = Snapshot.around(level, from, limits, true);
		var full = Air.profile(bot, true, Estimates.Hunt.FIGHT_UNDERWATER_TICKS, Air.sprintBlocks(bot));
		var air = new Air.Profile(n(a[11]), full.full(), true, full.workTicks(), full.refill(), full.sprintBlocks());
		long t = System.nanoTime();
		var search = new LocalPathfinder(world, bot.getInventory(), Mode.NORMAL, Mode.NORMAL.maxDropFor(bot.getHealth()), from, floor,
				goal, to, false, limits, Avoided.NONE, air, LocalPathfinder.NO_ROUTE, true, null, false);
		while (!search.step(1_000_000_000L)) {
			// to the end
		}
		var res = search.result();
		HelperBot.LOGGER.info("REPLAY {} {} -> {} full {} blocks {} {} steps {} cost {} nodes {} limit {} start {} ms {} map {} info {}", a[0], from.toShortString(), to.toShortString(),
				full.full(), BuildingBlocks.count(bot.getInventory()), res.reachesGoal() ? "FOUND" : "NONE", res.steps().size(), Math.round(search.cost()), search.nodes(),
				search.nodes() >= MAX, Math.round(search.startEstimate()), (System.nanoTime() - t) / 1_000_000, Math.round(search.mapMillis()), info(search));
		StringBuilder way = new StringBuilder();
		double waits = 0;
		for (int i = 0; i < res.steps().size(); i++) {
			var st = res.steps().get(i);
			if (st.type() == PathStep.Type.WAIT) {
				waits += res.ticks().get(i);
			}
			if (i % 12 == 0 || st.type() == PathStep.Type.WAIT || i == res.steps().size() - 1) {
				way.append(st.type().name(), 0, 2).append(st.to().toShortString().replace(" ", "")).append(st.toBreak().isEmpty() ? "" : "x" + st.toBreak().size()).append("@").append(Math.round(res.ticks().get(i))).append(" ");
			}
		}
		HelperBot.LOGGER.info("REPLAY way waits {} digs {}: {}", Math.round(waits), res.steps().stream().mapToInt(x -> x.toBreak().size()).sum(), way);
		Runtime rt = Runtime.getRuntime();
		HelperBot.LOGGER.info("REPLAY heap {} of {} MB", (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20);
		if (!res.reachesGoal()) {
			HelperBot.LOGGER.info("REPLAY diag {}", search.diagnose());
		}
	}

	private static Object info(LocalPathfinder search) {
		var m = search.traceEnd();
		m.remove("path");
		return m;
	}
}
