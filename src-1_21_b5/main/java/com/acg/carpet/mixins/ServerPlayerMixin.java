package com.acg.carpet.mixins;

import carpet.patches.EntityPlayerMPFake;
import com.acg.carpet.fakeplayer.ACGPlayerActionManager;
import com.acg.carpet.fakeplayer.ACGPlayerManagerHolder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin implements ACGPlayerManagerHolder
{
    /** 假人动作管理器（仅假人创建，普通玩家为 null） */
    @Unique
    private ACGPlayerActionManager acgActionManager;

    // 旁观时区块可能已卸载，假人收不到后续 tick，不能等它自行更新位置。
    // 退出旁观后由原版按忽略标记重新登记，沿用默认票或现有自定义半径。
    @Inject(method = "setGameMode", at = @At("RETURN"))
    private void acgRefreshAfterSpectating(GameType mode, CallbackInfoReturnable<Boolean> cir)
    {
        if (!cir.getReturnValueZ() || mode == GameType.SPECTATOR
                || !((Object) this instanceof EntityPlayerMPFake fake)
                || fake.gameMode.getPreviousGameModeForPlayer() != GameType.SPECTATOR)
            return;

        var level = fake.serverLevel();
        if (level.getServer().getPlayerList().getPlayer(fake.getUUID()) == fake)
            level.getChunkSource().move(fake);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void acgOnTick(CallbackInfo ci)
    {
        ServerPlayer self = (ServerPlayer) (Object) this;

        // 只有假人需要每 tick 驱动 ACG 动作。
        // 真实玩家这边不挂任何逻辑：挖玻璃的自动换手只在 PlayerMixin 里"切过去"，
        // 刻意不做切回（会跟 Tweakeroo 的自动切换工具抢手）。
        if (self instanceof EntityPlayerMPFake fake)
        {
            if (this.acgActionManager == null)
                this.acgActionManager = new ACGPlayerActionManager(fake);

            this.acgActionManager.tick();
        }
    }

    /**
     * 供命令层获取/设置假人动作。
     */
    @Override
    @Unique
    public ACGPlayerActionManager acg$getActionManager()
    {
        if (this.acgActionManager == null)
            this.acgActionManager = new ACGPlayerActionManager((EntityPlayerMPFake) (Object) this);
        return this.acgActionManager;
    }
}
