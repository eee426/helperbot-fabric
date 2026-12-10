package com.vale.helperbot.game;

import com.mojang.authlib.GameProfile;
import com.vale.helperbot.HelperBot;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.UUID;

/**
 * A player with no client behind it: made, logged in, kept in step and logged out the way the
 * game's login and connection code would. All of it changes from one game version to the next
 * (the player's constructor, the login cookie, how saved data is read), so it's here and nowhere
 * else.
 */
public final class Players {
	private Players() {
	}

	/** The profile an offline-mode server gives this name. */
	public static GameProfile offlineProfile(String name) {
		return new GameProfile(UUIDUtil.createOfflinePlayerUUID(name), name);
	}

	/** What a client that never said anything about itself counts as (view distance, language...). */
	public static ClientInformation clientDefaults() {
		return ClientInformation.createDefault();
	}

	/** The player's name, as its profile has it. */
	public static String name(Player player) {
		return player.getGameProfile().name();
	}

	/**
	 * Loads what the server saved for this player (inventory, health, food...), which a real client's
	 * login would: without it a player made by hand starts empty, and saves that over its data.
	 */
	public static void loadSaved(MinecraftServer server, ServerPlayer player) {
		try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(player.problemPath(), HelperBot.LOGGER)) {
			server.getPlayerList().loadPlayerData(new NameAndId(player.getGameProfile()))
					.map(tag -> TagValueInput.create(reporter, server.registryAccess(), tag))
					.ifPresent(player::load);
		}
	}

	/** Into the player list, on a connection with no socket (see FakeConnection), and past the "world loaded" handshake. */
	public static void logIn(MinecraftServer server, ServerPlayer player) {
		server.getPlayerList().placeNewPlayer(new FakeConnection(), player,
				new CommonListenerCookie(player.getGameProfile(), 0, player.clientInformation(), false));
	}

	/** Skips the client "world loaded" handshake that a real client would send. */
	public static void markLoaded(ServerPlayer player) {
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
	}

	/** What the connection does for a real client every so often: takes where the player is as its last known place. */
	public static void resetPosition(ServerPlayer player) {
		player.connection.resetPosition();
	}

	/**
	 * Leaves the server the way a client dropping the connection does: the connection told why, then
	 * its disconnection handled, which tells the listener (see FakeConnection#handleDisconnection). It
	 * told the listener itself, round the connection, and what forgets a connection there never ran.
	 */
	public static void logOut(ServerPlayer player, String reason) {
		Connection connection = Internals.connection(player.connection);
		connection.disconnect(new DisconnectionDetails(Component.literal(reason)));
		connection.handleDisconnection();
	}

	/** The /kill kind of damage, as much as its maximum health: no armour, effect or totem stops it. */
	public static void killOutright(ServerPlayer player) {
		player.hurtServer(player.level(), player.damageSources().genericKill(), player.getMaxHealth());
	}

	/** A plain player with no client, logged in, for the test scenes (an impostor, an owner). */
	public static ServerPlayer fake(MinecraftServer server, ServerLevel level, String name) {
		ServerPlayer player = new ServerPlayer(server, level, new GameProfile(UUID.randomUUID(), name), clientDefaults());
		logIn(server, player);
		return player;
	}

	/** An empty bag of the player's shape, belonging to no one's body: for working out with a copy. */
	public static Inventory emptyInventory(Player player) {
		return new Inventory(player, new EntityEquipment());
	}
}
