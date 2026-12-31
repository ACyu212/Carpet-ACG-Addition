package com.acg.carpet.fakeplayer.action;

import carpet.patches.EntityPlayerMPFake;

/**
 * 空动作：什么都不做。默认状态与停止后状态。
 */
public class ACGStopAction extends ACGPlayerAction
{
    public ACGStopAction(EntityPlayerMPFake fakePlayer)
    {
        super(fakePlayer);
    }

    @Override
    public void tick()
    {
        // 空操作
    }

    @Override
    public boolean isDone()
    {
        return true;
    }
}
