package com.acg.carpet.util;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Qmsg 推送的凭据存储（key 与群号）。
 *
 * <h2>为什么不用 Carpet 规则存</h2>
 * Carpet 的 {@code /carpet} 会把规则值原样打出来 ——
 * {@code RuleHelper.toRuleString(Object)} 对 String 直接 {@code value.toString()}，
 * 没有任何遮挡钩子。key 放进规则就等于随时会出现在聊天栏和 {@code carpet.conf} 里，
 * 同服的任何人都能看到。
 *
 * <p>所以 key 和群号存在单独的文件里，只有 {@code /WorldEater Bind} 能写；
 * 规则 {@code worldEaterQQ} 只表示「推不推送」，是枚举，不携带凭据。</p>
 *
 * <h2>文件位置</h2>
 * {@code <存档目录>/carpetacg-qmsg.json} —— <b>每个存档独立一份</b>。
 *
 * <p>以前放在 {@code config/} 下（整个游戏目录共用），后果是新建存档后
 * {@code /WorldEaterQQ Status} 照样显示「已绑定」——那个请求来自上一个存档，
 * 看起来像是「新存档自动绑上了」，其实只是读到了全局文件。
 * 现在改成跟存档走，{@code config/} 下那份只作为迁移来源，读到就搬过来并删掉。</p>
 *
 * <h2>格式</h2>
 * <pre>
 * {
 *   "key": "xxxx",
 *   "group": "123456789"
 * }
 * </pre>
 * {@code group} 可以为空，表示推送到私聊。
 */
public final class ACGQmsgConfig
{
    private static final String FILE_NAME = "carpetacg-qmsg.json";

    /** 旧位置（游戏目录下），仅用于一次性迁移 */
    private static final String LEGACY_FILE_NAME = "carpetacg-qmsg.json";

    private static String key = "";
    private static String group = "";

    /** 当前存档的存档根目录；未加载存档时为 null */
    private static Path worldRoot;

    private ACGQmsgConfig()
    {
    }

    /**
     * 世界加载时调用：记住当前存档目录，并读取该存档自己的凭据。
     *
     * <p>每次加载都要先把内存里的值清空 —— 换存档时若不清，会把上一个存档的
     * 绑定带到新存档里，正是这次要修的问题。</p>
     */
    public static void load(MinecraftServer server)
    {
        unload();

        worldRoot = server == null ? null : server.getWorldPath(LevelResource.ROOT);

        migrateFromLegacy();

        Path path = path();
        if (path == null || !Files.isRegularFile(path))
            return;

        try
        {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            key = extract(json, "key");
            group = extract(json, "group");
        }
        catch (IOException e)
        {
            ACGLog.warn("读取 Qmsg 配置失败：" + path + " — " + e.getMessage());
        }
    }

    /** 服务器停止时调用，避免下一个存档误用这份内存值。 */
    public static void unload()
    {
        ACGQmsgSender.invalidate();
        key = "";
        group = "";
        worldRoot = null;
    }

    /**
     * 把旧版全局 {@code config/carpetacg-qmsg.json} 搬到当前存档。
     *
     * <p>只在「存档里还没有」且「旧文件存在」时搬，搬完删掉旧文件。
     * 这样升级后第一次进服的存档会继承原来的绑定，其余存档保持各自独立。</p>
     */
    private static void migrateFromLegacy()
    {
        Path current = path();
        if (current == null || !Files.notExists(current))
            return;

        Path legacy = legacyPath();
        if (legacy == null || !Files.isRegularFile(legacy))
            return;

        try
        {
            Files.createDirectories(current.getParent());
            Files.move(legacy, current);
            ACGLog.info("Qmsg 绑定已从全局配置迁移到当前存档：" + current);
        }
        catch (IOException e)
        {
            ACGLog.warn("迁移 Qmsg 配置失败：" + e.getMessage());
        }
    }

    /**
     * 写入凭据并立刻落盘。
     *
     * @param newKey    Qmsg 的 key
     * @param newGroup  群号；空字符串表示发私聊
     * @return 写入是否成功
     */
    public static boolean save(String newKey, String newGroup)
    {
        String nextKey = newKey == null ? "" : newKey.trim();
        String nextGroup = newGroup == null ? "" : newGroup.trim();

        Path path = path();
        if (path == null)
            return false;

        String json = String.format("{%n  \"key\": \"%s\",%n  \"group\": \"%s\"%n}%n", nextKey, nextGroup);
        try
        {
            Files.createDirectories(path.getParent());
            ACGStoredFile.replace(path, json);
            ACGQmsgSender.invalidate();
            key = nextKey;
            group = nextGroup;
            return true;
        }
        catch (IOException e)
        {
            ACGLog.warn("写入 Qmsg 配置失败：" + path + " — " + e.getMessage());
            return false;
        }
    }

    /** 清除凭据（文件也删掉）。 */
    public static boolean clear()
    {
        Path path = path();
        if (path == null) return false;
        try
        {
            if (!Files.notExists(path) && !Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                return false;
            Files.deleteIfExists(path);
            ACGQmsgSender.invalidate();
            key = "";
            group = "";
            return true;
        }
        catch (IOException e)
        {
            ACGLog.warn("删除 Qmsg 配置失败：" + e.getMessage());
            return false;
        }
    }

    /** 是否已经配好 key。 */
    public static boolean isBound()
    {
        return !key.isEmpty();
    }

    /** Qmsg 的 key；未配置返回空串。 */
    public static String key()
    {
        return key;
    }

    /** 目标群号；空串表示发私聊。 */
    public static String group()
    {
        return group;
    }

    /** 给玩家看的绑定状态描述，不含 key。 */
    public static String describe()
    {
        if (key.isEmpty())
            return "未绑定";

        String masked = key.length() <= 8
                ? "****"
                : key.substring(0, 4) + "****" + key.substring(key.length() - 4);

        return group.isEmpty()
                ? "已绑定到私聊（key " + masked + "）"
                : "已绑定到群 " + group + "（key " + masked + "）";
    }

    private static Path path()
    {
        Path root = worldRoot;
        if (root == null)
            return null;
        return root.resolve(FILE_NAME);
    }

    /** 旧版全局位置，仅迁移时用。 */
    private static Path legacyPath()
    {
        try
        {
            return FabricLoader.getInstance().getGameDir().resolve("config").resolve(LEGACY_FILE_NAME);
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    /**
     * 从一个扁平 JSON 对象里取字符串字段。
     *
     * <p>只需要读两个字段，不引入 Gson 的完整解析，免得为一个配置文件多一条依赖。</p>
     */
    private static String extract(String json, String field)
    {
        String needle = "\"" + field + "\"";
        int at = json.indexOf(needle);
        if (at < 0)
            return "";

        int colon = json.indexOf(':', at + needle.length());
        if (colon < 0)
            return "";

        int start = json.indexOf('"', colon);
        if (start < 0)
            return "";

        int end = json.indexOf('"', start + 1);
        if (end < 0)
            return "";

        return json.substring(start + 1, end).trim();
    }
}
