package dev.gumark.oresim;

import net.minecraft.client.gui.GuiGraphicsExtractor;

public class OreSimScreen extends OreSimScreenBase {
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        graphics.centeredText(this.font, TITLE, this.width / 2, 15, 0xFFFFFFFF);
    }
}
