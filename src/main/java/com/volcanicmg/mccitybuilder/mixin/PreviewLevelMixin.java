package com.volcanicmg.mccitybuilder.mixin;

import com.ldtteam.structurize.client.fakelevel.BlueprintBlockAccess;
import com.volcanicmg.mccitybuilder.client.Planner;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Structurize's previews in singleplayer ask the server's level what ground stands in for each solid placeholder: the
 * render thread waits for the server thread at every block, thousands of times a hut, so a slow server froze the game
 * for minutes (issue #3). With the planner open they get the client's level, as in multiplayer (plain dirt there).
 */
@Mixin(value = BlueprintBlockAccess.class, remap = false)
public abstract class PreviewLevelMixin {
    @Inject(method = "anyLevel", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void mccitybuilder$clientLevel(CallbackInfoReturnable<Level> cir) {
        if (Planner.active()) cir.setReturnValue(Minecraft.getInstance().level);
    }
}
