package com.acg.carpet.mixins;

import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.util.ACGWorldEaterHelper;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PistonBaseBlock.class)
public abstract class PistonMoveMixin
{
    // 复制器可能在搬运循环中点燃原位置的 TNT。读取原版实际搬运的快照，
    // 仍按从远到近的顺序迁移标记，跳过伸出的活塞头。
    @ModifyExpressionValue(method = "moveBlocks", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/piston/MovingPistonBlock;newMovingBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;ZZ)Lnet/minecraft/world/level/block/entity/BlockEntity;"))
    private BlockEntity acgTrackMovedPiston(BlockEntity result, @Local(argsOnly = true) Level level,
            @Local(argsOnly = true) BlockPos driver)
    {
        if (CarpetACGAdditionSettings.worldEater && level instanceof ServerLevel serverLevel
                && result instanceof PistonMovingBlockEntity moving && !moving.isSourcePiston())
            ACGWorldEaterHelper.moved(serverLevel, driver, moving);
        return result;
    }

    // Observe the original push list even on failure. Never resolve a second time.
    @WrapOperation(method = "checkIfExtend", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/piston/PistonStructureResolver;resolve()Z"))
    private boolean acgTrackBlockedPiston(PistonStructureResolver resolver, Operation<Boolean> original,
            @Local(argsOnly = true) Level level, @Local(argsOnly = true) BlockPos driver)
    {
        boolean possible = original.call(resolver);
        if (!possible && CarpetACGAdditionSettings.worldEater && level instanceof ServerLevel serverLevel)
            ACGWorldEaterHelper.blocked(serverLevel, driver, resolver);
        return possible;
    }

    // A change between the power check and block event can still stop extension.
    @WrapOperation(method = "moveBlocks", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/piston/PistonStructureResolver;resolve()Z"))
    private boolean acgTrackFailedMove(PistonStructureResolver resolver, Operation<Boolean> original,
            @Local(argsOnly = true) Level level, @Local(argsOnly = true) BlockPos driver,
            @Local(argsOnly = true) boolean extending)
    {
        boolean possible = original.call(resolver);
        if (!possible && extending && CarpetACGAdditionSettings.worldEater && level instanceof ServerLevel serverLevel)
            ACGWorldEaterHelper.blocked(serverLevel, driver, resolver);
        return possible;
    }
}
