package com.volcanicmg.mccitybuilder.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.volcanicmg.mccitybuilder.client.FlyCamera;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The first-person camera's light in caves: the light map as with a weak night vision, without giving the player the effect. */
@Mixin(LightTexture.class)
public abstract class FlyLightMixin {
    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;hasEffect(Lnet/minecraft/core/Holder;)Z"), require = 0)
    private boolean mccitybuilder$lamp(LocalPlayer player, Holder<MobEffect> effect, Operation<Boolean> original) {
        return original.call(player, effect) || effect == MobEffects.NIGHT_VISION && FlyCamera.lamp() > 0;
    }

    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;getNightVisionScale(Lnet/minecraft/world/entity/LivingEntity;F)F"), require = 0)
    private float mccitybuilder$strength(LivingEntity player, float partial, Operation<Float> original) {
        return player.hasEffect(MobEffects.NIGHT_VISION) ? original.call(player, partial) : FlyCamera.lamp();
    }
}
