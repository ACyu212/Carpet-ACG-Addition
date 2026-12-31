package com.acg.carpet.mixins.client;

import com.acg.carpet.client.LearnTarget;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.suggestions.SuggestionContext.TextCoordinates;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collection;
import java.util.List;

@Mixin(BlockPosArgument.class)
public abstract class LearnCornerMixin {
    // Keep vanilla parsing, partial X/Y completion and filtering for both corners.
    @ModifyExpressionValue(method = "listSuggestions", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/commands/arguments/coordinates/Coordinates;suggestRelevantCoordinates(Lcom/mojang/brigadier/context/CommandContext;Ljava/lang/String;)Ljava/util/Collection;"))
    private Collection<TextCoordinates> acgCameraCoordinates(Collection<TextCoordinates> vanilla,
            CommandContext<?> context) {
        if (!LearnTarget.matches(context)) return vanilla;
        Minecraft client = Minecraft.getInstance();
        if (client.getCameraEntity() == client.player) return vanilla;
        BlockPos pos = LearnTarget.block(client);
        if (pos == null) return List.of(TextCoordinates.DEFAULT_GLOBAL);
        return List.of(new TextCoordinates(Integer.toString(pos.getX()),
                Integer.toString(pos.getY()), Integer.toString(pos.getZ())));
    }
}
