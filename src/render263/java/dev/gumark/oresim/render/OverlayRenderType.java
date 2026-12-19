package dev.gumark.oresim.render;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import net.minecraft.client.renderer.RenderPipelines;
import dev.gumark.oresim.mixin.RenderTypeInvoker;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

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
 * {@code RenderPipelinesMixin} appends {@link #pipeline()} to the list the
 * shader manager builds.
 */
public final class OverlayRenderType {
    private static final Identifier PIPELINE_ID = Identifier.fromNamespaceAndPath("oresim", "pipeline/overlay_lines");
    private static final RenderPipeline PIPELINE = copyOf(RenderPipelines.LINES);
    private static final RenderType RENDER_TYPE = RenderTypeInvoker.oresim$create(
        "oresim_overlay_lines",
        RenderSetup.builder(PIPELINE).createRenderSetup()
    );

    private OverlayRenderType() {
    }

    /** Same shaders, bind groups and vertex format as vanilla's {@code lines}; only depth differs. */
    private static RenderPipeline copyOf(RenderPipeline base) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(PIPELINE_ID)
            .withVertexShader(base.getShaders().get(ShaderType.VERTEX))
            .withFragmentShader(base.getShaders().get(ShaderType.FRAGMENT))
            .withCull(base.isCull())
            .withPrimitiveTopology(base.getPrimitiveTopology())
            .withPushConstantSize(base.pushConstantSize())
            .withVertexBinding(0, base.getVertexFormatBinding(0))
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false));
        for (BindGroupLayout layout : base.getBindGroupLayouts()) {
            builder.withBindGroupLayout(layout);
        }
        for (String flag : base.getShaderDefines().flags()) {
            builder.withShaderDefine(flag);
        }
        return builder.build();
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
