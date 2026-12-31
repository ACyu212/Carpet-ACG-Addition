package com.acg.carpet.util;

/**
 * 名单界面在"打开界面包"里携带的标题标记。
 *
 * 客户端没法从 MenuType 判断这是不是我们的界面（服务端沿用的是原版 GENERIC_9x6），
 * 所以借标题当标记：服务端用下面这个固定字符串开界面，客户端 MenuScreens 的 mixin
 * 认出标记后替换成自绘界面。玩家看到的标题由客户端界面自己画，不会看到这串标记。
 */
public final class ACGListTitles
{
    public static final String TRADE = "acg:tradelist";

    private ACGListTitles()
    {
    }

    public static boolean isList(String title)
    {
        return TRADE.equals(title);
    }
}
