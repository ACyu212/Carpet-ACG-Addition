package com.acg.carpet.command;

import carpet.utils.CommandHelper;
import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.menu.ACGListMenus;
import com.acg.carpet.net.ACGHandshake;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 根命令 /tradelist：维护全局交易名单。
 *
 * 只有一个入口，不带任何参数，也没有 add / remove / list / search 子命令：
 *   /tradelist  打开交易名单界面
 * 名单的增删、翻页、搜索全部在界面里完成。
 *
 * 命令可用性由规则 listCommands 控制（requires）：
 * 取值 true / false / ops / 0～4，由 CommandHelper.commandPermission 判定；
 * 默认 false，此时命令对所有人"不存在"（未知命令、无 tab 补全）。
 * 名单内容持久化在 ACGItemLists（世界存档目录 carpetacg_lists.conf）。
 */
public class ACGListCommand
{
    private ACGListCommand()
    {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        dispatcher.register(listCommand("tradelist"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> listCommand(String name)
    {
        // 26.4 的 fabric 命令 API 不再接受任意 lambda 当权限谓词 —— 直接写
        // .requires(src -> ...) 会在注册命令树时抛 UnsupportedOperationException，
        // 报 "use vanilla's PermissionProviderCheck or fabric's PermissionPredicates instead"，
        // 而且是在服务端启动阶段抛，整个服务器起不来。
        // carpet 26.4 为此加了 CommandHelper.commandPermission(Supplier)，用它包一层。
        return Commands.literal(name)
                .requires(CommandHelper.commandPermission(() -> CarpetACGAdditionSettings.listCommands))
                .executes(ACGListCommand::openUi);
    }

    /** 打开名单界面 */
    private static int openUi(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer player;
        try
        {
            player = ctx.getSource().getPlayerOrException();
        }
        catch (Exception e)
        {
            ctx.getSource().sendFailure(Component.literal("该命令需要玩家身份执行"));
            return 0;
        }

        // 界面是客户端自绘的：没装模组（或版本过旧）的客户端只会看到装满纸的原版箱子，
        // 既不能搜也不能点。所以这里先验握手，不通过就不开界面。
        String reject = ACGHandshake.rejectReason(player);
        if (reject != null)
        {
            ctx.getSource().sendFailure(Component.literal(reject));
            return 0;
        }

        ACGListMenus.openList(player);
        return 1;
    }
}
