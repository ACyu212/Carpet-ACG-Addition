package com.acg.carpet.mixins;

import carpet.commands.PlayerCommand;
import com.acg.carpet.command.ACGPlayerCommand;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 把 ACG 假人子命令注入到 carpet 原版 /player 命令树下：
 * /player &lt;player&gt; acgDrop &lt;item&gt; / acgTrade &lt;item&gt; / acgStop
 */
@Mixin(PlayerCommand.class)
public abstract class PlayerCommandMixin
{
    @WrapOperation(method = "register",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/brigadier/builder/RequiredArgumentBuilder;suggests(Lcom/mojang/brigadier/suggestion/SuggestionProvider;)Lcom/mojang/brigadier/builder/RequiredArgumentBuilder;",
                    remap = false))
    private static RequiredArgumentBuilder<CommandSourceStack, ?> acgRegister(
            RequiredArgumentBuilder<CommandSourceStack, ?> instance,
            SuggestionProvider<CommandSourceStack> provider,
            Operation<RequiredArgumentBuilder<CommandSourceStack, ?>> original)
    {
        RequiredArgumentBuilder<CommandSourceStack, ?> call = original.call(instance, provider);
        return ACGPlayerCommand.register(call);
    }
}
