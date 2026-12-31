package com.acg.carpet;

import carpet.CarpetExtension;
import carpet.CarpetServer;
import carpet.api.settings.SettingsManager;
import com.acg.carpet.command.ACGListCommand;
import com.acg.carpet.fakeplayer.ACGItemLists;
import com.acg.carpet.fakeplayer.ACGTradeableItems;
import com.acg.carpet.util.ACGProfessionOffers;
import com.acg.carpet.util.ACGQmsgSender;
import com.acg.carpet.util.ACGChunkLoadRange;
import com.acg.carpet.util.ACGLog;
import com.acg.carpet.util.ACGQmsgConfig;
import com.acg.carpet.util.ACGWorldEaterHelper;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

public class CarpetACGAdditionExtension implements CarpetExtension
{
    private static final Map<String, String> EMPTY = Collections.emptyMap();

    @Override
    public void onGameStarted()
    {
        // 把规则注册进 Carpet 主 settingsManager，规则显示在 /carpet 命令下
        // （而不是单独的 /carpetacg 命令）
        CarpetServer.settingsManager.parseSettingsClass(CarpetACGAdditionSettings.class);
    }

    @Override
    public void onServerLoaded(MinecraftServer server)
    {
        // 日志只写文件（<服务器目录>/logs/carpetacg.log），不向控制台输出
        ACGLog.initServer(server);
        ACGLog.info("server loaded, logs enabled");
        // 读取全局 tradelist 名单（世界存档目录 carpetacg_lists.conf）
        ACGItemLists.load(server);
        ACGChunkLoadRange.clearAll();
        // Qmsg 凭据跟存档走：每个存档一份 <存档目录>/carpetacg-qmsg.json。
        // 以前放 config/ 下是整个游戏目录共用的，新存档会显示「已绑定」，
        // 看起来像自动继承，实际是读到了上一个存档的凭据。
        ACGQmsgConfig.load(server);
    }

    @Override
    public void onServerLoadedWorlds(MinecraftServer server)
    {
        // 监控区绑定具体维度，等全部世界创建后才能恢复。
        ACGWorldEaterHelper.load(server);
    }

    @Override
    public void onTick(MinecraftServer server)
    {
        ACGChunkLoadRange.tick(server);
        ACGQmsgSender.updateEnabled(CarpetACGAdditionSettings.worldEater
                && !"false".equals(CarpetACGAdditionSettings.worldEaterQQ));
        // 根据服务端记录的排水机位移检查落后和超时。
        ACGWorldEaterHelper.onServerTick(server);
        // 定期保存更新后的监控数据。
        if (server.getTickCount() % 200 == 0)
            ACGWorldEaterHelper.save();
    }

    @Override
    public void onPlayerLoggedIn(ServerPlayer player)
    {
        ACGWorldEaterHelper.joined(player);
    }

    @Override
    public void onPlayerLoggedOut(ServerPlayer player)
    {
        ACGChunkLoadRange.forget(player);
    }

    @Override
    public void onServerClosed(MinecraftServer server)
    {
        ACGChunkLoadRange.clearAll();
        ACGItemLists.unload();
        ACGTradeableItems.unload();
        ACGProfessionOffers.unload();
        // 关服前最后存一次，保证刚才的坐标不丢
        ACGWorldEaterHelper.save();
        ACGWorldEaterHelper.unload();
        // 存档关闭就丢掉内存里的 Qmsg 凭据，避免下一个存档继承
        ACGQmsgConfig.unload();
    }

    @Override
    public void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext commandBuildContext)
    {
        // 根命令 /tradelist（可用性由规则 listCommands 控制）
        ACGListCommand.register(dispatcher);
        // 世吞排水机监控与 QQ 推送命令
        ACGWorldEaterHelper.register(dispatcher);
        // 假人扩展命令 tradeitem 通过 PlayerCommandMixin 注入到原版 /player 命令树下
    }

    @Override
    public SettingsManager extensionSettingsManager()
    {
        // 不创建独立的 settings 命令，规则由 /carpet 管理
        return null;
    }

    @Override
    public String version()
    {
        return "carpetacg";
    }

    /**
     * Carpet 通过此方法读取扩展规则的中英翻译（不会自动加载 assets/lang）。
     * 若缺失，ParsedRule 构造时会因找不到 desc 语言键而抛 NPE。
     */
    @Override
    public Map<String, String> canHasTranslations(String lang)
    {
        String path = String.format("assets/carpetacg/lang/%s.json", lang);
        try (InputStream in = CarpetACGAdditionExtension.class.getClassLoader().getResourceAsStream(path))
        {
            if (in == null)
                return EMPTY; // 没有该语言文件
            Gson gson = new GsonBuilder().setLenient().create();
            return gson.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, String>>() {}.getType());
        }
        catch (IOException e)
        {
            return EMPTY;
        }
    }
}
