package com.vale.helperbot.test.mixin;

import com.vale.helperbot.test.SceneGround;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/** In runs of the scenes a superflat chunk's blocks are laid once, then copied (see SceneGround). */
@Mixin(FlatLevelSource.class)
public abstract class FlatLevelSourceMixin {
	/** Null till the first chunk is laid (and always, outside runs of the scenes). */
	@Unique
	private volatile SceneGround helperbot$ground;

	@Inject(method = "fillFromNoise", at = @At("HEAD"), cancellable = true)
	private void helperbot$copy(Blender blender, RandomState random, StructureManager structures, ChunkAccess chunk,
			CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
		SceneGround ground = helperbot$ground;
		if (ground != null) {
			ground.layIn(chunk);
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}

	@Inject(method = "fillFromNoise", at = @At("RETURN"))
	private void helperbot$keep(Blender blender, RandomState random, StructureManager structures, ChunkAccess chunk,
			CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
		if (helperbot$ground == null && SceneGround.wanted()) {
			helperbot$ground = new SceneGround(chunk);
		}
	}
}
