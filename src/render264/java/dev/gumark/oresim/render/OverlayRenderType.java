package dev.gumark.oresim.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.LineRenderPipelineVariant;

/**
 * The overlay's own line render type: vanilla's {@code lines} pipeline with the
 * depth test replaced by {@link CompareOp#ALWAYS_PASS} and no depth write.
 *
 * <p>This is what makes the boxes show through terrain without going through
 * vanilla's always-on-top gizmo pass — the pass other mods (notably malilib's
 * world-last overlay support) take over, which is why the overlay used to
 * disappear when one of them was installed. Because the pipeline has no
 * blending the geometry lands in the solid feature phase, which is drawn in
 * the main world pass and is not affected by the improved-transparency (OIT)
 * path either.
 *
 * <p>The pipeline has to be compiled with the game's own pipelines, so
 * {@code RenderPipelinesMixin} adds it to the list the shader manager builds.
 */
public final class OverlayRenderType {
    private static final LineRenderPipelineVariant VARIANT = new LineRenderPipelineVariant(
        "oresim_overlay",
        ColorTargetState.DEFAULT,
        new DepthStencilState(CompareOp.ALWAYS_PASS, false),
        false
    );
    private static final RenderPipeline PIPELINE = RenderPipelines.lines(
        new RenderPipelines.LinesParameters(VARIANT, null)
    );
    private static final RenderType RENDER_TYPE = RenderType.create(
        "oresim_overlay_lines",
        RenderSetup.nonOitBuilder(PIPELINE).createRenderSetup()
    );

    private OverlayRenderType() {
    }

    /** Registered with the game's pipelines by {@code dev.gumark.oresim.mixin.RenderPipelinesMixin}. */
    public static RenderPipeline pipeline() {
        return PIPELINE;
    }

    /** Render type the overlay geometry is submitted with. */
    public static RenderType renderType() {
        return RENDER_TYPE;
    }
}
