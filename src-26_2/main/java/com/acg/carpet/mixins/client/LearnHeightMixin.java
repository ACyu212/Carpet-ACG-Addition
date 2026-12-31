package com.acg.carpet.mixins.client;

import com.acg.carpet.client.LearnTarget;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

@Mixin(ClientSuggestionProvider.class)
public abstract class LearnHeightMixin {
    // The server marks only sampleY as a custom suggestion in this command.
    @Inject(method = "customSuggestion", at = @At("HEAD"), cancellable = true)
    private void acgSampleHeight(CommandContext<?> context,
            CallbackInfoReturnable<CompletableFuture<Suggestions>> cir) {
        if (!LearnTarget.matches(context)) return;
        var nodes = context.getNodes();
        if (nodes.size() < 5 || !"to".equals(nodes.get(4).getNode().getName())
                || nodes.get(4).getNode().getChild("sampleY") == null) return;
        String input = context.getInput();
        int start = input.lastIndexOf(' ') + 1;
        if (start <= nodes.get(4).getRange().getEnd()) return;
        SuggestionsBuilder builder = new SuggestionsBuilder(input, start);
        BlockPos pos = LearnTarget.block(Minecraft.getInstance());
        if (pos != null && Integer.toString(pos.getY()).startsWith(builder.getRemaining())) {
            builder.suggest(pos.getY());
        }
        cir.setReturnValue(builder.buildFuture());
    }
}
