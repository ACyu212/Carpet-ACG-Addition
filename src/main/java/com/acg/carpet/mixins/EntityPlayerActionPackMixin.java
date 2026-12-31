package com.acg.carpet.mixins;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import com.acg.carpet.fakeplayer.ACGPlayerActionManager;
import com.acg.carpet.fakeplayer.ACGPlayerManagerHolder;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 让 carpet 原版 /player &lt;name&gt; stop 同时停止 ACG 假人动作（acgDrop / acgTrade）。
 */
@Mixin(EntityPlayerActionPack.class)
public abstract class EntityPlayerActionPackMixin
{
    @Shadow
    private ServerPlayer player;

    @Inject(method = "stopAll", at = @At("TAIL"))
    private void acgOnStopAll(CallbackInfoReturnable<EntityPlayerActionPack> cir)
    {
        ServerPlayer p = this.player;
        if (p instanceof EntityPlayerMPFake fake)
        {
            ACGPlayerActionManager manager = ACGPlayerManagerHolder.of(fake);
            manager.stop();
        }
    }
}
