package com.acg.carpet.fakeplayer;

import carpet.patches.EntityPlayerMPFake;
import com.acg.carpet.fakeplayer.action.ACGPlayerAction;
import com.acg.carpet.util.ACGLog;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 假人动作管理器：支持多个不同类型的动作并行执行，每 tick 驱动全部动作。
 * 同一类型的动作互斥（新设置会覆盖旧的）。
 * 由 mixin 在 ServerPlayer.tick() 中调用（仅对假人生效）。
 *
 * 动作的目标物品来自全局名单（ACGItemLists），由 /tradelist 根命令维护，
 * 与假人实例无关（全服一份）。
 */
public class ACGPlayerActionManager
{
    private final EntityPlayerMPFake fakePlayer;
    /** key 为动作类型：保证同类型动作只有一个 */
    private final Map<Class<? extends ACGPlayerAction>, ACGPlayerAction> actions = new LinkedHashMap<>();

    public ACGPlayerActionManager(EntityPlayerMPFake fakePlayer)
    {
        this.fakePlayer = fakePlayer;
    }

    public void tick()
    {
        Iterator<Map.Entry<Class<? extends ACGPlayerAction>, ACGPlayerAction>> it = this.actions.entrySet().iterator();
        while (it.hasNext())
        {
            ACGPlayerAction action = it.next().getValue();
            try
            {
                action.tick();
                if (action.isDone())
                {
                    action.onStop();
                    it.remove();
                }
            }
            catch (RuntimeException e)
            {
                // 停止这个动作（与 Carpet-Org-Addition 的 FakePlayerActionManager 一致），
                // 但必须留下现场：以前这里是空的，停完什么都不留，事后查不出停在哪
                // （logs/carpetacg.log 从 11-28 到 12-07 四万多行里 ERROR 一直是 0 条）。
                action.onStop();
                it.remove();
                this.reportFailure(action, e);
            }
        }
    }

    /**
     * 添加一个动作。同类型动作会先停止旧的再替换；不同类型并行共存。
     *
     * @param action 要添加的动作
     */
    public void addAction(ACGPlayerAction action)
    {
        ACGPlayerAction old = this.actions.put(action.getClass(), action);
        if (old != null && old != action)
        {
            old.onStop();
        }
        action.onAssign();
    }

    /** 停止全部动作 */
    public void stop()
    {
        for (ACGPlayerAction action : this.actions.values())
        {
            action.onStop();
        }
        this.actions.clear();
    }

    /**
     * 假人打开了新界面时立刻驱动一次动作。
     *
     * <p>用于交易：矿车一个 tick 内可能连开好几个村民界面，只在 tick 里处理会漏掉中间的
     * （它们的界面在同一 tick 内被后来的覆盖，压根没有属于自己的 tick）。
     * 这里在界面打开的当下就把动作跑一遍，保证每个村民都被处理到。</p>
     */
    public void onMenuOpened()
    {
        for (ACGPlayerAction action : new ArrayList<>(this.actions.values()))
        {
            try
            {
                action.onMenuOpened();
            }
            catch (RuntimeException e)
            {
                // 同 tick()：停止该动作，但要留下现场
                action.onStop();
                this.actions.values().remove(action);
                this.reportFailure(action, e);
            }
        }
    }

    /**
     * 动作执行抛出异常时的统一上报：写带堆栈的 ERROR 日志，并在聊天栏广播一条。
     *
     * <h2>为什么这里不做频次限制</h2>
     * 异常只会让这个动作被移除一次，而动作被移除后就不会再 tick，所以一次异常只产生一条。
     * 真正需要防刷屏的是「不移除、每 tick 重试」的写法——本类不是那样。
     *
     * <h2>为什么广播到聊天栏</h2>
     * 同步自 Carpet-Org-Addition 的 {@code MessageUtils.broadcastErrorMessage}：
     * 交易停了却没人知道，是这次排查里最难的一点。日志只在文件里，玩家看不见。
     *
     * @param action 出错的动作用来取类型名
     * @param e      原始异常
     */
    private void reportFailure(ACGPlayerAction action, RuntimeException e)
    {
        String actionName = action.getClass().getSimpleName();
        String playerName = this.fakePlayer.getScoreboardName();

        ACGLog.error("动作执行异常：假人 " + playerName + " 的 " + actionName, e);

        MinecraftServer server = this.fakePlayer.level().getServer();
        if (server == null)
        {
            return;
        }
        // 中文描述里不能带空格（提示框按空格断行），这里只是聊天栏一行字，但仍按同一习惯写
        Component line = Component.literal("[ACG] 假人" + playerName + "的" + actionName + "因错误停止，详情见logs/carpetacg.log")
                .withStyle(ChatFormatting.RED);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
        {
            player.sendSystemMessage(line);
        }
    }

    public Map<Class<? extends ACGPlayerAction>, ACGPlayerAction> getActions()
    {
        return this.actions;
    }

    public EntityPlayerMPFake getFakePlayer()
    {
        return this.fakePlayer;
    }
}