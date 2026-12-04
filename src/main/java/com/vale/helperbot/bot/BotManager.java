package com.vale.helperbot.bot;

import com.vale.helperbot.game.Players;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;

/** Owns the single global bot (multiple bots are a later phase). */
public final class BotManager {
	public static final String BOT_NAME = "HelperBot";

	private static BotPlayer bot;

	private BotManager() {
	}

	public static BotPlayer get() {
		return bot != null && !bot.isRemoved() ? bot : null;
	}

	public static BotPlayer spawn(MinecraftServer server, ServerPlayer near) {
		BotPlayer existing = get();
		if (existing != null) {
			return existing;
		}
		if (server.getPlayerList().getPlayerByName(BOT_NAME) != null) {
			return null;
		}
		BotPlayer created = new BotPlayer(server, near.level(), Players.offlineProfile(BOT_NAME));
		// A real client's saved data is loaded during login, which the bot skips: without it the
		// bot spawns empty and then saves that over its old data when it leaves.
		Players.loadSaved(server, created);
		if (created.getHealth() <= 0) {
			created.resetAfterDeath(); // saved while dead: come back like a respawned player
		}
		Players.logIn(server, created);
		Players.markLoaded(created);
		created.teleportTo(near.level(), near.getX(), near.getY(), near.getZ(), Set.of(), near.getYRot(), 0, true);
		created.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
		bot = created;
		return created;
	}

	public static void remove(MinecraftServer server, String reason) {
		BotPlayer current = get();
		if (current == null) {
			return;
		}
		current.cancelTask();
		bot = null;
		Players.logOut(current, reason);
		server.getPlayerList().broadcastSystemMessage(Component.literal("[" + BOT_NAME + "] " + reason), false);
	}
}
