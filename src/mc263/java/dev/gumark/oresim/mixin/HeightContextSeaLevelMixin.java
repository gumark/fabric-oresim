package dev.gumark.oresim.mixin;

import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** 26.3 only: its {@link WorldGenerationContext} constructor reads the generator's sea level. */
@Mixin(WorldGenerationContext.class)
public abstract class HeightContextSeaLevelMixin {
    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getSeaLevel()I"))
    private int oresim$seaLevel(ChunkGenerator instance) {
        return instance == null ? 0 : instance.getSeaLevel();
    }
}
