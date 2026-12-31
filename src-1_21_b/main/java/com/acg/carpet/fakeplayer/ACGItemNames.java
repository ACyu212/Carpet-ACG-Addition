package com.acg.carpet.fakeplayer;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/**
 * 物品中文名表。
 * <p>
 * 服务端 jar 内只有 en_us 语言文件，没有 zh_cn，所以中文名由 mod 自带：
 * 资源 assets/carpetacg/itemnames/zh_cn.json 是 {@code {"minecraft:id":"中文名"}} 的紧凑映射，
 * 从 1.21.11 官方客户端资源包（assetIndex 29）中抽取生成。
 * 仅用于界面展示与中文搜索，不影响任何游戏逻辑。
 */
public final class ACGItemNames
{
    private static final String RESOURCE = "assets/carpetacg/itemnames/zh_cn.json";

    /** 惰性加载：首次使用时读取，之后复用 */
    private static Map<String, String> names;

    private ACGItemNames()
    {
    }

    /** 取表；加载失败时返回空表（服务器零输出原则，不打印日志） */
    private static Map<String, String> table()
    {
        if (names != null)
            return names;
        try (InputStream in = ACGItemNames.class.getClassLoader().getResourceAsStream(RESOURCE))
        {
            if (in == null)
            {
                names = Collections.emptyMap();
                return names;
            }
            Map<String, String> loaded = new Gson().fromJson(
                    new InputStreamReader(in, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, String>>() {}.getType());
            names = loaded == null ? Collections.emptyMap() : loaded;
        }
        catch (IOException | RuntimeException e)
        {
            names = Collections.emptyMap();
        }
        return names;
    }

    /** 物品的中文名；没有则返回 null */
    public static String get(Item item)
    {
        return table().get(BuiltInRegistries.ITEM.getKey(item).toString());
    }

    /** 物品的中文名；没有则退回注册名 */
    public static String getOrId(Item item)
    {
        String name = get(item);
        return name != null ? name : BuiltInRegistries.ITEM.getKey(item).toString();
    }
}
