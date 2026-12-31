package com.acg.carpet.util;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * 挖玻璃时自动换到斧头。
 *
 * <p><b>只切过去，不切回来。</b>故意不做"挖完还原"：那条还原逻辑会和 Tweakeroo 的
 * 自动切换工具互相抢手 —— 两边都在改选中槽位，谁后执行听谁的，手会来回跳。
 * 交给 Tweakeroo 管还原，这里只保证"开始挖玻璃的瞬间手上是效率 V 斧"。</p>
 *
 * <p>只改「选中的快捷栏槽位」，从不在格子之间搬运物品，所以任何时刻都不会丢东西。
 * 手上已经是合格斧头时不做任何操作，因此不会每 tick 反复触发。</p>
 */
public final class ACGGlassAxeSwitcher
{
    private static final int HOTBAR_SIZE = 9;

    private ACGGlassAxeSwitcher()
    {
    }

    /**
     * 在「即将计算某个玻璃方块的破坏进度」时调用：需要就切到斧头。
     * 已经在用合格斧头 / 快捷栏里没有合格斧头时什么都不做。
     */
    public static void ensureAxe(ServerPlayer player)
    {
        Inventory inventory = player.getInventory();

        // 手上已经是合格斧头了，不用动
        int current = inventory.selected;
        if (isQualifiedAxe(player, inventory.getItem(current)))
            return;

        int axeSlot = findAxeSlot(player, inventory);
        if (axeSlot < 0)
            return;

        setSelected(player, axeSlot);
    }

    /** 是否是「附魔效率 V 的钻石斧 / 下界合金斧」。 */
    public static boolean isQualifiedAxe(Player player, ItemStack stack)
    {
        if (stack.isEmpty())
            return false;

        if (!stack.is(Items.DIAMOND_AXE) && !stack.is(Items.NETHERITE_AXE))
            return false;

        return efficiencyLevel(player, stack) >= 5;
    }

    /** 读取附魔效率等级；注册表缺失等异常情况下返回 0。 */
    public static int efficiencyLevel(Player player, ItemStack stack)
    {
        try
        {
            return EnchantmentHelper.getItemEnchantmentLevel(
                    player.level().registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.EFFICIENCY),
                    stack);
        }
        catch (RuntimeException ignored)
        {
            // 数据包删掉过 efficiency 附魔时 registryOrThrow 会抛异常，此时视为没有附魔
            return 0;
        }
    }

    private static int findAxeSlot(Player player, Inventory inventory)
    {
        for (int slot = 0; slot < HOTBAR_SIZE; slot++)
        {
            if (isQualifiedAxe(player, inventory.getItem(slot)))
                return slot;
        }
        return -1;
    }

    private static void setSelected(ServerPlayer player, int slot)
    {
        player.getInventory().selected = slot;
        // 同步给客户端，否则客户端手上显示的仍是旧物品
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
    }
}
