package com.acg.carpet.util;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.Set;

/**
 * 玻璃系方块集合（普通玻璃 / 遮光玻璃 / 全部染色玻璃 / 全部玻璃板）。
 * 惰性初始化：mixin 类加载可能早于 Blocks 注册，不能在类加载时读取 Blocks 字段。
 */
public final class ACGGlassBlocks
{
    private static final Set<Block> GLASS = new HashSet<>();

    private ACGGlassBlocks()
    {
    }

    public static Set<Block> get()
    {
        return GLASS;
    }

    public static boolean isGlass(Block block)
    {
        if (block == null)
            return false;
        ensureInit();
        return GLASS.contains(block);
    }

    private static void ensureInit()
    {
        synchronized (GLASS)
        {
            if (!GLASS.isEmpty())
                return;

            GLASS.add(Blocks.GLASS);
            GLASS.add(Blocks.GLASS_PANE);
            GLASS.add(Blocks.TINTED_GLASS);

            // 26.4 把 16 色染色玻璃收成了 ColorCollection，asList() 就是白到黑的原顺序
            GLASS.addAll(Blocks.STAINED_GLASS.asList());
            GLASS.addAll(Blocks.STAINED_GLASS_PANE.asList());
        }
    }
}
