package com.acg.carpet.mixins;

import com.acg.carpet.util.ACGChunkLoadRange;
import com.acg.carpet.util.ACGViewTracker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.server.level.DistanceManager$FixedPlayerDistanceChunkTracker")
public abstract class FixedPlayerDistanceChunkTrackerMixin
{
    @WrapOperation(method = "havePlayer", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/ObjectSet;isEmpty()Z", remap = false))
    private boolean acgEmptyForView(ObjectSet<ServerPlayer> players, Operation<Boolean> original)
    {
        return original.call(players) || (this instanceof ACGViewTracker && !ACGChunkLoadRange.hasDefaultPlayer(players));
    }
}
