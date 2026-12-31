package com.acg.carpet.mixins;

import com.acg.carpet.client.ACGListScreen;
import com.acg.carpet.util.ACGListTitles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 让服务端用原版 MenuType 打开我们自己的界面。
 *
 * 1.21.11 无法注册自定义 MenuType（构造器与 MenuScreens.register 都是 private），
 * 所以服务端沿用原版的 GENERIC_9x6，只在标题里带一个标记；
 * 客户端在 MenuScreens.create 这一层认出标记，就换成自绘的 ACGListScreen。
 *
 * 如果某个客户端没装本模组，这个注入不存在，界面会退回原版箱子样子 —— 功能依然能用。
 */
@Mixin(MenuScreens.class)
public class MenuScreensMixin
{
    @Inject(method = "create", at = @At("HEAD"), cancellable = true)
    private static void acgCreateListScreen(MenuType<?> type, Minecraft minecraft, int containerId, Component title,
            CallbackInfo ci)
    {
        if (!ACGListTitles.isList(title.getString()))
        {
            return;
        }
        if (minecraft == null || minecraft.player == null)
        {
            return;
        }

        AbstractContainerMenu menu = type.create(containerId, minecraft.player.getInventory());
        if (menu == null)
        {
            return;
        }
        minecraft.player.containerMenu = menu;
        minecraft.setScreenAndShow(new ACGListScreen(menu));
        ci.cancel();
    }
}
