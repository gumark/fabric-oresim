package dev.gumark.oresim.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.gumark.oresim.render.OverlayRenderType;
import net.minecraft.client.renderer.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Adds the overlay's pipeline to the list of pipelines vanilla compiles on
 * every shader reload. A pipeline that is not in this list has no compiled
 * program, so the render type built from it could not be drawn.
 */
@Mixin(RenderPipelines.class)
public abstract class RenderPipelinesMixin {
    @Inject(method = "requiredPipelines", at = @At("RETURN"), cancellable = true)
    private static void oresim$addOverlayPipeline(CallbackInfoReturnable<List<RenderPipeline>> cir) {
        List<RenderPipeline> pipelines = new ArrayList<>(cir.getReturnValue());
        pipelines.add(OverlayRenderType.pipeline());
        cir.setReturnValue(pipelines);
    }
}
