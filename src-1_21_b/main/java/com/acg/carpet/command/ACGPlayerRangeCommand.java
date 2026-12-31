package com.acg.carpet.command;

import carpet.patches.EntityPlayerMPFake;
import carpet.utils.CommandHelper;
import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.util.ACGChunkLoadRange;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * 单个在线假人的加载和模拟半径：{@code /player <假人> load [值|default|info]}。
 *
 * <p>可用范围由规则 {@code fakePlayerLoad} 控制，取值 true / false / ops / 0～4，
 * 走 {@code CommandHelper.canUseCommand} 判定，默认 false。权限不足时整条 {@code load}
 * 子命令不显示、不补全、不可执行；父命令 {@code /player} 仍按 Carpet 的
 * {@code commandPlayer} 判断，本类不碰。</p>
 *
 * <p><b>半径 0 是合法值，不是关闭。</b>0 表示只强加载脚下那一格区块。</p>
 */
public final class ACGPlayerRangeCommand
{
    private ACGPlayerRangeCommand() {}

    public static RequiredArgumentBuilder<CommandSourceStack, ?> register(
            RequiredArgumentBuilder<CommandSourceStack, ?> builder)
    {
        return builder.then(Commands.literal("load")
                // 只在 load 这条子命令上判权限，不动 /player 原有的限制
                .requires(ACGPlayerRangeCommand::allowed)
                .executes(ACGPlayerRangeCommand::query)
                .then(Commands.literal("info")
                        .executes(ACGPlayerRangeCommand::dump))
                .then(Commands.literal("default")
                        .executes(ACGPlayerRangeCommand::reset))
                .then(Commands.argument("value", IntegerArgumentType.integer())
                        .executes(ACGPlayerRangeCommand::apply)));
    }

    /** 按规则 {@code fakePlayerLoad} 判断当前来源能不能用 load。 */
    private static boolean allowed(CommandSourceStack source)
    {
        return CommandHelper.canUseCommand(source, CarpetACGAdditionSettings.fakePlayerLoad);
    }

    /** 取目标假人；目标不是假人时回错误并返回 null。 */
    private static EntityPlayerMPFake resolve(CommandContext<CommandSourceStack> ctx)
    {
        String name = StringArgumentType.getString(ctx, "player");
        ServerPlayer target = ctx.getSource().getServer().getPlayerList().getPlayerByName(name);
        if (!(target instanceof EntityPlayerMPFake fake))
        {
            ctx.getSource().sendFailure(Component.literal("目标玩家不是假人"));
            return null;
        }
        return fake;
    }

    private static int apply(CommandContext<CommandSourceStack> ctx)
    {
        EntityPlayerMPFake fake = resolve(ctx);
        if (fake == null)
            return 0;

        int radius = IntegerArgumentType.getInteger(ctx, "value");
        if (radius < 0 || radius > ACGChunkLoadRange.MAX_RADIUS)
        {
            ctx.getSource().sendFailure(Component.literal("加载半径必须在 0～" + ACGChunkLoadRange.MAX_RADIUS + " 之间"));
            return 0;
        }
        ACGChunkLoadRange.setRadius(fake, radius);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "假人 " + fake.getScoreboardName() + " 的加载范围已设为 " + radius + " 区块"), false);
        return 1;
    }

    private static int query(CommandContext<CommandSourceStack> ctx)
    {
        EntityPlayerMPFake fake = resolve(ctx);
        if (fake == null)
            return 0;

        Integer radius = ACGChunkLoadRange.getRadius(fake);
        var players = ctx.getSource().getServer().getPlayerList();
        String range = radius == null
                ? "默认（视距 " + players.getViewDistance() + "，模拟距离 " + players.getSimulationDistance() + "）"
                : radius + " 区块";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "假人 " + fake.getScoreboardName() + " 的加载半径：" + range), false);
        return 1;
    }

    private static int reset(CommandContext<CommandSourceStack> ctx)
    {
        EntityPlayerMPFake fake = resolve(ctx);
        if (fake == null)
            return 0;
        ACGChunkLoadRange.clearRadius(fake);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "假人 " + fake.getScoreboardName() + " 已恢复默认范围"), false);
        return 1;
    }

    private static int dump(CommandContext<CommandSourceStack> ctx)
    {
        var players = ctx.getSource().getServer().getPlayerList();
        StringBuilder ranges = new StringBuilder();
        ACGChunkLoadRange.allRadii().forEach((uuid, radius) -> {
            ServerPlayer player = players.getPlayer(uuid);
            if (player != null)
                ranges.append("\n  ").append(player.getScoreboardName()).append(" → ").append(radius).append(" 区块");
        });
        String text = ranges.isEmpty() ? "没有任何假人设置过范围" : "假人加载半径：" + ranges;
        ctx.getSource().sendSuccess(() -> Component.literal(text), false);
        return 1;
    }
}
