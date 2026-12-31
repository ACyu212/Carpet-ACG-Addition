package com.acg.carpet.client;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;

/**
 * 客户端侧探测：Tweakeroo 的「自动切换工具」当前是否开启。
 *
 * <p>Tweakeroo 的开关只存在于客户端（{@code FeatureToggle.TWEAK_TOOL_SWITCH}），
 * 服务端无法直接读取，所以必须由客户端读出来再上报。</p>
 *
 * <p><b>为什么用反射而不是编译期依赖</b>：Tweakeroo 是可选模组，本模组不能强制要求它存在；
 * 而且它的类结构随版本变动，编译期绑定会让打包失败或运行期报 NoClassDefFoundError。
 * 反射失败一律当作「没开」，这是安全的默认值 —— 结果是"不自动换手"，而不是"乱换手"。</p>
 *
 * <p>反射结果缓存：找到就缓存方法句柄，找不到也缓存「找不到」这个结论，
 * 避免每次查询都做一遍类加载尝试（那很贵）。</p>
 */
public final class ACGTweakerooProbe
{
    /** Tweakeroo 的 mod id */
    private static final String MOD_ID = "tweakeroo";

    /** 开关所在的枚举 */
    private static final String FEATURE_TOGGLE_CLASS = "fi.dy.masa.tweakeroo.config.FeatureToggle";

    /** 自动切换工具那个枚举常量的名字 */
    private static final String TOOL_SWITCH_ENUM = "TWEAK_TOOL_SWITCH";

    /** 读取布尔值的方法名 */
    private static final String GET_BOOLEAN_VALUE = "getBooleanValue";

    /** 缓存：null = 还没探测过；FOUND = 探测过且可用；NOT_FOUND = 探测过但不可用 */
    private static volatile Method cachedGetter;
    private static volatile boolean probed;

    private ACGTweakerooProbe()
    {
    }

    /**
     * Tweakeroo 的自动切换工具当前是否开着。
     *
     * <p>没装 Tweakeroo、版本不匹配、反射失败 —— 一律返回 {@code false}。</p>
     *
     * @return true 表示「装了 Tweakeroo 且这个开关是开的」
     */
    public static boolean isToolSwitchEnabled()
    {
        Method getter = resolveGetter();
        if (getter == null)
            return false;

        try
        {
            Class<?> cls = Class.forName(FEATURE_TOGGLE_CLASS);
            Object constant = findEnumConstant(cls, TOOL_SWITCH_ENUM);
            if (constant == null)
                return false;

            Object result = getter.invoke(constant);
            return result instanceof Boolean b && b;
        }
        catch (Throwable ignored)
        {
            // 版本差异导致枚举常量改名 / 方法签名变化 / 类加载失败，全部当作没开
            return false;
        }
    }

    /**
     * 找到读取布尔值的方法，结果缓存。
     *
     * @return 可用的 {@code getBooleanValue()} 方法；不可用返回 null
     */
    private static Method resolveGetter()
    {
        if (probed)
            return cachedGetter;

        synchronized (ACGTweakerooProbe.class)
        {
            if (probed)
                return cachedGetter;

            cachedGetter = probe();
            probed = true;
            return cachedGetter;
        }
    }

    private static Method probe()
    {
        // 先看模组装没装：没装就直接放弃，避免触发类加载
        if (!FabricLoader.getInstance().isModLoaded(MOD_ID))
            return null;

        try
        {
            Class<?> cls = Class.forName(FEATURE_TOGGLE_CLASS);
            Method m = cls.getMethod(GET_BOOLEAN_VALUE);
            if (m.getReturnType() != boolean.class)
                return null;

            // 顺手确认枚举常量存在，不存在就不缓存这个方法
            if (findEnumConstant(cls, TOOL_SWITCH_ENUM) == null)
                return null;

            return m;
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    /** 从枚举里按名字取常量；取不到返回 null。 */
    private static Object findEnumConstant(Class<?> cls, String name)
    {
        if (!cls.isEnum())
            return null;

        for (Object constant : cls.getEnumConstants())
        {
            if (constant instanceof Enum<?> e && TOOL_SWITCH_ENUM.equals(e.name()))
                return constant;
        }
        return null;
    }

    /** 仅供调试：这个客户端到底有没有可用的 Tweakeroo 探测。 */
    public static boolean available()
    {
        return resolveGetter() != null;
    }
}
