package com.vale.helperbot.test;

import com.vale.helperbot.HelperBot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Blocks of a world in the format Arena#paste reads: for scenes made from where something happened,
 * in a soak run (see SoakRunner#capture) or in a player's own world. For a player's world: copy the
 * save in as the dev server's world and start it with HELPERBOT_EXPORT="name x0 y0 z0 x1 y1 z1"; the
 * box is written to scenes/name.bin and the server stops.
 */
public final class SceneExport {
	private SceneExport() {
	}

	/** The box from (x0, y0, z0), sx by sy by sz, to {@code file}. */
	public static void write(ServerLevel level, int x0, int y0, int z0, int sx, int sy, int sz, Path file) throws IOException {
		try (DataOutputStream d = new DataOutputStream(new java.io.BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file))))) {
			Map<BlockState, Integer> palette = new LinkedHashMap<>();
			short[] cells = new short[sx * sy * sz];
			BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
			int i = 0;
			for (int y = 0; y < sy; y++) {
				for (int z = 0; z < sz; z++) {
					for (int x = 0; x < sx; x++) {
						BlockState s = level.getBlockState(p.set(x0 + x, y0 + y, z0 + z));
						cells[i++] = (short) (int) palette.computeIfAbsent(s, k -> palette.size());
					}
				}
			}
			d.write((x0 + " " + y0 + " " + z0 + " " + sx + " " + sy + " " + sz + "\n" + palette.size() + "\n").getBytes(StandardCharsets.UTF_8));
			for (BlockState s : palette.keySet()) {
				d.write((net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(s) + "\n").getBytes(StandardCharsets.UTF_8));
			}
			for (short c : cells) {
				d.writeShort(c);
			}
		}
	}

	/** With HELPERBOT_EXPORT set: that box of the overworld to scenes/, then stop. */
	public static void startIfRequested(MinecraftServer server) {
		String spec = System.getenv("HELPERBOT_EXPORT");
		if (spec == null || spec.isBlank()) {
			return;
		}
		String[] a = spec.trim().split("\\s+");
		int x0 = Integer.parseInt(a[1]), y0 = Integer.parseInt(a[2]), z0 = Integer.parseInt(a[3]);
		int x1 = Integer.parseInt(a[4]), y1 = Integer.parseInt(a[5]), z1 = Integer.parseInt(a[6]);
		ServerLevel level = server.overworld();
		Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toAbsolutePath().getParent().resolve("scenes");
		try {
			Files.createDirectories(dir);
			// (getBlockState loads each chunk as it's asked for.)
			write(level, x0, y0, z0, x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1, dir.resolve(a[0] + ".bin"));
			HelperBot.LOGGER.info("EXPORT wrote {} ({}..{}, {}..{}, {}..{})", dir.resolve(a[0] + ".bin"), x0, x1, y0, y1, z0, z1);
		} catch (IOException e) {
			HelperBot.LOGGER.error("EXPORT failed", e);
		}
		server.halt(false);
	}
}
