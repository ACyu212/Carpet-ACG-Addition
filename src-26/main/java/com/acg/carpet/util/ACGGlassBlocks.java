package com.acg.carpet.util;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ColorCollection;

import java.util.HashSet;
import java.util.Set;

/**
 * 玻璃系方块集合（普通玻璃 / 遮光玻璃 / 全部染色玻璃 / 全部玻璃板）。
 *
 * <p>26.x 起 16 色不再各有一个常量，而是合并成 {@code Blocks.STAINED_GLASS} 这样的
 * {@link ColorCollection}。所以这里先把收藏集展开成 16 个方块再加进来。</p>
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

            // 16 色染色玻璃 / 玻璃板：ColorCollection 是 record，逐色取字段
            addCollection(Blocks.STAINED_GLASS);
            addCollection(Blocks.STAINED_GLASS_PANE);
        }
    }

    /** 把 ColorCollection 里的 16 个方块全部展开加进集合。 */
    private static void addCollection(ColorCollection<Block> colors)
    {
        GLASS.add(colors.white());
        GLASS.add(colors.orange());
        GLASS.add(colors.magenta());
        GLASS.add(colors.lightBlue());
        GLASS.add(colors.yellow());
        GLASS.add(colors.lime());
        GLASS.add(colors.pink());
        GLASS.add(colors.gray());
        GLASS.add(colors.lightGray());
        GLASS.add(colors.cyan());
        GLASS.add(colors.purple());
        GLASS.add(colors.blue());
        GLASS.add(colors.brown());
        GLASS.add(colors.green());
        GLASS.add(colors.red());
        GLASS.add(colors.black());
    }
}
