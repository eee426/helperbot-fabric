package com.vale.helperbot.task;

import com.vale.helperbot.game.Terrain;
import com.vale.helperbot.rules.Budgets;
import com.mojang.datafixers.util.Pair;
import com.vale.helperbot.HelperBot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * The nearest biome of a kind, up to {@link Budgets.Explore#FAR} away, when the explorer's map has none in
 * its range: the game's own search, which samples world-generation noise only (no chunk is loaded),
 * so it runs off the server thread. A search that goes wrong is told apart from one that finds nothing.
 */
final class FarBiome {

	enum Result {
		SEARCHING, FOUND, NONE, ERROR
	}

	private final CompletableFuture<Pair<BlockPos, Holder<Biome>>> search;
	private final BlockPos from;
	private Pair<BlockPos, Holder<Biome>> found;

	FarBiome(ServerLevel level, Predicate<Holder<Biome>> wanted, BlockPos from) {
		this.from = from;
		this.search = CompletableFuture.supplyAsync(() -> Terrain.nearestBiome(level, wanted, from, Budgets.Explore.FAR, Budgets.Explore.FAR_STEP, 64));
	}

	Result poll() {
		if (!search.isDone()) {
			return Result.SEARCHING;
		}
		try {
			found = search.join();
		} catch (RuntimeException e) {
			HelperBot.LOGGER.error("Biome search failed", e);
			return Result.ERROR;
		}
		return found == null ? Result.NONE : Result.FOUND;
	}

	BlockPos at() {
		return found.getFirst();
	}

	/** Horizontal blocks from where the search started. */
	int distance() {
		long dx = at().getX() - from.getX(), dz = at().getZ() - from.getZ();
		return (int) Math.sqrt(dx * dx + dz * dz);
	}

	/** Already standing in it (see {@link Budgets.Explore#HERE}). */
	boolean here() {
		return distance() < Budgets.Explore.HERE;
	}

	String biomeName() {
		return name(found.getSecond());
	}

	static String name(Holder<Biome> biome) {
		return biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
	}

	void cancel() {
		search.cancel(false);
	}

	/** What to tell the player when the search itself went wrong. */
	static String errorText() {
		return "找群系时出错了（不是没有这种群系），服务器日志里有详细原因";
	}
}
