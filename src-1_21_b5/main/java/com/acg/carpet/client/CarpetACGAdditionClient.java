package com.acg.carpet.client;

import com.acg.carpet.net.ACGHandshakePayload;
import com.acg.carpet.net.ACGTweakPayload;
import com.acg.carpet.util.ACGLog;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * 客户端入口点。
 *
 * <p>做两件事：</p>
 * <ol>
 *   <li>进服后握手，告诉服务端自己的模组版本（决定能不能用自绘界面）</li>
 *   <li><b>实时上报</b> Tweakeroo「自动切换工具」的开关状态</li>
 * </ol>
 *
 * <p>第二条是必须的：那个开关只存在于客户端内存里，服务端读不到。
 * 而秒破玻璃的自动换手依赖它 —— 没装 Tweakeroo 或没开这个开关时，
 * 服务端不应该把手里的工具换走。</p>
 *
 * <p>为什么要在 tick 里轮询而不是监听事件：Tweakeroo 的配置没有对外暴露
 * 变更回调（即使有也要额外软依赖它的 API）。轮询一个布尔字段的开销可以忽略，
 * 而且只在值变化时才发包，网络开销也是零。</p>
 */
public class CarpetACGAdditionClient implements ClientModInitializer
{
    /** 上次发给服务端的开关值；null 表示还没发过 */
    private Boolean lastReportedToolSwitch;

    /** 轮询节流：每 N tick 检查一次，20 tick = 1 秒 */
    private static final int POLL_INTERVAL = 10;

    private int tickCounter;

    @Override
    public void onInitializeClient()
    {
        // 客户端日志必须在这里初始化：没有这一步 ACGLog 的 file 是 null，
        // 所有客户端侧 write 全部静默丢弃，排查问题时等于没有日志。
        ACGLog.initClient(FabricLoader.getInstance().getGameDir().toFile());

        // 注意：payload 类型不在这里注册。
        // 主入口 CarpetACGAddition.onInitialize() 已经调过 ACGHandshake.register()，
        // 那里统一注册 playC2S；PayloadTypeRegistry 对同一个 type 重复注册会抛
        // IllegalArgumentException（"is already registered"），客户端启动直接崩。

        // 每次加入服务器就发一次：服务端重启或玩家重连都能重新登记
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
        {
            lastReportedToolSwitch = null; // 新连接，必须重发一次
            sendHandshake();
        });

        // 断开时清掉缓存值，下次连接会重新发
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                lastReportedToolSwitch = null);

        // 轮询 Tweakeroo 开关，值变了就重发握手
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
    }

    private void onEndTick(Minecraft mc)
    {
        if (++tickCounter < POLL_INTERVAL)
            return;
        tickCounter = 0;

        if (mc.player == null || mc.getConnection() == null)
            return;

        boolean current = ACGTweakerooProbe.isToolSwitchEnabled();
        if (lastReportedToolSwitch != null && lastReportedToolSwitch == current)
            return; // 没变，不发包

        sendTweakState();
    }

    /**
     * 发一次版本握手。
     *
     * <p>只发版本，不带任何别的东西 —— 这个包的结构是冻结的，
     * 见 {@link ACGHandshakePayload} 的注释。</p>
     */
    private void sendHandshake()
    {
        if (Minecraft.getInstance().getConnection() == null)
            return;

        if (!ClientPlayNetworking.canSend(ACGHandshakePayload.TYPE))
            return; // 服务端没装这个模组，不用发

        ClientPlayNetworking.send(new ACGHandshakePayload(modVersion()));
    }

    /**
     * 发一次 Tweakeroo 开关状态。
     *
     * <p><b>先问服务端认不认这条通道。</b>旧版服务端没有 {@code carpetacg:tweak}，
     * 硬发过去会让它解码失败、直接把玩家踢下线（表现为"连接已丢失"）。
     * {@code canSend} 返回 false 时静默跳过，服务端那边就按默认的 false 处理，
     * 效果是秒破玻璃不自动换手 —— 安全降级，不会换错东西。</p>
     */
    private void sendTweakState()
    {
        if (Minecraft.getInstance().getConnection() == null)
            return;

        if (!ClientPlayNetworking.canSend(ACGTweakPayload.TYPE))
            return; // 旧服务端不认这条通道，不发

        boolean toolSwitch = ACGTweakerooProbe.isToolSwitchEnabled();
        lastReportedToolSwitch = toolSwitch;

        ClientPlayNetworking.send(new ACGTweakPayload(toolSwitch));
    }

    /** 当前模组版本；取不到时退回 "0" */
    private static String modVersion()
    {
        return FabricLoader.getInstance()
                .getModContainer("carpetacg")
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("0");
    }
}
