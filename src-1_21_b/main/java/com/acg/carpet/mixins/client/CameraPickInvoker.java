package com.acg.carpet.mixins.client;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

// Use vanilla block and entity reach checks without changing the interaction target.
@Mixin(GameRenderer.class)
public interface CameraPickInvoker {
    @Invoker("pick")
    HitResult acgPick(Entity camera, double blockReach, double entityReach, float partialTick);
}
