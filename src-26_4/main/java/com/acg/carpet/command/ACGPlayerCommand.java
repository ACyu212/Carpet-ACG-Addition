package com.acg.carpet.command;

import carpet.patches.EntityPlayerMPFake;
import carpet.utils.CommandHelper;
import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.fakeplayer.ACGItemLists;
import com.acg.carpet.util.ACGListEntry;
import com.acg.carpet.fakeplayer.ACGPlayerActionManager;
import com.acg.carpet.fakeplayer.ACGPlayerManagerHolder;
import com.acg.carpet.fakeplayer.action.ACGTradeItemAction;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;

/**
 * 挂到 carpet 原版 /player 命令下的扩展子命令：
 * <ul>
 *   <li>/player &lt;player&gt; tradeitem — 按全局 tradelist 名单持续交易物品（无参数）</li>
 * </ul>
 * 名单本身由根命令 /tradelist 维护（见 ACGListCommand），
 * 通过 PlayerCommandMixin 注入到原版 /player 命令树。
 * 注意：原版 /player 的「player」参数是字符串（StringArgument.word），不是实体选择器。
 *
 * <p>tradeitem 的可用范围由规则 {@code playerTrade} 控制（默认 false），
 * 只在 tradeitem 这一个子命令上用 requires，父命令 /player 仍由 Carpet 的
 * {@code commandPlayer} 判断。</p>
 */
public class ACGPlayerCommand
{
    /**
     * 在 /player 命令的「player 参数节点」上追加 ACG 子命令。
     *
     * @param builder 原版 /player 命令的 player 参数节点
     * @return 追加了 ACG 子命令后的节点
     */
    public static RequiredArgumentBuilder<CommandSourceStack, ?> register(RequiredArgumentBuilder<CommandSourceStack, ?> builder)
    {
        return ACGPlayerRangeCommand.register(
                builder.then(Commands.literal("tradeitem")
                        // 用 requires 而不是执行时再查：没有权限的人在 Tab 补全里根本看不到这条命令。
                        // 代价是改规则之后要重发命令树才生效，那件事由设置变更监听负责。
                        // 26.4 的命令 API 不再接受任意 lambda，必须用 carpet 的
                        // CommandHelper.commandPermission 包一层（它返回 PermissionProviderCheck，
                        // 那是个 Predicate，可以直接传给 requires）。
                        .requires(CommandHelper.commandPermission(() -> CarpetACGAdditionSettings.playerTrade))
                        .executes(ctx -> setTrade(ctx))));
    }

    /** 按字符串名字获取玩家（与原版 /player 一致：字符串参数） */
    private static ServerPlayer getPlayer(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx)
    {
        String playerName = StringArgument.getString(ctx, "player");
        MinecraftServer server = ctx.getSource().getServer();
        return server.getPlayerList().getPlayerByName(playerName);
    }

    /** 取目标假人；不是假人时给发送者报错并返回 null */
    private static EntityPlayerMPFake getFakePlayer(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx)
    {
        ServerPlayer target = getPlayer(ctx);
        if (target instanceof EntityPlayerMPFake fake)
            return fake;
        ctx.getSource().sendFailure(Component.literal("目标玩家不是假人"));
        return null;
    }

    /** 启动按全局 tradelist 名单持续交易物品（名单为空时不启动） */
    private static int setTrade(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx)
    {
        EntityPlayerMPFake fake = getFakePlayer(ctx);
        if (fake == null)
            return 0;
        Set<ACGListEntry> list = ACGItemLists.getTradeEntries();
        if (list.isEmpty())
        {
            ctx.getSource().sendFailure(Component.literal("tradelist 名单为空，先用 /tradelist 打开界面添加"));
            return 0;
        }
        ACGPlayerActionManager manager = ACGPlayerManagerHolder.of(fake);
        manager.addAction(new ACGTradeItemAction(fake));
        return 1;
    }
}
