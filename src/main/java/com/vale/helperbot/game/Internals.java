package com.vale.helperbot.game;

import com.vale.helperbot.game.mixin.AxeItemAccessor;
import com.vale.helperbot.game.mixin.ConcretePowderBlockAccessor;
import com.vale.helperbot.game.mixin.ConnectionAccessor;
import com.vale.helperbot.game.mixin.FoodDataAccessor;
import com.vale.helperbot.game.mixin.ServerCommonPacketListenerImplAccessor;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ConcretePowderBlock;

import java.util.Map;

/**
 * What the game keeps to itself, read through the accessors in game/mixin: the rest of the code
 * asks here and never sees an accessor. On a new game version, these and the accessors are what
 * change.
 */
public final class Internals {
	private Internals() {
	}

	/** The axe's table: each log or wood and what stripping it gives (see Interactions). */
	public static Map<Block, Block> strippables() {
		return AxeItemAccessor.helperbot$strippables();
	}

	/** The concrete a powder turns into in water (see Interactions). */
	public static Block concreteOf(ConcretePowderBlock powder) {
		return ((ConcretePowderBlockAccessor) powder).helperbot$concrete();
	}

	/** A block state's place in the pathfinder's table, -1 till it's built (see StateSlot). */
	public static int slot(net.minecraft.world.level.block.state.BlockState state) {
		return ((StateSlot) state).helperbot$slot();
	}

	/** Sets it (path/BlockTable, as it builds the table). */
	public static void slot(net.minecraft.world.level.block.state.BlockState state, int slot) {
		((StateSlot) state).helperbot$setSlot(slot);
	}

	/** How far into the next point of saturation or food it has gone (see Air#sprintBlocks). */
	public static float exhaustion(FoodData food) {
		return ((FoodDataAccessor) food).helperbot$exhaustion();
	}

	/** The connection a player's packet listener is on (see Players#logOut). */
	static Connection connection(ServerCommonPacketListenerImpl listener) {
		return ((ServerCommonPacketListenerImplAccessor) listener).helperbot$connection();
	}

	/**
	 * Hands what comes in on {@code connection} to {@code listener}, as setting up its inbound protocol
	 * does besides the channel's pipeline (see FakeConnection#setupInboundProtocol).
	 */
	static void listen(Connection connection, PacketListener listener) {
		ConnectionAccessor c = (ConnectionAccessor) connection;
		c.helperbot$setPacketListener(listener);
		c.helperbot$setDisconnectListener(null);
	}
}
