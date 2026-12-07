package com.vale.helperbot.game.mixin;

import com.vale.helperbot.game.StateSlot;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Every block state keeps its place in the pathfinder's table (see StateSlot). */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateSlotMixin implements StateSlot {
	@Unique
	private int helperbot$slot = -1;

	@Override
	public int helperbot$slot() {
		return helperbot$slot;
	}

	@Override
	public void helperbot$setSlot(int slot) {
		helperbot$slot = slot;
	}
}
