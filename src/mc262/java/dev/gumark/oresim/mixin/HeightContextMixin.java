package dev.gumark.oresim.mixin;

import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Minecraft 26.2 variant.
 *
 * <p>26.2's {@link WorldGenerationContext} constructor only reads {@code getMinY()} and
 * {@code getGenDepth()} from the {@link ChunkGenerator} (no sea level is involved any more),
 * so only those two calls need the null-safe redirect here. 26.3 added a sea-level field
 * back into the class &mdash; that variant lives in {@code src/mc263}.</p>
 */
@Mixin(WorldGenerationContext.class)
public abstract class HeightContextMixin {
    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getMinY()I"))
    private int oresim$minY(ChunkGenerator instance) {
        return instance == null ? -9999999 : instance.getMinY();
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getGenDepth()I"))
    private int oresim$genDepth(ChunkGenerator instance) {
        return instance == null ? 100000000 : instance.getGenDepth();
    }
}
