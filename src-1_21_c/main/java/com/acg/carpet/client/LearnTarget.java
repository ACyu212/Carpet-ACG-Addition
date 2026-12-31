package com.acg.carpet.client;

import com.acg.carpet.mixins.client.CameraPickInvoker;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** Only called while completing WorldEater Learn. Never changes the player's interaction target. */
public final class LearnTarget {
    private LearnTarget() {}

    public static boolean matches(CommandContext<?> context) {
        var nodes = context.getNodes();
        return context.getSource() instanceof ClientSuggestionProvider && nodes.size() >= 3
                && "WorldEater".equals(nodes.get(0).getNode().getName())
                && "Learn".equals(nodes.get(1).getNode().getName())
                && "id".equals(nodes.get(2).getNode().getName());
    }

    public static BlockPos block(Minecraft client) {
        Entity camera = client.getCameraEntity();
        HitResult hit = client.hitResult;
        if (camera != null && camera != client.player && client.player != null) {
            // Tweakeroo can raycast from the body while the camera is elsewhere.
            float partial = client.gameRenderer.getMainCamera().getPartialTickTime();
            hit = ((CameraPickInvoker) client.gameRenderer).acgPick(camera,
                    client.player.blockInteractionRange(), client.player.entityInteractionRange(), partial);
        }
        return hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                ? block.getBlockPos() : null;
    }
}
