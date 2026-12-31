package com.acg.carpet.menu;

import com.acg.carpet.util.ACGListTitles;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;

/**
 * 打开 /tradelist 界面用的统一入口。
 *
 * 标题里带标记（见 ACGListTitles）：装了本模组的客户端把它换成自绘界面，
 * 没装的客户端就显示成原版箱子，功能仍然可用。
 */
public final class ACGListMenus
{
    private ACGListMenus()
    {
    }

    public static void openList(ServerPlayer player)
    {
        Component title = Component.literal(ACGListTitles.TRADE);

        player.openMenu(new SimpleMenuProvider(
                (syncId, inventory, p) -> new ACGListMenu(syncId, inventory), title));
    }
}
