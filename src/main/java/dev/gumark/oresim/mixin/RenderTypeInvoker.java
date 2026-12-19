package dev.gumark.oresim.mixin;

import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * {@code RenderType.create} is package-private, but the overlay needs a render
 * type of its own (see {@code dev.gumark.oresim.render.OverlayRenderType}).
 */
@Mixin(RenderType.class)
public interface RenderTypeInvoker {
    @Invoker("create")
    static RenderType oresim$create(String name, RenderSetup setup) {
        throw new AssertionError("mixins are not applied");
    }
}
