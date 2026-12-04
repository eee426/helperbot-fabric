package com.vale.helperbot.game;

import net.minecraft.core.Holder;
import net.minecraft.util.random.Weighted;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MobSpawnSettings;

import java.util.ArrayList;
import java.util.List;

/** What spawns where, as the biomes' spawn settings say. Their shape (weights, lists) changed in 1.21.5. */
public final class Spawning {
	private Spawning() {
	}

	/** One entry of a biome's spawn list: the kind, its weight among the category, the size of a group. */
	public record Spawn(EntityType<?> type, int weight, int minCount, int maxCount) {
	}

	/** The biome's spawn list for one category. */
	public static List<Spawn> spawns(Holder<Biome> biome, MobCategory category) {
		List<Spawn> out = new ArrayList<>();
		for (Weighted<MobSpawnSettings.SpawnerData> e : biome.value().getMobSettings().getMobs(category).unwrap()) {
			out.add(new Spawn(e.value().type(), e.weight(), e.value().minCount(), e.value().maxCount()));
		}
		return out;
	}

	/** The chance a chunk of this biome gets a group of animals when it's generated. */
	public static double creatureChance(Holder<Biome> biome) {
		return biome.value().getMobSettings().getCreatureProbability();
	}

	/** Spawns standing on the ground (not in water, not anywhere). */
	public static boolean onGround(EntityType<?> type) {
		return SpawnPlacements.getPlacementType(type) == SpawnPlacementTypes.ON_GROUND;
	}
}
