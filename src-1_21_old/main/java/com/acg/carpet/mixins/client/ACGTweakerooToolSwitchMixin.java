package com.acg.carpet.mixins.client;

import com.acg.carpet.util.ACGGlassBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 挖玻璃时让本模组压过 Tweakeroo 的自动切换工具。
 *
 * <h2>问题</h2>
 * Tweakeroo 的 {@code tweakToolSwitch} 在 {@code startDestroyBlock} 里调
 * {@code InventoryUtils.trySwitchToEffectiveTool(pos)}，按原版规则选工具。
 * 玻璃属于 {@code mineable/pickaxe}，所以它选镐子（或任意工具如铲子），
 * <b>永远不选斧子</b> —— 斧子对玻璃不是"正确工具"。
 *
 * <p>而本模组的秒破玻璃要求手持效率 V 斧，服务端会把人手改回斧子。
 * 两边每 tick 互相覆盖，表现为「铲子 → 镐子 → 斧子」的可见抖动。</p>
 *
 * <h2>做法</h2>
 * 直接拦 Tweakeroo 的 {@code trySwitchToEffectiveTool}：
 *
 * <ul>
 *   <li>目标不是玻璃 → 放行，Tweakeroo 正常工作</li>
 *   <li><b>快捷栏里没有效率 V 斧 → 放行</b>，让 Tweakeroo 切到镐子/铲子，原版行为不变</li>
 *   <li>有斧子 → 我们抢先切到斧子，并取消 Tweakeroo 的这次调用</li>
 * </ul>
 *
 * <p>「没有斧子就放行」这条是关键：否则玩家没带斧子挖玻璃时，
 * Tweakeroo 本来能帮着切镐子，却被我们拦掉，反而更差。</p>
 *
 * <h2>可选依赖</h2>
 * {@code targets} 用字符串 + {@code remap = false}，且 mixin 配置里设
 * {@code required = false} —— 没装 Tweakeroo 时这个 mixin 直接不生效，
 * 不会导致启动崩溃。Tweakeroo 改版后方法名变了，也只是静默失效（退回原来的抖动行为）。
 */
@Mixin(targets = "fi.dy.masa.tweakeroo.util.InventoryUtils", remap = false)
public class ACGTweakerooToolSwitchMixin
{
    /** 快捷栏槽位数 */
    private static final int HOTBAR_SIZE = 9;

    @Inject(method = "trySwitchToEffectiveTool", at = @At("HEAD"), cancellable = true)
    private static void acgGlassTakesPriority(BlockPos pos, CallbackInfo ci)
    {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null)
            return;

        // 不是玻璃：让 Tweakeroo 按原版规则处理
        if (!ACGGlassBlocks.isGlass(mc.level.getBlockState(pos).getBlock()))
            return;

        // 快捷栏里没有效率 V 斧：也让 Tweakeroo 处理（它会切镐子/铲子，这是正确行为）
        int axeSlot = findQualifiedAxeSlot(player);
        if (axeSlot < 0)
            return;

        // 有斧子：抢先把手持槽切到斧子，并阻止 Tweakeroo 再切
        Inventory inventory = player.getInventory();
        // 1.21 ~ 1.21.4 的 Inventory 只有 public int selected 字段；
        // getSelectedSlot()/setSelectedSlot(int) 是 1.21.5 才加的
        if (inventory.selected != axeSlot)
        {
            inventory.selected = axeSlot;
            if (mc.getConnection() != null)
                mc.getConnection().send(new ServerboundSetCarriedItemPacket(axeSlot));
        }
        ci.cancel();
    }

    /**
     * 在快捷栏里找效率 V 的钻石斧 / 下界合金斧。
     *
     * @return 槽位下标；找不到返回 -1
     */
    private static int findQualifiedAxeSlot(LocalPlayer player)
    {
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < HOTBAR_SIZE; slot++)
        {
            ItemStack stack = inventory.getItem(slot);
            // 客户端也要能用同一套判定：这里不能走服务端才有的附魔查询路径，
            // 所以直接复用 ACGGlassAxeSwitcher 的静态方法（它接受 Player，客户端 LocalPlayer 也是 Player）
            if (com.acg.carpet.util.ACGGlassAxeSwitcher.isQualifiedAxe(player, stack))
                return slot;
        }
        return -1;
    }
}
