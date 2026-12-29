package dev.gumark.oresim;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.gumark.oresim.compat.Compat;
import dev.gumark.oresim.render.OverlayRenderType;
import net.fabricmc.fabric.api.client.rendering.v1.level.AbstractLevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulates vanilla ore decoration per chunk from the world seed and stores the
 * resulting ore positions so they can be rendered as boxes through walls.
 *
 * <p>Derived from the OreSim module of
 * <a href="https://github.com/AntiCope/meteor-rejects">meteor-rejects</a>, ported
 * to standalone Fabric on Minecraft 26.3.
 */
public class OreSim {
    private static final Logger LOGGER = LoggerFactory.getLogger("oresim");

    /** Default number of chunks around the player that are simulated and rendered. */
    public static final int CHUNK_RANGE = 5;

    private static final int MIN_CHUNK_RANGE = 1;
    private static final int MAX_CHUNK_RANGE = 16;

    /** Chunks simulated per client tick; keeps a join/respawn from freezing the game. */
    private static final int SWEEP_CHUNKS_PER_TICK = 3;

    /** Line thickness of the box edges, matching vanilla's default gizmo stroke width. */
    private static final float LINE_WIDTH = 2.5F;

    private final Minecraft mc = Minecraft.getInstance();
    private final Map<Long, RenderChunk> chunkRenderers = new ConcurrentHashMap<>();
    private final ArrayDeque<ChunkPos> pendingChunks = new ArrayDeque<>();
    private final Set<Long> queuedChunks = new HashSet<>();
    /** Reused per chunk so simulation does not allocate a set/map per ore or vein. */
    private final PackedPositions[] scratchPositions = new PackedPositions[OreType.values().length];
    private final Map<Long, ResourceKey<Biome>> biomeCache = new HashMap<>();
    private final BitSet veinBits = new BitSet();
    private double[] veinData = new double[64];
    private final BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
    /** Pre-built color per {@link OreType#ordinal()}; render never looks an enum up. */
    private static final int[] COLORS = new int[OreType.values().length];
    private static final Map<ResourceKey<LevelStem>, CachedOres> REGISTRIES = new ConcurrentHashMap<>();

    static {
        for (OreType type : OreType.values()) {
            COLORS[type.ordinal()] = type.color;
        }
    }

    public OreSim() {
        for (int i = 0; i < scratchPositions.length; i++) {
            scratchPositions[i] = new PackedPositions();
        }
    }

    private long worldSeed;
    private Compat.HeightContext heightContext;
    private Map<ResourceKey<Biome>, List<Ore>> oreConfig;
    /** Ore list used for chunks inside biomes that carry no specific ore list. */
    private List<Ore> biomeFallback = List.of();
    private List<Ore> dimensionOres = List.of();
    private boolean active;
    private int chunkRange = CHUNK_RANGE;
    private int lastPlayerChunkX, lastPlayerChunkZ;

    private ClientLevel lastLevel;
    private ResourceKey<Level> lastDimension;

    public boolean isActive() {
        return active;
    }

    public void toggle() {
        setActive(!active);
    }

    public void setActive(boolean active) {
        if (this.active == active) {
            announce("already " + (active ? "enabled" : "disabled"));
            return;
        }
        this.active = active;

        if (active) {
            if (SeedStore.getSeed() == null) {
                this.active = false;
                announce("no seed set. Use /setoresimseed <seed> first.");
                return;
            }
            reload();
        } else {
            clear();
        }
        announce(active ? "enabled" : "disabled");
    }

    private void announce(String message) {
        LOGGER.info("OreSim: {}", message);
        if (mc.player != null) {
            mc.player.sendOverlayMessage(Component.literal("OreSim: " + message));
        }
    }

    /** Clears all simulated data. */
    public void clear() {
        chunkRenderers.clear();
        pendingChunks.clear();
        queuedChunks.clear();
        oreConfig = null;
        dimensionOres = List.of();
        biomeFallback = List.of();
    }

    /** Called when the seed changes while the simulation may be running. */
    public void onSeedChanged() {
        if (active) reload();
    }

    /** Changes the simulation/rendering radius; already-simulated chunks are kept. */
    public void setChunkRange(int range) {
        int clamped = Math.max(MIN_CHUNK_RANGE, Math.min(MAX_CHUNK_RANGE, range));
        if (clamped == chunkRange) return;
        chunkRange = clamped;
        if (active && oreConfig != null && mc.player != null) {
            pendingChunks.clear();
            queuedChunks.clear();
            enqueueLoadedChunks();
        }
    }

    public int chunkRange() {
        return chunkRange;
    }

    Component status() {
        if (!active) {
            return Component.literal("OreSim: off. Use /oresim on to enable it.");
        }
        if (mc.level == null || mc.player == null || oreConfig == null) {
            return Component.literal("OreSim: on, but the simulation is not ready in this world.");
        }

        ChunkPos center = mc.player.chunkPosition();
        boolean[] enabled = OverlayToggles.snapshot();
        int[] counts = new int[3];
        forEachChunkInRange(center.x(), center.z(), (x, z) -> {
            RenderChunk chunk = chunkRenderers.get(ChunkPos.pack(x, z));
            if (chunk == null) return;
            counts[0]++;
            counts[1] += chunk.boxCount;
            for (int type = 0; type < enabled.length; type++) {
                long[] positions = chunk.positionsByType[type];
                if (enabled[type] && positions != null) counts[2] += positions.length;
            }
        });
        BlockPos pos = mc.player.blockPosition();
        return Component.literal("OreSim: on in " + mc.level.dimension().identifier()
            + " at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()
            + " | " + chunkRange + "-chunk radius, " + counts[0] + " simulated, " + queuedChunks.size() + " queued"
            + " | " + counts[2] + " enabled ore positions out of " + counts[1] + " predicted.");
    }

    /**
     * Detects dimension changes and joins. A respawn (a new player entity in the
     * same dimension with the same seed) deliberately does not reload: the
     * simulated positions are seed-based and still valid.
     */
    public void tick() {
        if (mc.level != lastLevel) {
            lastLevel = mc.level;
            if (mc.level == null) return;

            ResourceKey<Level> dimension = mc.level.dimension();
            Long seed = SeedStore.getSeed();
            boolean needsReload = active && (oreConfig == null || !dimension.equals(lastDimension)
                || seed == null || seed.longValue() != worldSeed);
            lastDimension = dimension;
            if (needsReload) {
                reload();
                return;
            }
        }

        if (!active || mc.level == null) return;
        if (!mc.level.dimension().equals(lastDimension)) {
            reload();
            return;
        }
        if (oreConfig == null || mc.player == null) return;

        ChunkPos pos = mc.player.chunkPosition();
        if (pos.x() != lastPlayerChunkX || pos.z() != lastPlayerChunkZ) {
            lastPlayerChunkX = pos.x();
            lastPlayerChunkZ = pos.z();
            pendingChunks.clear();
            queuedChunks.clear();
            enqueueLoadedChunks();
        }
        processPendingChunks();
    }

    /** Called for every chunk that finishes loading on the client. */
    public void onChunkLoad(Level level, LevelChunk chunk) {
        // Old levels can still deliver load/unload events while a respawn or
        // dimension change is settling. Ignore them: chunk positions are only
        // unique within one level, and the current level's cache must not be
        // overwritten or evicted by another level's events.
        if (level != mc.level) return;
        if (!active || oreConfig == null || mc.player == null) return;
        // Only chunks we actually render are simulated, so chunks streaming in
        // at the edge of the view distance cost nothing.
        ChunkPos center = mc.player.chunkPosition();
        ChunkPos pos = chunk.getPos();
        if (Math.abs(pos.x() - center.x()) + Math.abs(pos.z() - center.z()) > chunkRange) return;
        enqueue(pos);
    }

    /** Called when a chunk unloads; drops its cached simulation. */
    public void onChunkUnload(Level level, LevelChunk chunk) {
        if (level != mc.level) return;
        long key = chunk.getPos().pack();
        chunkRenderers.remove(key);
        queuedChunks.remove(key);
    }

    private void enqueue(ChunkPos pos) {
        long key = pos.pack();
        if (chunkRenderers.containsKey(key) || !queuedChunks.add(key)) return;
        pendingChunks.add(pos);
    }

    /** Queues every loaded chunk in range that has not been simulated yet. */
    private void enqueueLoadedChunks() {
        if (mc.player == null || mc.level == null) return;
        ChunkPos center = mc.player.chunkPosition();
        forEachChunkInRange(center.x(), center.z(), (x, z) -> {
            long key = ChunkPos.pack(x, z);
            if (chunkRenderers.containsKey(key)) return;
            LevelChunk chunk = mc.level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
            if (chunk != null) enqueue(new ChunkPos(x, z));
        });
    }

    /** Simulates at most {@link #SWEEP_CHUNKS_PER_TICK} queued chunks. */
    private void processPendingChunks() {
        if (mc.level == null || mc.player == null) return;
        ChunkPos center = mc.player.chunkPosition();
        int budget = SWEEP_CHUNKS_PER_TICK;
        while (budget-- > 0 && !pendingChunks.isEmpty()) {
            ChunkPos pos = pendingChunks.poll();
            long key = pos.pack();
            queuedChunks.remove(key);
            if (chunkRenderers.containsKey(key)) continue;
            if (Math.abs(pos.x() - center.x()) + Math.abs(pos.z() - center.z()) > chunkRange) continue;
            LevelChunk chunk = mc.level.getChunkSource().getChunk(pos.x(), pos.z(), ChunkStatus.FULL, false);
            if (chunk != null) doMathOnChunk(chunk);
        }
    }

    private void reload() {
        clear();
        if (mc.level == null) return;
        lastDimension = mc.level.dimension();

        Long seed = SeedStore.getSeed();
        if (seed == null) {
            active = false;
            return;
        }
        worldSeed = seed;

        ResourceKey<LevelStem> stem = Ore.vanillaStem(lastDimension, mc.level.dimensionTypeRegistration());
        heightContext = Compat.heightContext(mc.level.getMinY(), mc.level.dimensionType().logicalHeight(), mc.level.getSeaLevel());
        CachedOres cached = REGISTRIES.computeIfAbsent(stem, key -> {
            Map<ResourceKey<Biome>, List<Ore>> byBiome = Ore.getRegistry(key);
            List<Ore> all = byBiome.values().stream()
                .flatMap(List::stream)
                .distinct()
                .toList();
            return new CachedOres(byBiome, all);
        });
        oreConfig = cached.byBiome();
        dimensionOres = cached.all();
        biomeFallback = dimensionOres;

        if (mc.player != null) {
            ChunkPos center = mc.player.chunkPosition();
            lastPlayerChunkX = center.x();
            lastPlayerChunkZ = center.z();
        }
        enqueueLoadedChunks();
    }

    /** The diamond of chunks the overlay covers: {@code |dx| + |dz| <= chunkRange}. */
    private void forEachChunkInRange(int centerX, int centerZ, ChunkConsumer consumer) {
        for (int dz = -chunkRange; dz <= chunkRange; dz++) {
            int width = chunkRange - Math.abs(dz);
            for (int dx = -width; dx <= width; dx++) {
                consumer.accept(centerX + dx, centerZ + dz);
            }
        }
    }

    @FunctionalInterface
    private interface ChunkConsumer {
        void accept(int x, int z);
    }

    private record CachedOres(Map<ResourceKey<Biome>, List<Ore>> byBiome, List<Ore> all) {
    }

    /**
     * Everything one rendered chunk needs, pre-computed at simulation time so
     * the per-frame cost is a flat array walk with no map lookups, no toggle
     * checks outside the type loop, and no style allocation.
     */
    private static final class RenderChunk {
        /** Per {@link OreType#ordinal()}: sorted packed positions, {@code null} when the chunk has none of that type. */
        private final long[][] positionsByType;
        /** Total number of boxes this chunk renders, for the cheap early-out. */
        private final int boxCount;
        /** Union of every box in the chunk, used for frustum culling. */
        private final AABB bounds;

        RenderChunk(PackedPositions[] builders) {
            long[][] byType = new long[builders.length][];
            int boxes = 0;
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (int type = 0; type < builders.length; type++) {
                long[] positions = builders[type].toSortedUniqueArray();
                if (positions.length == 0) continue;
                byType[type] = positions;
                boxes += positions.length;
                for (long packed : positions) {
                    int x = BlockPos.getX(packed);
                    int y = BlockPos.getY(packed);
                    int z = BlockPos.getZ(packed);
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (z < minZ) minZ = z;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                    if (z > maxZ) maxZ = z;
                }
            }
            this.positionsByType = byType;
            this.boxCount = boxes;
            this.bounds = boxes == 0 ? null
                : new AABB(minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0);
        }
    }

    /**
     * Growable long list. Duplicates are allowed while simulating and removed
     * once per chunk by sorting, which replaces the old O(n^2) linear dedupe.
     */
    private static final class PackedPositions {
        private static final long[] EMPTY = new long[0];
        private long[] values = new long[32];
        private int size;

        void add(long value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, size * 2);
            }
            values[size++] = value;
        }

        void reset() {
            size = 0;
        }

        long[] toSortedUniqueArray() {
            if (size == 0) return EMPTY;
            Arrays.sort(values, 0, size);
            int unique = 1;
            for (int i = 1; i < size; i++) {
                if (values[i] != values[unique - 1]) {
                    values[unique++] = values[i];
                }
            }
            return Arrays.copyOf(values, unique);
        }
    }

    private void doMathOnChunk(ChunkAccess chunk) {
        var chunkPos = chunk.getPos();
        long chunkKey = chunkPos.pack();
        ClientLevel world = mc.level;
        if (world == null || oreConfig == null || chunkRenderers.containsKey(chunkKey)) return;

        int chunkX = chunkPos.x() << 4;
        int chunkZ = chunkPos.z() << 4;
        WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long populationSeed = random.setDecorationSeed(worldSeed, chunkX, chunkZ);

        for (PackedPositions positions : scratchPositions) {
            positions.reset();
        }
        biomeCache.clear();

        // Every ore of this dimension is attempted; the biome check below
        // filters each candidate position exactly, so scanning the full biome
        // palettes of nine chunks up front is unnecessary.
        for (Ore ore : dimensionOres) {
            random.setFeatureSeed(populationSeed, ore.index, ore.step);
            PackedPositions out = scratchPositions[ore.type.ordinal()];

            int repeat = ore.count.sample(random);
            for (int i = 0; i < repeat; i++) {
                if (ore.rarity != 1F && random.nextFloat() >= 1 / ore.rarity) {
                    continue;
                }
                int x = random.nextInt(16) + chunkX;
                int z = random.nextInt(16) + chunkZ;
                int y = Compat.sampleHeight(ore.heightProvider, random, heightContext);
                BlockPos origin = new BlockPos(x, y, z);

                ResourceKey<Biome> biome = biomeAt(chunk, x, y, z);
                if (biome == null || !getDefaultOres(biome).contains(ore)) {
                    continue;
                }

                if (ore.scattered) {
                    generateHidden(world, random, origin, ore, out);
                } else {
                    generateNormal(world, random, origin, ore, out);
                }
            }
        }
        // Pre-bucket the simulated positions by ore type once, so each frame
        // only walks flat position arrays for the enabled types.
        chunkRenderers.put(chunkKey, new RenderChunk(scratchPositions));
    }

    /** Caches the 3D biome lookup per 4x4x4 section; biome noise is expensive. */
    private ResourceKey<Biome> biomeAt(ChunkAccess chunk, int x, int y, int z) {
        long key = BlockPos.asLong(x >> 2, y >> 2, z >> 2);
        if (biomeCache.containsKey(key)) return biomeCache.get(key);
        ResourceKey<Biome> biome = Compat.biomeKey(chunk, x, y, z);
        biomeCache.put(key, biome);
        return biome;
    }

    private List<Ore> getDefaultOres(ResourceKey<Biome> biomeRegistryKey) {
        List<Ore> ores = oreConfig.get(biomeRegistryKey);
        // This fallback is hit for every ore placement attempt in unspecified
        // biomes, so the "first biome's list" is cached instead of re-streamed
        // on every call.
        return ores != null ? ores : biomeFallback;
    }

    // ====================================
    // Rendering
    // ====================================

    /**
     * Submits the box edges for every simulated ore; called while the level
     * collects its submits for the frame.
     *
     * <p>The geometry goes through the overlay's own render type (see
     * {@link OverlayRenderType}) instead of {@code Gizmos.cuboid(...)
     * .setAlwaysOnTop()}. Always-on-top gizmos are drawn in a dedicated vanilla
     * pass whose depth handling other mods replace — malilib's world-last
     * overlay support does exactly that — and when that happens the overlay
     * silently stops rendering. Owning the pipeline keeps the through-wall look
     * while leaving that pass to whoever else wants it.
     */
    public void render(AbstractLevelRenderContext context) {
        if (!active || mc.player == null || mc.level == null || oreConfig == null) return;

        // One toggle snapshot per frame, reused instead of allocating a new
        // boolean array every frame.
        boolean[] enabled = OverlayToggles.snapshot();
        ChunkPos center = mc.player.chunkPosition();
        Vec3 camera = context.levelState().cameraRenderState.pos;
        // Vanilla captures this frustum for chunk culling; it is ready by the
        // time the level submits are collected.
        Frustum frustum = context.levelState().cameraRenderState.cullFrustum;
        Compat.submitCustomGeometry(
            context,
            OverlayRenderType.renderType(),
            (pose, consumer) -> forEachChunkInRange(
                center.x(), center.z(),
                (x, z) -> renderChunk(pose, consumer, camera, frustum, x, z, enabled))
        );
    }

    private void renderChunk(PoseStack.Pose pose, VertexConsumer consumer, Vec3 camera, Frustum frustum,
                             int x, int z, boolean[] enabled) {
        RenderChunk chunk = chunkRenderers.get(ChunkPos.pack(x, z));
        if (chunk == null || chunk.boxCount == 0) return;
        if (frustum != null && chunk.bounds != null && !frustum.isVisible(chunk.bounds)) return;

        long[][] positionsByType = chunk.positionsByType;
        for (int typeIndex = 0; typeIndex < positionsByType.length; typeIndex++) {
            long[] positions = positionsByType[typeIndex];
            if (positions == null || !enabled[typeIndex]) continue;
            int color = COLORS[typeIndex];
            // Purely seed-driven rendering: every simulated position is drawn
            // whether or not the player can already see it, and the client
            // world is never consulted — so anti-xray fake blocks can neither
            // suppress nor fake a box.
            for (long packed : positions) {
                emitBox(pose, consumer, camera, positions,
                    BlockPos.getX(packed), BlockPos.getY(packed), BlockPos.getZ(packed), color);
            }
        }
    }

    /**
     * Emits the visible edges of one block-sized box in camera-relative space.
     * Edges shared with a face-adjacent box of the same ore type are skipped,
     * so a vein is drawn as one wireframe instead of a pile of individual cubes.
     */
    private static void emitBox(PoseStack.Pose pose, VertexConsumer consumer, Vec3 camera,
                                long[] positions, int blockX, int blockY, int blockZ, int color) {
        float x0 = (float) (blockX - camera.x);
        float y0 = (float) (blockY - camera.y);
        float z0 = (float) (blockZ - camera.z);
        float x1 = x0 + 1.0F;
        float y1 = y0 + 1.0F;
        float z1 = z0 + 1.0F;

        boolean west = has(positions, blockX - 1, blockY, blockZ);
        boolean east = has(positions, blockX + 1, blockY, blockZ);
        boolean down = has(positions, blockX, blockY - 1, blockZ);
        boolean up = has(positions, blockX, blockY + 1, blockZ);
        boolean north = has(positions, blockX, blockY, blockZ - 1);
        boolean south = has(positions, blockX, blockY, blockZ + 1);

        if (!down || !north) edge(pose, consumer, color, x0, y0, z0, x1, y0, z0);
        if (!west || !north) edge(pose, consumer, color, x0, y0, z0, x0, y1, z0);
        if (!west || !down) edge(pose, consumer, color, x0, y0, z0, x0, y0, z1);
        if (!east || !north) edge(pose, consumer, color, x1, y0, z0, x1, y1, z0);
        if (!up || !north) edge(pose, consumer, color, x1, y1, z0, x0, y1, z0);
        if (!west || !up) edge(pose, consumer, color, x0, y1, z0, x0, y1, z1);
        if (!west || !south) edge(pose, consumer, color, x0, y1, z1, x0, y0, z1);
        if (!down || !south) edge(pose, consumer, color, x0, y0, z1, x1, y0, z1);
        if (!east || !down) edge(pose, consumer, color, x1, y0, z1, x1, y0, z0);
        if (!up || !south) edge(pose, consumer, color, x0, y1, z1, x1, y1, z1);
        if (!east || !south) edge(pose, consumer, color, x1, y0, z1, x1, y1, z1);
        if (!east || !up) edge(pose, consumer, color, x1, y1, z0, x1, y1, z1);
    }

    /** Sorted positions make the neighbor check a binary search. */
    private static boolean has(long[] positions, int x, int y, int z) {
        return Arrays.binarySearch(positions, BlockPos.asLong(x, y, z)) >= 0;
    }

    /** One line segment; the direction doubles as the line normal, as vanilla's line renderers do. */
    private static void edge(PoseStack.Pose pose, VertexConsumer consumer, int color,
                             float x0, float y0, float z0, float x1, float y1, float z1) {
        float nx = x1 - x0;
        float ny = y1 - y0;
        float nz = z1 - z0;
        consumer.addVertex(pose, x0, y0, z0).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(LINE_WIDTH);
        consumer.addVertex(pose, x1, y1, z1).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(LINE_WIDTH);
    }

    // ====================================
    // Vanilla ore generation
    // ====================================

    private void generateNormal(ClientLevel world, WorldgenRandom random, BlockPos blockPos, Ore ore,
                                PackedPositions out) {
        int veinSize = ore.size;
        float f = random.nextFloat() * 3.1415927F;
        float g = (float) veinSize / 8.0F;
        int i = Mth.ceil(((float) veinSize / 16.0F * 2.0F + 1.0F) / 2.0F);
        double d = (double) blockPos.getX() + Math.sin(f) * (double) g;
        double e = (double) blockPos.getX() - Math.sin(f) * (double) g;
        double h = (double) blockPos.getZ() + Math.cos(f) * (double) g;
        double j = (double) blockPos.getZ() - Math.cos(f) * (double) g;
        double l = (blockPos.getY() + random.nextInt(3) - 2);
        double m = (blockPos.getY() + random.nextInt(3) - 2);
        int n = blockPos.getX() - Mth.ceil(g) - i;
        int o = blockPos.getY() - 2 - i;
        int p = blockPos.getZ() - Mth.ceil(g) - i;
        int q = 2 * (Mth.ceil(g) + i);
        int r = 2 * (2 + i);
        for (int s = n; s <= n + q; ++s) {
            for (int t = p; t <= p + q; ++t) {
                // Vanilla uses OCEAN_FLOOR_WG, which only exists during worldgen
                // and is not synced to the client. OCEAN_FLOOR is LIVE_WORLD, not
                // CLIENT, so reading it here made the client prime a heightmap
                // from live blocks and still left no reliable value for chunks
                // that were not loaded yet. Use the closest client-synced map:
                // it is still not the exact pre-feature height, but it is stable,
                // available for every loaded chunk, and excludes leaves.
                if (o <= world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, s, t)) {
                    generateVeinPart(world, random, veinSize, d, e, h, j, l, m, n, o, p, q, r, ore, out);
                    return;
                }
            }
        }
    }

    private void generateVeinPart(ClientLevel world, WorldgenRandom random, int veinSize, double startX, double endX,
                                  double startZ, double endZ, double startY, double endY, int x, int y, int z,
                                  int size, int i, Ore ore, PackedPositions out) {
        veinBits.clear();
        int needed = veinSize * 4;
        if (veinData.length < needed) {
            veinData = new double[needed];
        }
        double[] ds = veinData;
        int n;
        double p;
        double q;
        double r;
        double s;
        for (n = 0; n < veinSize; ++n) {
            float f = (float) n / (float) veinSize;
            p = Mth.lerp(f, startX, endX);
            q = Mth.lerp(f, startY, endY);
            r = Mth.lerp(f, startZ, endZ);
            s = random.nextDouble() * (double) veinSize / 16.0D;
            double m = ((double) (Mth.sin(3.1415927F * f) + 1.0F) * s + 1.0D) / 2.0D;
            ds[n * 4] = p;
            ds[n * 4 + 1] = q;
            ds[n * 4 + 2] = r;
            ds[n * 4 + 3] = m;
        }
        for (n = 0; n < veinSize - 1; ++n) {
            if (!(ds[n * 4 + 3] <= 0.0D)) {
                for (int o = n + 1; o < veinSize; ++o) {
                    if (!(ds[o * 4 + 3] <= 0.0D)) {
                        p = ds[n * 4] - ds[o * 4];
                        q = ds[n * 4 + 1] - ds[o * 4 + 1];
                        r = ds[n * 4 + 2] - ds[o * 4 + 2];
                        s = ds[n * 4 + 3] - ds[o * 4 + 3];
                        if (s * s > p * p + q * q + r * r) {
                            if (s > 0.0D) {
                                ds[o * 4 + 3] = -1.0D;
                            } else {
                                ds[n * 4 + 3] = -1.0D;
                            }
                        }
                    }
                }
            }
        }
        for (n = 0; n < veinSize; ++n) {
            double u = ds[n * 4 + 3];
            if (!(u < 0.0D)) {
                double v = ds[n * 4];
                double w = ds[n * 4 + 1];
                double aa = ds[n * 4 + 2];
                int ab = Math.max(Mth.floor(v - u), x);
                int ac = Math.max(Mth.floor(w - u), y);
                int ad = Math.max(Mth.floor(aa - u), z);
                int ae = Math.max(Mth.floor(v + u), ab);
                int af = Math.max(Mth.floor(w + u), ac);
                int ag = Math.max(Mth.floor(aa + u), ad);
                for (int ah = ab; ah <= ae; ++ah) {
                    double ai = ((double) ah + 0.5D - v) / u;
                    if (ai * ai < 1.0D) {
                        for (int aj = ac; aj <= af; ++aj) {
                            double ak = ((double) aj + 0.5D - w) / u;
                            if (ai * ai + ak * ak < 1.0D) {
                                for (int al = ad; al <= ag; ++al) {
                                    double am = ((double) al + 0.5D - aa) / u;
                                    if (ai * ai + ak * ak + am * am < 1.0D) {
                                        int an = ah - x + (aj - y) * size + (al - z) * size * i;
                                        if (!veinBits.get(an)) {
                                            veinBits.set(an);
                                            mutablePos.set(ah, aj, al);
                                            if (!world.isOutsideBuildHeight(aj) && canPlaceOre(world, random, mutablePos, ore)) {
                                                out.add(mutablePos.asLong());
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void generateHidden(ClientLevel world, WorldgenRandom random, BlockPos origin, Ore ore,
                                PackedPositions out) {
        int count = random.nextInt(ore.size + 1);
        for (int j = 0; j < count; ++j) {
            int size = Math.min(j, 7);
            int x = randomCoord(random, size) + origin.getX();
            int y = randomCoord(random, size) + origin.getY();
            int z = randomCoord(random, size) + origin.getZ();
            mutablePos.set(x, y, z);
            if (canPlaceOre(world, random, mutablePos, ore)) {
                out.add(mutablePos.asLong());
            }
        }
    }

    private int randomCoord(WorldgenRandom random, int size) {
        return Math.round((random.nextFloat() - random.nextFloat()) * (float) size);
    }

    // ====================================
    // Vanilla placement decisions
    // ====================================

    /**
     * Mirrors {@code AbstractOreFeature#canPlaceOre}: the block must be a valid
     * replacement target (or already hold the ore, since the real world is
     * generated), then the air-exposure rule decides.
     */
    private boolean canPlaceOre(ClientLevel world, RandomSource random, BlockPos pos, Ore ore) {
        BlockState state = world.getBlockState(pos);
        for (Target target : ore.targets) {
            if (target.test().test(state, pos, random) || state.equals(target.state())) {
                return shouldPlace(world, random, pos, ore.discardOnAirChance);
            }
        }
        return false;
    }

    /** Mirrors vanilla's {@code shouldSkipAirCheck} + {@code isAdjacentToAir} logic. */
    private boolean shouldPlace(ClientLevel world, RandomSource random, BlockPos pos, float discardOnAir) {
        if (discardOnAir <= 0F) return true;
        if (discardOnAir < 1F && random.nextFloat() >= discardOnAir) return true;
        return !isAdjacentToAir(world, pos);
    }

    private boolean isAdjacentToAir(ClientLevel world, BlockPos pos) {
        for (Direction direction : Direction.values()) {
            if (world.getBlockState(pos.offset(direction.getUnitVec3i())).isAir()) {
                return true;
            }
        }
        return false;
    }
}
