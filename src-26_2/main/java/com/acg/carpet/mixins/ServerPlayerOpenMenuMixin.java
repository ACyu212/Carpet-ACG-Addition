package com.acg.carpet.mixins;

import carpet.patches.EntityPlayerMPFake;
import com.acg.carpet.fakeplayer.ACGPlayerActionManager;
import com.acg.carpet.fakeplayer.ACGPlayerManagerHolder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.OptionalInt;

/**
 * 假人「界面打开的那一瞬间」就处理交易，而不是等下一个 tick。
 *
 * <p>为什么必须挂在 openMenu 上：假人坐矿车经过一排村民时，一个 tick 内可能连开好几个界面。
 * 如果只在 {@code ServerPlayer.tick()} 里处理，中间那些村民的界面在同一个 tick 里
 * 被后来的覆盖掉，它们<strong>根本没有属于自己的 tick</strong>，交易项就永远换不到。</p>
 *
 * <p>挂在 openMenu 上以后，每个村民界面一打开就当场换干净，跟矿车多快无关。</p>
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerOpenMenuMixin
{
    @Inject(method = "openMenu", at = @At("RETURN"))
    private void acgOnMenuOpened(MenuProvider provider, CallbackInfoReturnable<OptionalInt> cir)
    {
        ServerPlayer self = (ServerPlayer) (Object) this;
        if (!(self instanceof EntityPlayerMPFake))
            return; // 只处理假人

        ACGPlayerActionManager manager = ACGPlayerManagerHolder.of((EntityPlayerMPFake) self);
        manager.onMenuOpened();
    }
}
