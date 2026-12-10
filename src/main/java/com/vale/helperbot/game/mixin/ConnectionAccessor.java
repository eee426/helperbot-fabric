package com.vale.helperbot.game.mixin;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The listener a connection hands to what comes in, which the game sets only along with the channel's pipeline (see FakeConnection, which has no channel). */
@Mixin(Connection.class)
public interface ConnectionAccessor {
	@Accessor("packetListener")
	void helperbot$setPacketListener(PacketListener listener);

	@Accessor("disconnectListener")
	void helperbot$setDisconnectListener(PacketListener listener);
}
