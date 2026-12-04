package com.vale.helperbot.game;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * What a client's hand sends the server, sent for the bot: start, finish or give up breaking a
 * block, use what's held on a block or in the air, show the crack. The server checks each as it
 * would a player's. The actions' names and arguments are the game's and change between versions.
 */
public final class Hand {
	private Hand() {
	}

	public static void startBreaking(ServerPlayer player, BlockPos pos, Direction face) {
		player.gameMode.handleBlockBreakAction(pos, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
				face, player.level().getMaxY(), 0);
	}

	public static void finishBreaking(ServerPlayer player, BlockPos pos, Direction face) {
		player.gameMode.handleBlockBreakAction(pos, ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
				face, player.level().getMaxY(), 0);
	}

	public static void abortBreaking(ServerPlayer player, BlockPos pos) {
		player.gameMode.handleBlockBreakAction(pos, ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK,
				Direction.UP, player.level().getMaxY(), 0);
	}

	/** The crack others see on the block, 0 to 9; -1 takes it away. */
	public static void showCrack(ServerPlayer player, BlockPos pos, int stage) {
		player.level().destroyBlockProgress(player.getId(), pos, stage);
	}

	/** Right-click with the main hand on {@code against}'s {@code face}, at {@code hit}. */
	public static void useOn(ServerPlayer player, BlockPos against, Direction face, Vec3 hit) {
		player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
				new BlockHitResult(hit, face, against, false));
	}

	/** Right-click with the main hand, at nothing in particular (where it looks). */
	public static void use(ServerPlayer player) {
		player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
	}
}
