package com.acg.carpet.fakeplayer.action;

import carpet.patches.EntityPlayerMPFake;

/**
 * 假人动作基类。每个游戏刻 tick 一次。
 */
public abstract class ACGPlayerAction
{
    private final EntityPlayerMPFake fakePlayer;

    public ACGPlayerAction(EntityPlayerMPFake fakePlayer)
    {
        this.fakePlayer = fakePlayer;
    }

    /** 每个游戏刻执行 */
    public abstract void tick();

    /**
     * 假人打开了新界面时立刻调用一次（在 openMenu 返回的当下）。
     *
     * <p>默认不做事。需要"一打开界面就处理"的动作（比如交易）要重写它 ——
     * 因为一个 tick 内可能连开好几个界面，只靠 tick 会漏掉中间那些
     * （它们的界面在同一 tick 内被后来的覆盖，压根没有属于自己的 tick）。</p>
     */
    public void onMenuOpened()
    {
    }

    /** 动作被设置为当前动作时调用 */
    public void onAssign()
    {
    }

    /** 动作被替换/停止时调用 */
    public void onStop()
    {
    }

    /** 动作是否已经完成（完成后管理器会自动停止） */
    public boolean isDone()
    {
        return false;
    }

    protected EntityPlayerMPFake getFakePlayer()
    {
        return this.fakePlayer;
    }
}
