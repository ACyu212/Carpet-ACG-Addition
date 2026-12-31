package com.acg.carpet.net;

import com.acg.carpet.util.ACGLog;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端侧的握手登记与版本校验。
 *
 * <p>客户端装了本模组时，进服后会发一次 {@link ACGHandshakePayload}，
 * 这里记下"玩家 UUID → 客户端模组版本"。</p>
 *
 * <p>名单界面（{@code /tradelist}）是客户端自绘的，
 * 没装模组的客户端只会看到装满纸的原版箱子，既不能搜也不能点。
 * 所以开界面前先查这里：没记录 = 没装（或没发握手），直接拒绝。</p>
 */
public final class ACGHandshake
{
    /** 客户端模组的最低版本要求；低于它就不放行名单界面 */
    public static final String MIN_CLIENT_VERSION = "1.3.0";

    /** 玩家 UUID → 客户端模组版本 */
    private static final Map<UUID, String> CLIENT_VERSIONS = new ConcurrentHashMap<>();

    /** 玩家 UUID → 客户端 Tweakeroo 自动切换工具是否开启 */
    private static final Map<UUID, Boolean> TOOL_SWITCH = new ConcurrentHashMap<>();

    private ACGHandshake()
    {
    }

    /** 模组初始化时调用一次：注册 payload 类型与服务端接收器。 */
    public static void register()
    {
        PayloadTypeRegistry.serverboundPlay().register(ACGHandshakePayload.TYPE, ACGHandshakePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ACGTweakPayload.TYPE, ACGTweakPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ACGHandshakePayload.TYPE,
                (payload, context) ->
                {
                    ServerPlayer player = context.player();
                    UUID id = player.getUUID();

                    // 每个玩家每个连接只认第一次握手。
                    // 不限次数的话，恶意客户端可以高频发包：每次都会写一行日志（同步 IO），
                    // 既能刷爆磁盘，也能把主线程拖住。
                    if (CLIENT_VERSIONS.containsKey(id))
                    {
                        return;
                    }

                    String version = payload.version();
                    // 版本串只用于展示与比较，这里截断到合理长度，避免畸形超长字符串进日志
                    String safe = version == null ? "0"
                            : (version.length() > 32 ? version.substring(0, 32) : version);

                    CLIENT_VERSIONS.put(id, safe);
                    ACGLog.info("handshake: " + player.getName().getString()
                            + " 客户端模组版本 " + safe);
                });

        // tweak 通道：单独一条，旧客户端不会发，旧服务端也不认这条通道
        ServerPlayNetworking.registerGlobalReceiver(ACGTweakPayload.TYPE,
                (payload, context) ->
                {
                    ServerPlayer player = context.player();
                    UUID id = player.getUUID();

                    boolean toolSwitch = payload.tweakerooToolSwitch();
                    Boolean previous = TOOL_SWITCH.put(id, toolSwitch);
                    // 只在状态真的变化时记一行，避免客户端高频重发刷爆日志
                    if (previous == null || previous != toolSwitch)
                    {
                        ACGLog.info("tweakeroo toolSwitch: " + player.getName().getString()
                                + " = " + toolSwitch);
                    }
                });

        // 玩家断线清记录，避免 UUID 堆积（重连会重新握手）
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                forget(handler.player.getUUID()));
    }

    /** 玩家下线时清掉记录，避免 UUID 堆积。 */
    public static void forget(UUID uuid)
    {
        CLIENT_VERSIONS.remove(uuid);
        TOOL_SWITCH.remove(uuid);
    }

    /** 客户端上报的模组版本；没上报过返回 null。 */
    public static String clientVersion(ServerPlayer player)
    {
        return CLIENT_VERSIONS.get(player.getUUID());
    }

    /**
     * 该玩家的 Tweakeroo「自动切换工具」是否开启。
     *
     * <p>没装本模组客户端、没装 Tweakeroo、或者还没握手 —— 一律 {@code false}。
     * 默认值选 false 是刻意的：宁可"不自动换手"，也不要"乱换手"。</p>
     */
    public static boolean tweakerooToolSwitch(ServerPlayer player)
    {
        return Boolean.TRUE.equals(TOOL_SWITCH.get(player.getUUID()));
    }

    /**
     * 这个玩家能不能用名单界面。
     *
     * @return null 表示可以用；否则返回给玩家看的中文提示
     */
    public static String rejectReason(ServerPlayer player)
    {
        String version = clientVersion(player);
        if (version == null)
        {
            return "需要安装 Carpet ACG Addition 模组（客户端）才能使用名单界面";
        }
        if (compareVersion(version, MIN_CLIENT_VERSION) < 0)
        {
            return "Carpet ACG Addition 客户端版本过旧（当前 " + version
                    + "，需要 >= " + MIN_CLIENT_VERSION + "），请更新";
        }
        return null;
    }

    /**
     * 比较点分版本号：{@code 1.2.16} vs {@code 1.2.9}。
     *
     * <p>只按数字段逐位比较，遇到非数字部分（比如 {@code 1.2.16-beta}）截断处理。
     * 单段用 long 解析并夹在 int 范围内，避免超长数字（{@code 999999999999999999999.0.0}）
     * 触发 {@link NumberFormatException} 被当成 0 —— 那样会把一个"高版本"误判成低版本。</p>
     *
     * @return 负数表示 a &lt; b，0 表示相等，正数表示 a &gt; b
     */
    public static int compareVersion(String a, String b)
    {
        String[] pa = digits(a).split("\\.");
        String[] pb = digits(b).split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++)
        {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb)
            {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }

    /** 只保留开头的数字与点，去掉 {@code -beta} 之类后缀。 */
    private static String digits(String version)
    {
        if (version == null)
        {
            return "0";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < version.length(); i++)
        {
            char c = version.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.')
            {
                sb.append(c);
            }
            else
            {
                break;
            }
        }
        return sb.length() == 0 ? "0" : sb.toString();
    }

    private static int parseIntSafe(String s)
    {
        if (s == null || s.isEmpty())
        {
            return 0;
        }
        // 超长数字（>= 19 位）直接夹到上限，不要解析失败退回 0：
        // 「999999999999999999999.0.0」这种应当算高版本，而不是被当成 0 拒绝。
        if (s.length() > 9)
        {
            return Integer.MAX_VALUE;
        }
        try
        {
            return Integer.parseInt(s);
        }
        catch (NumberFormatException e)
        {
            return 0;
        }
    }
}
