package dev.gumark.oresim.compat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.gumark.oresim.Target;
import net.fabricmc.fabric.api.client.rendering.v1.level.AbstractLevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.feature.AbstractOreFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.ScatteredOreFeature;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.RarityFilter;

import java.util.ArrayList;
import java.util.List;

/**
 * Version-specific API access for Minecraft 26.4 (height sampling uses
 * {@link VerticalAnchor.Context}, biome lookups go through
 * {@link ChunkAccess#getBiome}, and the level render hook receives a
 * {@link LevelSubmitContext}).
 */
public final class Compat {
    private Compat() {
    }

    /** Ore parameters read from a vanilla placed feature. */
    public record OreData(float discardOnAirChance, int size, List<Target> targets, boolean scattered) {
    }

    /** Height range used to sample ore placement heights. */
    public record HeightContext(VerticalAnchor.Context context) {
    }

    public static HeightContext heightContext(int minY, int height, int seaLevel) {
        return new HeightContext(new VerticalAnchor.Context(minY, height, seaLevel));
    }

    public static int sampleHeight(HeightProvider provider, RandomSource random, HeightContext context) {
        return provider.sample(random, context.context());
    }

    public static ResourceKey<Biome> biomeKey(ChunkAccess chunk, int x, int y, int z) {
        return chunk.getBiome(x, y, z).unwrapKey().orElse(null);
    }

    public static void submitCustomGeometry(AbstractLevelRenderContext context, RenderType renderType,
                                            SubmitNodeCollector.CustomGeometryRenderer renderer) {
        LevelSubmitContext submitContext = (LevelSubmitContext) context;
        submitContext.submitNodeCollector().submitCustomGeometry(submitContext.poseStack(), renderType, renderer);
    }

    public static OreData oreData(PlacedFeature feature) {
        Feature oreFeature = feature.feature().value();
        if (oreFeature instanceof AbstractOreFeature abstractOreFeature) {
            List<Target> targets = new ArrayList<>();
            abstractOreFeature.targetStates()
                .forEach(replacement -> targets.add(new Target(replacement.target()::test, replacement.state())));
            return new OreData(
                abstractOreFeature.discardChanceOnAirExposure(),
                abstractOreFeature.size(),
                targets,
                oreFeature instanceof ScatteredOreFeature
            );
        }
        throw new IllegalStateException("config for " + feature + " is not an ore feature");
    }

    public static IntProvider countOf(CountPlacement placement) {
        return placement.count();
    }

    public static HeightProvider heightOf(HeightRangePlacement placement) {
        return placement.height();
    }

    public static float chanceOf(RarityFilter filter) {
        return filter.chance();
    }

    public static HolderLookup.Provider worldLookup() {
        return VanillaRegistries.createWorldLookup();
    }

    public static InputConstants.Type keyboardType() {
        return InputConstants.Type.KEYBOARD;
    }
}
