package dev.gumark.oresim;

import net.minecraft.client.gui.GuiGraphicsExtractor;

public class OreSimScreen extends OreSimScreenBase {
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(this.font, TITLE, this.width / 2, 15, 0xFFFFFFFF);
    }
}
