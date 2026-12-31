package com.volcanicmg.mccitybuilder.mixin;

import com.volcanicmg.mccitybuilder.client.Cutaway;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Nobody stands in mid-air over the underground view: what is above the cut isn't drawn. */
@Mixin(EntityRenderDispatcher.class)
public abstract class CutawayEntityMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true, require = 0)
    private void mccitybuilder$cutEntity(Entity entity, Frustum frustum, double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
        if (Cutaway.above(entity.getY())) cir.setReturnValue(false);
    }
}
