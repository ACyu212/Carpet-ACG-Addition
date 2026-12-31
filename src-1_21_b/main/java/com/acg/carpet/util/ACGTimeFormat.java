package com.acg.carpet.util;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.Locale;

/**
 * 时间显示：统一成「分:秒」比值（1 分 30 秒 → {@code 1:30}）。
 *
 * <p>不足 1 秒的部分不再被整型除法吃掉：7 tick 的可疑炖菜饱和效果是 0.35 秒，
 * 显示为 {@code 0.35秒}（不套 {@code 分:秒}），不会像以前那样变成 0 秒。</p>
 *
 * <p>时长缩放对齐原版物品的 {@code POTION_DURATION_SCALE} 组件
 * （见 {@code Items} 静态初始化）：药箭 ×0.125、滞留药水 ×0.25，普通/喷溅药水 ×1。
 * 这与原版悬停提示算出来的是同一个数，不是另定一套规则。</p>
 */
public final class ACGTimeFormat
{
    private ACGTimeFormat() {
    }

    /** 药箭在原版里把效果时长缩到 1/8 */
    private static final float TIPPED_ARROW_SCALE = 0.125F;
    /** 滞留药水在原版里把效果时长缩到 1/4 */
    private static final float LINGERING_SCALE = 0.25F;

    /**
     * 该物品在原版的时长缩放系数。
     *
     * @param item 药水类物品
     * @return 1.0 / 0.25 / 0.125
     */
    public static float scaleOf(Item item)
    {
        if (item == Items.TIPPED_ARROW)
        {
            return TIPPED_ARROW_SCALE;
        }
        if (item == Items.LINGERING_POTION)
        {
            return LINGERING_SCALE;
        }
        return 1.0F;
    }

    /**
     * 把 tick 数按缩放系数换算成「分:秒」。
     *
     * @param ticks 效果原始 tick 数
     * @param scale 时长缩放系数（见 {@link #scaleOf(Item)}）
     * @return 形如 {@code 1:30}、{@code 0:07}，不足 1 秒时为 {@code 0.35秒}
     */
    public static String format(int ticks, float scale)
    {
        return formatSeconds(ticks * scale / 20.0F);
    }

    /**
     * 把秒数换算成时间显示。
     *
     * <p>规则：</p>
     * <ul>
     *   <li>≥ 1 秒：显示 {@code 分:秒}，例如 {@code 1:30}、{@code 0:07}</li>
     *   <li>&lt; 1 秒：直接显示秒数（不带前导 {@code 0:}），例如 {@code 0.35秒}</li>
     * </ul>
     *
     * @param seconds 秒数，可以带小数
     * @return 时间显示字符串
     */
    public static String formatSeconds(float seconds)
    {
        if (seconds < 0)
        {
            seconds = 0;
        }

        // 不足 1 秒：直接显示秒数（避免 0:00.35 这种奇怪格式）
        if (seconds < 1.0F)
        {
            // 0.35秒、0.5秒、0.07秒 —— 最多两位小数，去掉末尾的 0
            String s = String.format(Locale.ROOT, "%.2f", seconds);
            if (s.contains("."))
            {
                s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
            }
            return s + "秒";
        }

        int minutes = (int) (seconds / 60.0F);
        float rest = seconds - minutes * 60.0F;

        int whole = (int) rest;
        int hundredths = Math.round((rest - whole) * 100.0F);
        if (hundredths >= 100)
        {
            hundredths -= 100;
            whole += 1;
        }
        if (whole >= 60)
        {
            whole -= 60;
            minutes += 1;
        }

        if (hundredths == 0)
        {
            return String.format(Locale.ROOT, "%d:%02d", minutes, whole);
        }
        if (hundredths % 10 == 0)
        {
            return String.format(Locale.ROOT, "%d:%02d.%d", minutes, whole, hundredths / 10);
        }
        return String.format(Locale.ROOT, "%d:%02d.%02d", minutes, whole, hundredths);
    }

    /** 物品的时长直接按它自己的缩放系数换算。 */
    public static String formatFor(Item item, int ticks)
    {
        return format(ticks, scaleOf(item));
    }
}
