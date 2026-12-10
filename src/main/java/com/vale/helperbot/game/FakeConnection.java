package com.vale.helperbot.game;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

/**
 * A connection with no socket behind it. Every outgoing packet is dropped, and nothing that would
 * touch the (null) netty channel is allowed to run. Besides the channel, it keeps what the game
 * keeps: the listener it hands to (see {@link #setupInboundProtocol}), and on leaving, the reason
 * (see {@link #disconnect(DisconnectionDetails)}), and it ends as a dropped client's does (see
 * {@link #handleDisconnection}).
 */
public class FakeConnection extends Connection {
	/** Why it's leaving, the first reason given; null till then. */
	private DisconnectionDetails leaving;
	private boolean left;

	public FakeConnection() {
		super(PacketFlow.SERVERBOUND);
	}

	@Override
	public void send(Packet<?> packet) {
	}

	@Override
	public void send(Packet<?> packet, ChannelFutureListener listener) {
	}

	@Override
	public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
	}

	@Override
	public void flushChannel() {
	}

	@Override
	public void tick() {
	}

	@Override
	public void disconnect(Component reason) {
		disconnect(new DisconnectionDetails(reason));
	}

	/**
	 * Keeps the reason; there's no channel to close. The first one given, as the game keeps it: once
	 * the channel's closed, a later one (its end of stream) doesn't count.
	 */
	@Override
	public void disconnect(DisconnectionDetails details) {
		if (leaving == null) {
			leaving = details;
		}
	}

	@Override
	public void setReadOnly() {
	}

	/**
	 * The connection gone, as a dropped client's goes: its channel's end first, as netty reports it,
	 * where Fabric's networking forgets the connection (its addon, kept in a table of every connection,
	 * and its disconnect event) and the game takes the end of stream for the reason if none was given;
	 * then the listener's told. The game's own method tells the listener only with a channel closed, and
	 * Fabric's other hook is on that call. It did nothing at all, and every bot logged out stayed in
	 * Fabric's table, with the cost maps it kept: the test server ran out of memory after 167 scenes
	 * (docs/data/memory-leak-2026-12-10.txt).
	 */
	@Override
	public void handleDisconnection() {
		if (left) {
			return;
		}
		left = true;
		channelInactive(null); // (the game's doesn't use the channel's context, nor does Fabric's hook)
		PacketListener listener = getPacketListener();
		if (listener != null) {
			listener.onDisconnect(leaving);
		}
	}

	@Override
	public void setListenerForServerboundHandshake(PacketListener listener) {
	}

	/** The listener kept, as the game does besides setting up the channel's pipeline (see Internals#listen). */
	@Override
	public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocolInfo, T listener) {
		Internals.listen(this, listener);
	}

	@Override
	public void setupOutboundProtocol(ProtocolInfo<?> protocolInfo) {
	}
}
