package dev.gumark.oresim.mixin;

import com.mojang.blaze3d.pipeline.PipelineCache;
import dev.gumark.oresim.render.OverlayRenderType;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.stream.Stream;

/**
 * Adds the overlay's pipeline to the list of pipelines vanilla compiles on
 * every shader reload. A pipeline that is not in this list has no compiled
 * program, so the render type built from it could not be drawn.
 */
@Mixin(RenderPipelines.class)
public abstract class RenderPipelinesMixin {
    @Inject(method = "staticPipelinesToPrecompile", at = @At("RETURN"), cancellable = true)
    private static void oresim$addOverlayPipeline(CallbackInfoReturnable<Stream<PipelineCache.Key>> cir) {
        PipelineCache.Key key = new PipelineCache.Key(
            OverlayRenderType.pipeline(),
            RenderPassLayouts.COLOR_DEPTH.subpass(0)
        );
        cir.setReturnValue(Stream.concat(cir.getReturnValue(), Stream.of(key)));
    }
}
