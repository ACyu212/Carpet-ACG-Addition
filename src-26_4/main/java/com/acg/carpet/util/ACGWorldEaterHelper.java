package com.acg.carpet.util;

import carpet.patches.EntityPlayerMPFake;
import carpet.utils.CommandHelper;
import com.acg.carpet.CarpetACGAdditionSettings;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.piston.PistonStructureResolver;

import java.util.ArrayList;
import java.util.List;

/** 排水机监控和 QQ 通知。 */
public final class ACGWorldEaterHelper {
    private static final int PAGE_SIZE = 32;
    record Alert(BlockPos pos, String reason, String repair) {
        String label() {
            return (reason.isEmpty() ? "" : reason + " · ") + "修复方向 " + repair;
        }
    }

    private ACGWorldEaterHelper() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(buildWorldEater());
        dispatcher.register(buildQq());
    }

    public static void load(MinecraftServer server) { DrainMonitor.load(server); }
    public static void unload() { DrainMonitor.reset(); }
    public static void save() { DrainMonitor.save(); }
    public static void onServerTick(MinecraftServer server) { DrainMonitor.update(server); }
    public static void joined(ServerPlayer player) {
        if (CarpetACGAdditionSettings.worldEater && !(player instanceof EntityPlayerMPFake))
            DrainMonitor.joined(player);
    }
    public static void moved(ServerLevel level, BlockPos driver, PistonMovingBlockEntity moving) {
        DrainMonitor.moved(level, driver, moving);
    }
    public static void blocked(ServerLevel level, BlockPos driver, PistonStructureResolver resolver) {
        DrainMonitor.blocked(level, driver, resolver);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildWorldEater() {
        // 标为自定义补全，让安装了本模组的客户端直接给出准星高度。
        // 服务端没有自由相机视角，也不应为此读取远处的区块。
        var height = Commands.argument("sampleY", IntegerArgument.integer(-2048, 2047))
                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> builder.buildFuture()))
                .executes(ctx -> learn(ctx, IntegerArgument.getInteger(ctx, "sampleY")));
        var corners = Commands.argument("from", BlockPosArgument.blockPos())
                .then(Commands.argument("to", BlockPosArgument.blockPos())
                        .executes(ctx -> learn(ctx, null))
                        .then(height));
        return Commands.literal("WorldEater")
                .requires(CommandHelper.commandPermission(() -> CarpetACGAdditionSettings.worldEater ? "true" : "false"))
                .executes(ACGWorldEaterHelper::helpDrains)
                .then(Commands.literal("Help").executes(ACGWorldEaterHelper::helpDrains))
                .then(faultsCommand())
                .then(Commands.literal("List").requires(CommandHelper.commandPermission(() -> "2")).executes(ACGWorldEaterHelper::list))
                .then(Commands.literal("Learn")
                        .requires(CommandHelper.commandPermission(() -> "2"))
                        .then(Commands.argument("id", IntegerArgument.integer(1, 99)).then(corners)))
                .then(Commands.literal("Clear")
                        .requires(CommandHelper.commandPermission(() -> "2"))
                        .then(Commands.argument("id", IntegerArgument.integer(1, 99))
                                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                    for (int id = 1; id <= 99; id++) {
                                        if (DrainMonitor.exists(id) && Integer.toString(id).startsWith(builder.getRemaining()))
                                            builder.suggest(id);
                                    }
                                    return builder.buildFuture();
                                }))
                                .executes(ACGWorldEaterHelper::clear)));
    }

    private static boolean admin(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> faultsCommand() {
        return Commands.literal("Faults").executes(ctx -> faults(ctx.getSource(), 1))
                .then(Commands.argument("page", IntegerArgument.integer(1))
                        .executes(ctx -> faults(ctx.getSource(), IntegerArgument.getInteger(ctx, "page"))));
    }

    private static Component button(String label, int page) {
        String command = "/WorldEater Faults" + (page == 1 ? "" : " " + page);
        return Component.literal("[" + label + "]").withStyle(s -> s.withBold(true).withColor(ChatFormatting.AQUA)
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("点击查看实时故障，仅自己可见")))
                .withClickEvent(new ClickEvent.RunCommand(command)));
    }

    private static Component allFaults() {
        return button("查看全部故障", 1);
    }

    private static int faults(CommandSourceStack source, int requested) {
        var page = DrainMonitor.faults(requested);
        var chat = Component.literal(page.total() == 0 ? "暂无已确认卡住的排水机"
                : "排水机故障 · 共 " + page.total() + " 处 · 第 " + page.number() + "/" + page.pages() + " 页")
                .withStyle(ChatFormatting.GOLD);
        if (page.incomplete()) chat.append(Component.literal("\n部分监控暂停或待复核，暂停项为上次记录。").withStyle(ChatFormatting.GRAY));
        String issue = DrainMonitor.storageIssue();
        if (issue != null) chat.append(Component.literal("\n" + issue).withStyle(ChatFormatting.YELLOW));
        for (var entry : page.entries()) {
            Alert alert = entry.alert();
            chat.append("\n#" + entry.id() + " " + worldName(entry.dimension()) + (entry.paused() ? "（暂停） " : " "))
                    .append(location(entry.dimension(), alert.pos()))
                    .append(Component.literal(" " + alert.repair()).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal(alert.reason())))));
        }
        chat.append("\n").append(allFaults());
        if (page.number() > 1) chat.append(" ").append(button("上一页", page.number() - 1));
        if (page.number() < page.pages()) chat.append(" ").append(button("下一页", page.number() + 1));
        source.sendSuccess(() -> chat, false);
        return page.total();
    }

    private static int helpDrains(CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        line(source, "世吞监控  ·  点击命令填入聊天栏", ChatFormatting.GOLD);
        commandLine(source, "查看全部故障", "Faults", " [页码]");
        line(source, "局部维修时更新坐标，整机复动后移出名单。途中卡住要到站才算修好。点击坐标填入传送命令。", ChatFormatting.GRAY);
        if (!admin(source)) return 1;
        commandLine(source, "1. 开机前选区", "Learn", " <编号> <角点一> <角点二>");
        line(source, "编号选 1～99。对准两个对角分别按 Tab，范围要包含两站、轰炸机和全部下降空间。", ChatFormatting.GRAY);
        line(source, "2. 启动世吞，等排水机出发。识别完成后自动监控。", ChatFormatting.GRAY);
        commandLine(source, "3. 查看状态", "List", "");
        commandLine(source, "4. 删除监控", "Clear", " <编号>");
        line(source, "自动识别失败？用原编号重试 Learn，末尾加上排水机当前的高度。", ChatFormatting.GRAY);
        return 1;
    }

    private static void commandLine(CommandSourceStack source, String label, String sub, String args) {
        String command = "/WorldEater " + sub;
        source.sendSuccess(() -> Component.literal(label + "  ").append(Component.literal(command + args)
                .withStyle(s -> s.withColor(ChatFormatting.AQUA)
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("点击填入命令，不会立即执行")))
                        .withClickEvent(new ClickEvent.SuggestCommand(command + (args.isEmpty() ? "" : " "))))), false);
    }

    private static boolean validCorner(BlockPos pos) {
        return pos.getX() >= -30000000 && pos.getX() <= 30000000
                && pos.getZ() >= -30000000 && pos.getZ() <= 30000000
                && pos.getY() >= -2047 && pos.getY() <= 2047;
    }

    private static int learn(CommandContext<CommandSourceStack> ctx, Integer sampleY) {
        var source = ctx.getSource();
        ServerLevel level = source.getLevel();
        int id = IntegerArgument.getInteger(ctx,"id");
        // 与 /fill 一样解析两个方块位置，但允许远端区块尚未加载。
        BlockPos from = BlockPosArgument.getBlockPos(ctx, "from");
        BlockPos to = BlockPosArgument.getBlockPos(ctx, "to");
        if (!validCorner(from) || !validCorner(to)) {
            source.sendFailure(Component.literal("选区坐标超出范围，X 和 Z 限 ±30000000，Y 限 ±2047"));
            return 0;
        }
        String error = DrainMonitor.learn(level, new DrainMonitor.Box(id, DrainMonitor.dimension(level),
                Math.min(from.getX(), to.getX()), Math.min(from.getY(), to.getY()), Math.min(from.getZ(), to.getZ()),
                Math.max(from.getX(), to.getX()), Math.max(from.getY(), to.getY()), Math.max(from.getZ(), to.getZ()),
                sampleY), source.getEntity() instanceof ServerPlayer player ? player : null);
        if (error != null) {
            source.sendFailure(Component.literal(error));
            return 0;
        }
        line(source, "世吞 #" + id + " 学习中，请正常开机并用 /WorldEater List 核对。", ChatFormatting.GREEN);
        return 1;
    }

    private static int clear(CommandContext<CommandSourceStack> ctx) {
        int id = IntegerArgument.getInteger(ctx,"id");
        if (!DrainMonitor.clear(id)) {
            ctx.getSource().sendFailure(DrainMonitor.clearFailure(id));
            return 0;
        }
        line(ctx.getSource(), "已删除世吞 #" + id, ChatFormatting.GREEN);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        int found = 0;
        for (int id=1; id<=99; id++) {
            Component text = DrainMonitor.status(id);
            if (text == null) continue;
            found++;
            ctx.getSource().sendSuccess(() -> text, false);
        }
        if (found == 0 && DrainMonitor.storageIssue() != null)
            line(ctx.getSource(), DrainMonitor.storageIssue(), ChatFormatting.RED);
        else if (found == 0) line(ctx.getSource(), "暂无监控选区", ChatFormatting.GRAY);
        else ctx.getSource().sendSuccess(ACGWorldEaterHelper::allFaults, false);
        return found;
    }

    static String worldName(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> "主世界";
            case "minecraft:the_nether" -> "下界";
            case "minecraft:the_end" -> "末地";
            default -> dimension;
        };
    }

    private static Component location(String dimension, BlockPos pos) {
        String xyz = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        return Component.literal("[" + xyz + "]")
                .withStyle(s -> s.withColor(ChatFormatting.GREEN).withUnderlined(true)
                        .withClickEvent(new ClickEvent.SuggestCommand("/execute in " + dimension + " run tp @s " + xyz))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("参考活塞位置，点击填入传送命令"))));
    }

    // Keep each coordinate independently clickable. Repeat the heading on every
    // page, including when a large group spans two packets.
    private static List<Component> pages(String title, String dimension, List<Alert> alerts) {
        List<Component> pages = new ArrayList<>();
        for (int start = 0; start < alerts.size(); start += PAGE_SIZE) {
            int end = Math.min(start + PAGE_SIZE, alerts.size());
            String range = alerts.size() <= PAGE_SIZE ? "" : "（" + (start + 1) + "～" + end + "）";
            var chat = Component.literal(title + range + " · " + worldName(dimension)).withStyle(ChatFormatting.YELLOW);
            String previous = null;
            for (int i = start; i < end; i++) {
                Alert alert = alerts.get(i);
                String label = alert.label();
                if (!label.equals(previous)) chat.append("\n" + label);
                chat.append(" ").append(location(dimension, alert.pos()));
                previous = label;
            }
            pages.add(chat.append("\n").append(allFaults()));
        }
        return pages;
    }

    static void remind(ServerPlayer player, int id, String dimension, List<Alert> alerts) {
        String title = "[世吞 #" + id + "] 排水机上次故障仍未恢复，共 " + alerts.size() + " 处";
        for (Component page : pages(title, dimension, alerts)) player.sendSystemMessage(page);
    }

    static void announce(MinecraftServer server, int id, String message, boolean warning) {
        String text = "[世吞 #" + id + "] " + message;
        var chat = Component.literal(text).withStyle(warning ? ChatFormatting.YELLOW : ChatFormatting.GREEN);
        if (warning) chat.append("\n").append(allFaults());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) player.sendSystemMessage(chat);
        if (warning) ACGLog.warn(text);
        else ACGLog.info(text);
        if (!"false".equals(CarpetACGAdditionSettings.worldEaterQQ))
            ACGQmsgSender.sendAsync(ACGQmsgSender.currentConfig(), text);
    }

    static void alert(MinecraftServer server, int id, String dimension, List<Alert> alerts) {
        String prefix = "[世吞 #" + id + "] 排水机";
        String title = prefix + "新增 " + alerts.size() + " 处故障";
        List<String> records = new ArrayList<>(alerts.size());
        for (Alert alert : alerts) {
            BlockPos pos = alert.pos();
            records.add(prefix + alert.label() + "  " + worldName(dimension) + " "
                    + pos.getX() + " " + pos.getY() + " " + pos.getZ());
        }
        ACGLog.warnBatch(records);
        List<Component> chat = pages(title, dimension, alerts);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player instanceof EntityPlayerMPFake))
                for (Component page : chat) player.sendSystemMessage(page);
        }
        if ("false".equals(CarpetACGAdditionSettings.worldEaterQQ)) return;
        var config = ACGQmsgSender.currentConfig();
        if (config == null) return;
        for (String text : qqPages(title + " · " + worldName(dimension), alerts))
            ACGQmsgSender.sendAsync(config, text,
                    "[MC] 世吞 #" + id + " 排水机异常 " + alerts.size() + " 处，请上线查看");
    }

    // Split before the sender's length cap, never inside a coordinate.
    static List<String> qqPages(String title, List<Alert> alerts) {
        List<String> pages = new ArrayList<>();
        StringBuilder text = new StringBuilder(title);
        String previous = null;
        for (Alert alert : alerts) {
            BlockPos p = alert.pos();
            String xyz = " [" + ACGCoordCodec.format(p.getX()) + " " + ACGCoordCodec.format(p.getY())
                    + " " + ACGCoordCodec.format(p.getZ()) + "]";
            String label = alert.label();
            String heading = label.equals(previous) ? "" : "\n" + label;
            if (text.length() + heading.length() + xyz.length() > ACGQmsgSender.MAX_MESSAGE_LENGTH) {
                pages.add(text.toString());
                text = new StringBuilder(title).append("（续）");
                heading = "\n" + label;
            }
            text.append(heading).append(xyz);
            previous = label;
        }
        pages.add(text.toString());
        return pages;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildQq()
    {
        return Commands.literal("WorldEaterQQ")
                // 两条命令都受总开关 worldEater 管：关着时一起隐藏。
                // 开着时再按规则 worldEaterQQ 判权限（true/false/ops/0-4）。
                // 用 requires 而不是执行时再查：没权限的人在 Tab 补全里看不到这条命令。
                .requires(CommandHelper.commandPermission(
                        () -> CarpetACGAdditionSettings.worldEater ? CarpetACGAdditionSettings.worldEaterQQ : "false"))
                .executes(ACGWorldEaterHelper::help)
                .then(Commands.literal("Help").executes(ACGWorldEaterHelper::help))
                .then(Commands.literal("Bind")
                        .then(Commands.argument("key", StringArgument.word())
                                .executes(ACGWorldEaterHelper::bind)
                                .then(Commands.argument("group", StringArgument.word())
                                        .executes(ACGWorldEaterHelper::bind))))
                .then(Commands.literal("Status").executes(ACGWorldEaterHelper::status))
                .then(Commands.literal("Unbind").executes(ACGWorldEaterHelper::unbind))
                .then(Commands.literal("Test").executes(ACGWorldEaterHelper::testQq));
    }

    /**
     * /WorldEaterQQ Test —— 按当前配置发一条测试消息到 QQ。
     *
     * <p>这个命令的价值在于：服务器能不能出网、key 对不对、群号配对没有，
     * 只有真发一次才知道。发送是异步的，结果看 {@code logs/carpetacg.log}。</p>
     */
    private static int testQq(CommandContext<CommandSourceStack> context)
    {
        CommandSourceStack source = context.getSource();

        ACGQmsgSender.Config config = ACGQmsgSender.currentConfig();
        if (config == null)
        {
            source.sendFailure(Component.literal(
                    "还没有绑定 Qmsg。先用 /WorldEaterQQ Bind <key> [群号] 绑定"));
            return 0;
        }

        String target = config.groupId() == null
                ? "你自己的 QQ（私聊）"
                : "已绑定的群聊";

        ACGQmsgSender.sendAsync(config,
                "[MC] 世吞警告测试消息 —— 收到说明配置正确。发送时间 "
                        + java.time.LocalTime.now().withNano(0));

        source.sendSuccess(() -> Component.literal(
                "已提交测试消息到 " + target + "，约 10 秒后看 logs/carpetacg.log 确认结果"
                        + "（提交成功不等于送达，Qmsg 是异步审核的）"), false);
        return 1;
    }

    /**
     * /WorldEaterQQ Bind &lt;key&gt; [群号] —— 绑定 Qmsg 凭据。
     *
     * <p><b>回显里不会出现 key。</b>只回显私聊或群聊，不显示密钥和群号。</p>
     */
    private static int bind(CommandContext<CommandSourceStack> context)
    {
        CommandSourceStack source = context.getSource();
        String key = StringArgument.getString(context, "key");

        String group = "";
        try
        {
            group = StringArgument.getString(context, "group");
        }
        catch (IllegalArgumentException ignored)
        {
            // 群号是可选参数，没给就发私聊
        }

        // 群号必须是纯数字。填错了 Qmsg 只会回一句「群不存在」，
        // 那是在异步发送之后才看到的，不如在绑定这一刻就拦住。
        if (!group.isEmpty() && !group.matches("\\d{5,12}"))
        {
            source.sendFailure(Component.literal(
                    "群号应该是 5-12 位纯数字，"
                            + "可以在 Qmsg 控制台的群列表里看到"));
            return 0;
        }

        if (!ACGQmsgConfig.save(key, group))
        {
            source.sendFailure(Component.literal("写入配置失败，看 logs/carpetacg.log"));
            return 0;
        }

        String shown = ACGQmsgConfig.describe();
        source.sendSuccess(() -> Component.literal(
                "Qmsg 绑定完成：" + shown + "。用 /WorldEaterQQ Test 验证"), false);
        return 1;
    }

    /** /WorldEaterQQ Unbind —— 清除已保存的凭据。 */
    private static int unbind(CommandContext<CommandSourceStack> context)
    {
        CommandSourceStack source = context.getSource();
        if (!ACGQmsgConfig.clear())
        {
            source.sendFailure(Component.literal("解绑失败，原绑定仍然有效。请检查配置文件是否被占用。"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("已清除 Qmsg 绑定"), false);
        return 1;
    }

    /** /WorldEaterQQ Status —— 查看绑定状态（不显示密钥和群号）。 */
    private static int status(CommandContext<CommandSourceStack> context)
    {
        CommandSourceStack source = context.getSource();
        String state = ACGQmsgConfig.describe();
        String raw = CarpetACGAdditionSettings.worldEaterQQ;
        String rule = "false".equals(raw) ? "已关闭" : "已开启（" + raw + "）";

        // 分两行发，不用 %n —— Windows 上它会展开成 \r\n，聊天栏把 \r 显示成 CR
        line(source, "Qmsg：" + state, ChatFormatting.GRAY);
        line(source, "推送规则：" + rule, ChatFormatting.GRAY);
        // 绑定是跟着存档走的，换存档就换了。不写这句的话，新存档里看到「已绑定」
        // 会以为是从别处继承来的，实际那就是它自己那份文件。
        line(source, "绑定仅限当前存档。旧版全局配置不会自动导入，请在目标存档重新 Bind。", ChatFormatting.DARK_GRAY);
        return 1;
    }

    /**
     * /WorldEaterQQ Help —— 在聊天栏里把绑定步骤说清楚。
     *
     * <p>分几行发，每行都带颜色，避免一坨长文本糊在一起。
     * 步骤按「先拿 key、再绑、最后开规则」的顺序排，跳步的时候最容易卡住的是
     * 忘了先在 Qmsg 网页上把机器人加成好友。</p>
     */
    private static int help(CommandContext<CommandSourceStack> context)
    {
        CommandSourceStack source = context.getSource();
        String ruleName = "worldEaterQQ";

        line(source, "===== 世吞警告推送到 QQ =====", ChatFormatting.GOLD);
        line(source, "第 1 步 拿 key", ChatFormatting.YELLOW);
        line(source, "　浏览器打开 qmsg.zendee.cn，用 QQ 扫码登录，在控制台复制 key", ChatFormatting.GRAY);
        line(source, "第 2 步 绑定机器人", ChatFormatting.YELLOW);
        line(source, "　网页上会出二维码，用手机 QQ 扫码加它的机器人好友", ChatFormatting.GRAY);
        line(source, "　然后把 key 直接发给那个机器人，等它回复绑定成功", ChatFormatting.GRAY);
        line(source, "第 3 步 发到群里（可选）", ChatFormatting.YELLOW);
        line(source, "　想发到群：先在 Qmsg 网页把群号加进去，再把机器人拉进群", ChatFormatting.GRAY);
        line(source, "　不发群就跳过，消息会发到你自己的 QQ", ChatFormatting.GRAY);
        line(source, "第 4 步 在服务器上绑定", ChatFormatting.YELLOW);
        line(source, "密钥可能留在命令历史和日志中，请勿公开分享。", ChatFormatting.YELLOW);
        line(source, "　/WorldEaterQQ Bind <key>          只发私聊", ChatFormatting.GRAY);
        line(source, "　/WorldEaterQQ Bind <key> <群号>   发到群", ChatFormatting.GRAY);
        line(source, "第 5 步 打开推送", ChatFormatting.YELLOW);
        line(source, "　/carpet " + ruleName + " 你的权限档位", ChatFormatting.GRAY);
        line(source, "第 6 步 验证", ChatFormatting.YELLOW);
        line(source, "　/WorldEaterQQ Test   发一条测试消息", ChatFormatting.GRAY);
        line(source, "　然后看 logs/carpetacg.log，出现「QQ 推送成功」才算通", ChatFormatting.GRAY);
        line(source, "其他命令：Status 看当前绑定；Unbind 清除绑定", ChatFormatting.DARK_GRAY);
        line(source, "注意：提交成功不等于送达，Qmsg 是异步审核的，以日志为准", ChatFormatting.DARK_GRAY);

        return 1;
    }

    /** 往聊天栏发一行带颜色的说明。 */
    private static void line(CommandSourceStack source, String text, ChatFormatting color)
    {
        source.sendSuccess(() -> Component.literal(text).withStyle(color), false);
    }
}
