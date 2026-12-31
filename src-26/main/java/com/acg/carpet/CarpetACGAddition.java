package com.acg.carpet;

import carpet.CarpetServer;
import com.acg.carpet.net.ACGHandshake;
import net.fabricmc.api.ModInitializer;

public class CarpetACGAddition implements ModInitializer
{
    @Override
    public void onInitialize()
    {
        // 必须在 Carpet 启动前注册扩展（ModInitializer 早于 ServerModInitializer/ClientModInitializer）
        CarpetServer.manageExtension(new CarpetACGAdditionExtension());
        // 客户端握手：用来判断对方装没装本模组、版本够不够
        ACGHandshake.register();
    }
}
