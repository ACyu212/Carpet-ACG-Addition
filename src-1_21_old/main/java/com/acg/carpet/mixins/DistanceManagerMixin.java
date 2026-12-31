package com.acg.carpet.mixins;

import com.acg.carpet.util.ACGChunkLoadRange;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import java.util.UUID;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(DistanceManager.class)
public abstract class DistanceManagerMixin
{
    @Shadow @Final Long2ObjectMap<ObjectSet<ServerPlayer>> playersPerChunk;
    @Unique private static final TicketType<UUID> ACG_LOAD =
            TicketType.create("carpetacg_fake_player_load", UUID::compareTo);

    // 保留玩家登记和自然刷怪来源，专属票同时替代视距和模拟距离。
    @Inject(method = "addPlayer", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/DistanceManager$FixedPlayerDistanceChunkTracker;update(JIZ)V",
            shift = At.Shift.AFTER))
    private void acgAdd(SectionPos section, ServerPlayer player, CallbackInfo ci)
    {
        Integer radius = ACGChunkLoadRange.getRadius(player);
        if (radius == null) return;
        // 区域票等级为 33 - 参数，传入半径加二得到实体运算等级 31 - 半径。
        ((DistanceManager) (Object) this).addRegionTicket(ACG_LOAD, section.chunk(), radius + 2, player.getUUID());
        ci.cancel();
    }

    // 旧版按 UUID 区分同位置、同等级的区域票，可直接撤销当前假人的票。
    @Inject(method = "removePlayer", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectSet;isEmpty()Z", remap = false))
    private void acgRemove(SectionPos section, ServerPlayer player, CallbackInfo ci)
    {
        Integer radius = ACGChunkLoadRange.getRadius(player);
        if (radius == null) return;
        ((DistanceManager) (Object) this).removeRegionTicket(ACG_LOAD, section.chunk(), radius + 2, player.getUUID());
    }

    // 最后一个普通玩家离开时，即使仍有自定义假人也要让原版撤销两类普通票。
    @WrapOperation(method = "removePlayer", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectSet;isEmpty()Z", remap = false))
    private boolean acgNoDefaultPlayers(ObjectSet<ServerPlayer> players, Operation<Boolean> original,
            SectionPos section, ServerPlayer player)
    {
        return original.call(players) || (ACGChunkLoadRange.getRadius(player) == null
                && !ACGChunkLoadRange.hasDefaultPlayer(players));
    }

    @WrapOperation(method = "removePlayer", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;remove(J)Ljava/lang/Object;", remap = false))
    private Object acgKeepPlayers(Long2ObjectMap<?> map, long key, Operation<Object> original)
    {
        return playersPerChunk.get(key).isEmpty() ? original.call(map, key) : playersPerChunk.get(key);
    }

    @ModifyArgs(method = "removePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/DistanceManager$FixedPlayerDistanceChunkTracker;update(JIZ)V"))
    private void acgKeepSpawnSource(Args args)
    {
        if (playersPerChunk.containsKey((long) args.get(0)))
        {
            args.set(1, 0);
            args.set(2, true);
        }
    }
}
