package io.github.horonet.client;

import io.github.horonet.HoroNet;
import io.github.horonet.net.CableBlock;
import io.github.horonet.net.CableBlockEntity;
import io.github.horonet.net.CableGeometry;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.IDynamicBakedModel;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;

/** The cable bundle, baked into the chunk mesh from {@link CableGeometry}; replaces every cable block state model. */
public final class CableModel implements IDynamicBakedModel {
    private static final ModelProperty<List<CableGeometry.Part>> PARTS = new ModelProperty<>();

    /** Corners of each face, counter-clockwise seen from outside: 1 = max, 0 = min per x, y, z. */
    private static final int[][][] CORNERS = {
            {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}}, // down
            {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, // up
            {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}}, // north
            {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}}, // south
            {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}}, // west
            {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}, // east
    };

    private final TextureAtlasSprite[] strands = new TextureAtlasSprite[DyeColor.values().length];
    private final TextureAtlasSprite metal;

    private CableModel(Function<Material, TextureAtlasSprite> textures) {
        for (DyeColor c : DyeColor.values()) {
            strands[c.ordinal()] = sprite(textures, "block/cable_" + c.getName());
        }
        metal = sprite(textures, "block/m_metal");
    }

    private static TextureAtlasSprite sprite(Function<Material, TextureAtlasSprite> textures, String path) {
        return textures.apply(new Material(InventoryMenu.BLOCK_ATLAS,
                ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, path)));
    }

    public static void onBake(ModelEvent.ModifyBakingResult event) {
        CableModel model = new CableModel(event.getTextureGetter());
        for (BlockState s : HoroRegistry.CABLE.get().getStateDefinition().getPossibleStates()) {
            event.getModels().put(BlockModelShaper.stateToModelLocation(s), model);
        }
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
        Map<DyeColor, Integer> map = data.get(CableBlockEntity.STRANDS);
        if (map == null) { // an old cable without a block entity on this client
            map = CableBlock.legacyStrands(state);
        }
        return data.derive().with(PARTS, CableGeometry.build(map, CableGeometry.devices(level, pos, map),
                CableGeometry.bundleSides(level, pos, map), false)).build();
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand,
                                    ModelData data, @Nullable RenderType renderType) {
        if (side != null) {
            return List.of();
        }
        List<CableGeometry.Part> parts = data.get(PARTS);
        if (parts == null) { // e.g. the breaking overlay: no neighbour information
            Map<DyeColor, Integer> map = data.get(CableBlockEntity.STRANDS);
            if (map == null) {
                if (state == null) {
                    return List.of();
                }
                map = CableBlock.legacyStrands(state);
            }
            parts = CableGeometry.build(map, new BlockState[6]);
        }
        List<BakedQuad> quads = new ArrayList<>(parts.size() * 6);
        for (CableGeometry.Part part : parts) {
            TextureAtlasSprite sprite = part.metal() ? metal : strands[part.color().ordinal()];
            for (Direction face : Direction.values()) {
                quads.add(quad(part.box(), face, sprite));
            }
        }
        return quads;
    }

    private static BakedQuad quad(AABB box, Direction face, TextureAtlasSprite sprite) {
        QuadBakingVertexConsumer out = new QuadBakingVertexConsumer();
        out.setSprite(sprite);
        out.setDirection(face);
        out.setShade(true);
        out.setHasAmbientOcclusion(false);
        // UVs follow the position, so overlapping pieces of one strand show the same pixels
        double uBase = 16 * Math.floor((face.getAxis() == Direction.Axis.X ? box.minZ : box.minX) / 16);
        double vBase = 16 * Math.floor((face.getAxis() == Direction.Axis.Y ? box.minZ : box.minY) / 16);
        for (int[] c : CORNERS[face.ordinal()]) {
            double x = c[0] == 0 ? box.minX : box.maxX;
            double y = c[1] == 0 ? box.minY : box.maxY;
            double z = c[2] == 0 ? box.minZ : box.maxZ;
            double u = (face.getAxis() == Direction.Axis.X ? z : x) - uBase;
            double v = face.getAxis() == Direction.Axis.Y ? z - vBase : 16 - (y - vBase);
            out.addVertex((float) (x / 16), (float) (y / 16), (float) (z / 16))
                    .setColor(-1)
                    .setUv(sprite.getU(clamp(u)), sprite.getV(clamp(v)))
                    .setNormal(face.getStepX(), face.getStepY(), face.getStepZ());
        }
        return out.bakeQuad();
    }

    private static float clamp(double px) {
        return (float) Math.max(0, Math.min(1, px / 16));
    }

    @Override
    public TextureAtlasSprite getParticleIcon() {
        return strands[DyeColor.GRAY.ordinal()];
    }

    @Override
    public TextureAtlasSprite getParticleIcon(ModelData data) {
        Map<DyeColor, Integer> map = data.get(CableBlockEntity.STRANDS);
        return map == null ? getParticleIcon() : strands[map.keySet().iterator().next().ordinal()];
    }

    @Override
    public boolean useAmbientOcclusion() {
        return false;
    }

    @Override
    public boolean isGui3d() {
        return false;
    }

    @Override
    public boolean usesBlockLight() {
        return false;
    }

    @Override
    public boolean isCustomRenderer() {
        return false;
    }

    @Override
    public ItemOverrides getOverrides() {
        return ItemOverrides.EMPTY;
    }
}
