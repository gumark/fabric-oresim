package dev.gumark.oresim.render;

import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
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
 * disappear when one of them was installed.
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

    /** Same shaders, uniforms and vertex format as vanilla's {@code lines}; only depth differs. */
    private static RenderPipeline copyOf(RenderPipeline base) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
            .withLocation(PIPELINE_ID)
            .withVertexShader(base.getVertexShader())
            .withFragmentShader(base.getFragmentShader())
            .withCull(base.isCull())
            .withPolygonMode(base.getPolygonMode())
            .withVertexFormat(base.getVertexFormat(), base.getVertexFormatMode())
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false));
        for (String sampler : base.getSamplers()) {
            builder.withSampler(sampler);
        }
        for (RenderPipeline.UniformDescription uniform : base.getUniforms()) {
            if (uniform.textureFormat() != null) {
                builder.withUniform(uniform.name(), uniform.type(), uniform.textureFormat());
            } else {
                builder.withUniform(uniform.name(), uniform.type());
            }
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
