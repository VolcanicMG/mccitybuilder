package com.volcanicmg.mccitybuilder.mixin;

import com.volcanicmg.mccitybuilder.client.Cutaway;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The underground view in the game's own renderer: a section is built as if the blocks above the cut were air. */
@Mixin(RenderChunkRegion.class)
public abstract class CutawayRegionMixin implements BlockAndTintGetter {
    @Shadow
    @Final
    protected Level level;

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true, require = 0)
    private void mccitybuilder$cutBlock(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        if (Cutaway.hides(pos.getX(), pos.getY(), pos.getZ())) cir.setReturnValue(Blocks.AIR.defaultBlockState());
    }

    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true, require = 0)
    private void mccitybuilder$cutFluid(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
        if (Cutaway.hides(pos.getX(), pos.getY(), pos.getZ())) cir.setReturnValue(Fluids.EMPTY.defaultFluidState());
    }

    // The class only inherits this one from the interface, so it is added rather than injected into.
    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        int real = BlockAndTintGetter.super.getBrightness(layer, pos);
        return layer == LightLayer.SKY ? Cutaway.skyLight(real, level, pos) : real;
    }
}
