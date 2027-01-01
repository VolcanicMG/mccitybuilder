package com.volcanicmg.mccitybuilder.mixin;

import com.volcanicmg.mccitybuilder.client.FlyCamera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The same cave light with shaders ({@link FlyLightMixin}): packs light the world themselves and only ask Iris for night vision. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public abstract class FlyShaderLightMixin {
    @Inject(method = "getNightVision", at = @At("RETURN"), cancellable = true, require = 0, remap = false)
    private static void mccitybuilder$lamp(CallbackInfoReturnable<Float> cir) {
        if (FlyCamera.lamp() > cir.getReturnValueF()) cir.setReturnValue(FlyCamera.lamp());
    }
}
