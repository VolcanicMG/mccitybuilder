package com.volcanicmg.mccitybuilder.mixin;

import com.volcanicmg.mccitybuilder.client.Cutaway;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@link CutawayRegionMixin} for Sodium, which builds sections from its own copy of the blocks. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice", remap = false)
public abstract class CutawaySodiumMixin {
    @Shadow
    @Final
    private ClientLevel level;

    @Inject(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void mccitybuilder$cutBlock(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
        if (Cutaway.hides(x, y, z)) cir.setReturnValue(Blocks.AIR.defaultBlockState());
    }

    @Inject(method = "getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void mccitybuilder$cutFluid(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
        if (Cutaway.hides(pos.getX(), pos.getY(), pos.getZ())) cir.setReturnValue(Fluids.EMPTY.defaultFluidState());
    }

    @Inject(method = "getBrightness(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/BlockPos;)I", at = @At("RETURN"), cancellable = true, require = 0, remap = false)
    private void mccitybuilder$cutLight(LightLayer layer, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        if (Cutaway.on() && layer == LightLayer.SKY) cir.setReturnValue(Cutaway.skyLight(cir.getReturnValueI(), level, pos));
    }
}
