package com.volcanicmg.mccitybuilder.mixin;

import com.ldtteam.structurize.client.fakelevel.BlueprintBlockAccess;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.volcanicmg.mccitybuilder.client.Cutaway;
import com.volcanicmg.mccitybuilder.client.Planner;
import com.volcanicmg.mccitybuilder.client.PreviewGround;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Structurize's previews in singleplayer ask the server's level what ground stands in for each solid placeholder: the
 * render thread waits for the server thread at every block, thousands of times a hut, so a slow server froze the game
 * for minutes (issue #3). With the planner open they never get that level, and the ground comes from the client's
 * chunks ({@link PreviewGround}), in multiplayer too (plain dirt without this).
 */
@Mixin(value = BlueprintBlockAccess.class, remap = false)
public abstract class PreviewLevelMixin {
    @Inject(method = "anyLevel", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void mccitybuilder$clientLevel(CallbackInfoReturnable<Level> cir) {
        if (Planner.active()) cir.setReturnValue(Minecraft.getInstance().level);
    }

    /** The underground view: a preview shows its first blocks above the floor, like the built huts, so its rooms can be seen. */
    @Inject(method = "prepareBlockStateForRendering", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void mccitybuilder$slice(BlockState state, BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        if (Cutaway.on() && ((BlueprintBlockAccess) (Object) this).getLevelSource() instanceof Blueprint b && pos.getY() > Cutaway.top(b))
            cir.setReturnValue(Blocks.AIR.defaultBlockState());
    }

    @WrapOperation(method = "prepareBlockStateForRendering", at = @At(value = "INVOKE",
            target = "Lcom/ldtteam/structurize/util/BlockUtils;getSubstitutionBlockAtWorld(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Ljava/util/function/Function;)Lnet/minecraft/world/level/block/state/BlockState;"),
            require = 0, remap = false)
    private BlockState mccitybuilder$clientGround(Level level, BlockPos at, Function<BlockPos, BlockState> blueprint, Operation<BlockState> original) {
        return Planner.active() ? PreviewGround.at(Minecraft.getInstance().level, at, blueprint.apply(at.above())) : original.call(level, at, blueprint);
    }
}
