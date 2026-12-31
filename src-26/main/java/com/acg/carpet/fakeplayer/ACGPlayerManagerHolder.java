package com.acg.carpet.fakeplayer;

import carpet.patches.EntityPlayerMPFake;

/**
 * ServerPlayer 上的假人动作管理器访问接口。
 * 由 ServerPlayerMixin 实现并注入到 ServerPlayer。
 */
public interface ACGPlayerManagerHolder
{
    ACGPlayerActionManager acg$getActionManager();

    /**
     * 从假人获取动作管理器。
     *
     * @return 管理器实例
     */
    static ACGPlayerActionManager of(EntityPlayerMPFake fakePlayer)
    {
        return ((ACGPlayerManagerHolder) fakePlayer).acg$getActionManager();
    }
}
