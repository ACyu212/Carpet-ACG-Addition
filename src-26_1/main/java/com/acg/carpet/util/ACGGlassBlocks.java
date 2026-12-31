package com.acg.carpet.util;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.Set;

/**
 * 玻璃系方块集合（普通玻璃 / 遮光玻璃 / 全部染色玻璃 / 全部玻璃板）。
 *
 * <p>26.1.x 里 16 色各有独立常量（WHITE_STAINED_GLASS 等）；
 * 26.2+ 才合并成 ColorCollection。这里按 26.1.x 的形态逐个登记。</p>
 *
 * <p>惰性初始化：mixin 类加载可能早于 Blocks 注册，不能在类加载时读取 Blocks 字段。</p>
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

            // 26.1.x 还没有 ColorCollection，16 色各有一个独立常量
            GLASS.add(Blocks.WHITE_STAINED_GLASS);
            GLASS.add(Blocks.ORANGE_STAINED_GLASS);
            GLASS.add(Blocks.MAGENTA_STAINED_GLASS);
            GLASS.add(Blocks.LIGHT_BLUE_STAINED_GLASS);
            GLASS.add(Blocks.YELLOW_STAINED_GLASS);
            GLASS.add(Blocks.LIME_STAINED_GLASS);
            GLASS.add(Blocks.PINK_STAINED_GLASS);
            GLASS.add(Blocks.GRAY_STAINED_GLASS);
            GLASS.add(Blocks.LIGHT_GRAY_STAINED_GLASS);
            GLASS.add(Blocks.CYAN_STAINED_GLASS);
            GLASS.add(Blocks.PURPLE_STAINED_GLASS);
            GLASS.add(Blocks.BLUE_STAINED_GLASS);
            GLASS.add(Blocks.BROWN_STAINED_GLASS);
            GLASS.add(Blocks.GREEN_STAINED_GLASS);
            GLASS.add(Blocks.RED_STAINED_GLASS);
            GLASS.add(Blocks.BLACK_STAINED_GLASS);

            GLASS.add(Blocks.WHITE_STAINED_GLASS_PANE);
            GLASS.add(Blocks.ORANGE_STAINED_GLASS_PANE);
            GLASS.add(Blocks.MAGENTA_STAINED_GLASS_PANE);
            GLASS.add(Blocks.LIGHT_BLUE_STAINED_GLASS_PANE);
            GLASS.add(Blocks.YELLOW_STAINED_GLASS_PANE);
            GLASS.add(Blocks.LIME_STAINED_GLASS_PANE);
            GLASS.add(Blocks.PINK_STAINED_GLASS_PANE);
            GLASS.add(Blocks.GRAY_STAINED_GLASS_PANE);
            GLASS.add(Blocks.LIGHT_GRAY_STAINED_GLASS_PANE);
            GLASS.add(Blocks.CYAN_STAINED_GLASS_PANE);
            GLASS.add(Blocks.PURPLE_STAINED_GLASS_PANE);
            GLASS.add(Blocks.BLUE_STAINED_GLASS_PANE);
            GLASS.add(Blocks.BROWN_STAINED_GLASS_PANE);
            GLASS.add(Blocks.GREEN_STAINED_GLASS_PANE);
            GLASS.add(Blocks.RED_STAINED_GLASS_PANE);
            GLASS.add(Blocks.BLACK_STAINED_GLASS_PANE);
        }
    }
}
