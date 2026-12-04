package com.vale.helperbot.game.mixin;

import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** How far into the next point of saturation or food it has gone, which vanilla keeps to itself (see Air#sprintBlocks). */
@Mixin(FoodData.class)
public interface FoodDataAccessor {
	@Accessor("exhaustionLevel")
	float helperbot$exhaustion();
}
