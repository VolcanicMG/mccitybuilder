package com.volcanicmg.mccitybuilder.client;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.Tags;

/** The ground a preview shows for a blueprint's solid placeholder, read from the client's own chunks (never the server's). */
public final class PreviewGround {
    private PreviewGround() {
    }

    /**
     * @param above the blueprint's own block over the placeholder, or null outside it
     * @return the natural block at {@code at}, or the nearest one under it when it stands above the land (grass kept in
     * the dark by the building is dirt); dirt where the land there isn't natural or not loaded
     */
    public static BlockState at(Level level, BlockPos at, @Nullable BlockState above) {
        // In a cave a hut is mostly rock it leaves alone: drawn, it would hide the rooms and surround the camera.
        if (FlyCamera.cave()) return Blocks.AIR.defaultBlockState();
        BlockState st = level.getBlockState(at.atY(PlannerCamera.WORLD.settle(at.getX(), at.getY(), at.getZ())));
        if (!natural(st) || st.is(BlockTags.DIRT) && above != null && above.isSolid()) return Blocks.DIRT.defaultBlockState();
        return st.getBlock().defaultBlockState();
    }

    static boolean natural(BlockState st) {
        return st.is(BlockTags.DIRT) || st.is(BlockTags.SAND) || st.is(Tags.Blocks.GRAVELS) || st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.BASE_STONE_NETHER)
                || st.is(BlockTags.NYLIUM) || st.is(BlockTags.TERRACOTTA) || st.is(BlockTags.SOUL_FIRE_BASE_BLOCKS) || st.is(Tags.Blocks.SANDSTONE_BLOCKS)
                || st.is(Blocks.SNOW_BLOCK) || st.is(Tags.Blocks.END_STONES);
    }
}
