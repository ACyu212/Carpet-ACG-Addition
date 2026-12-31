package com.acg.carpet.mixins;

import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.net.ACGHandshake;
import com.acg.carpet.util.ACGGlassAxeSwitcher;
import com.acg.carpet.util.ACGGlassBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class PlayerMixin
{
    @Shadow
    public abstract Block getBlock();

    /**
     * 更严苛的秒破玻璃：
     * 仅在手持效率 5 的钻石斧或下界合金斧，且有急迫 2 状态的情况下，
     * 任意颜色玻璃/玻璃板（含染色变种与遮光玻璃）的破坏进度直接返回 1.0F（瞬间破坏）。
     * 不满足条件时保持原版逻辑。
     *
     * 挖玻璃前会自动把主手切到快捷栏里的效率 5 斧，适配 Tweakeroo 的自动切换工具；
     * 切过去之后不负责切回（避免和 Tweakeroo 抢手，见 ACGGlassAxeSwitcher）。
     */
    @Inject(method = "getDestroyProgress(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F", at = @At("HEAD"), cancellable = true)
    private void acgStricterInstantGlassBreaking(Player player, BlockGetter level, BlockPos pos, CallbackInfoReturnable<Float> cir)
    {
        if (!CarpetACGAdditionSettings.stricterInstantGlassBreaking)
            return;

        // 目标必须是玻璃 / 染色玻璃 / 玻璃板 / 染色玻璃板
        if (!ACGGlassBlocks.isGlass(getBlock()))
            return;

        // 必须自身带有急迫 II 及以上（amplifier: 0=急迫I, 1=急迫II）
        // 先判急迫再换手：没急迫时不该把手里的工具换走
        var haste = player.getEffect(MobEffects.DIG_SPEED);
        if (haste == null || haste.getAmplifier() < 1)
            return;

        // 自动换手：只有客户端确认 Tweakeroo 的「自动切换工具」开着时才切。
        //
        // 为什么必须问客户端：那个开关只存在于客户端内存里，服务端读不到。
        // 如果不加这个判断，会出现"没装 Tweakeroo 也被换走手里的工具"——
        // 玩家挖玻璃时手上突然变成斧子，而没有任何东西会换回来。
        //
        // 没握手 / 没装 Tweakeroo / 装了但开关关着 —— 一律不换手。
        if (player instanceof ServerPlayer serverPlayer
                && ACGHandshake.tweakerooToolSwitch(serverPlayer))
        {
            ACGGlassAxeSwitcher.ensureAxe(serverPlayer);
        }

        // 主手必须是附魔效率 V 的钻石斧或下界合金斧
        if (!ACGGlassAxeSwitcher.isQualifiedAxe(player, player.getMainHandItem()))
            return;

        cir.setReturnValue(1.0F);
    }
}
