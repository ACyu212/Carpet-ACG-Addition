package com.acg.carpet.mixins;

import com.acg.carpet.util.ACGChunkLoadRange;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.TicketStorage;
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
    @Shadow @Final TicketStorage ticketStorage;
    @Unique private static final TicketType ACG_LOAD = new TicketType(0L,
            TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);

    // 保留玩家登记和自然刷怪来源，专属票同时替代视距和模拟距离。
    @Inject(method = "addPlayer", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/DistanceManager$FixedPlayerDistanceChunkTracker;update(JIZ)V",
            shift = At.Shift.AFTER))
    private void acgAdd(SectionPos section, ServerPlayer player, CallbackInfo ci)
    {
        Integer radius = ACGChunkLoadRange.getRadius(player);
        if (radius == null) return;
        ticketStorage.addTicket(new Ticket(ACG_LOAD, 31 - radius), section.chunk());
        ci.cancel();
    }

    // 原版按类型、位置和等级去重，最后一个同半径的假人离开时才撤票。
    @Inject(method = "removePlayer", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectSet;isEmpty()Z", remap = false))
    private void acgRemove(SectionPos section, ServerPlayer player, CallbackInfo ci)
    {
        Integer radius = ACGChunkLoadRange.getRadius(player);
        if (radius == null) return;
        for (ServerPlayer other : playersPerChunk.get(section.chunk().toLong()))
            if (radius.equals(ACGChunkLoadRange.getRadius(other))) return;
        ticketStorage.removeTicket(new Ticket(ACG_LOAD, 31 - radius), section.chunk());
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
