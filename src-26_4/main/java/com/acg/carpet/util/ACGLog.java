package com.acg.carpet.util;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import net.minecraft.server.MinecraftServer;

/**
 * 轻量日志：只写文件，不向控制台 / 服务器日志输出任何内容。
 *
 * <p>日志落在 {@code <游戏目录或服务器目录>/logs/carpetacg.log}，不写入存档，
 * 便于排查界面与输入的现场问题。写失败一律静默，不影响游戏。</p>
 */
public final class ACGLog
{
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS");
    private static final Object LOCK = new Object();

    private static Path file;

    private ACGLog()
    {
    }

    /** 服务端（含单人存档的内置服务端）启动后调用。 */
    public static void initServer(MinecraftServer server)
    {
        if (server == null)
        {
            return;
        }
        try
        {
            setFile(server.getServerDirectory().resolve("logs"));
        }
        catch (Throwable ignored)
        {
            // 静默
        }
    }

    /** 客户端调用，拿不到游戏目录时忽略。 */
    public static void initClient(File gameDirectory)
    {
        if (gameDirectory == null)
        {
            return;
        }
        try
        {
            setFile(gameDirectory.toPath().resolve("logs"));
        }
        catch (Throwable ignored)
        {
            // 静默
        }
    }

    private static void setFile(Path directory)
    {
        if (file != null)
        {
            return;
        }
        try
        {
            Files.createDirectories(directory);
            file = directory.resolve("carpetacg.log");
        }
        catch (Throwable ignored)
        {
            // 静默
        }
    }

    public static void info(String message)
    {
        write("INFO", message);
    }

    public static void warn(String message)
    {
        write("WARN", message);
    }

    // One file append for the whole incident, one timestamped line per location.
    static void warnBatch(List<String> messages)
    {
        String prefix = LocalDateTime.now().format(TIME) + " WARN ";
        append(prefix + String.join(System.lineSeparator() + prefix, messages));
    }

    public static void error(String message, Throwable throwable)
    {
        if (throwable == null)
        {
            write("ERROR", message);
            return;
        }
        // 连同完整堆栈一起写。只写 getMessage() 不够用：
        // 同一个 message 可能从很多地方抛出来，没有栈就定位不到是哪一句。
        StringWriter buffer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(buffer));
        write("ERROR", message + "\n" + buffer);
    }

    private static void write(String level, String message)
    {
        append(LocalDateTime.now().format(TIME) + " " + level + " " + message);
    }

    private static void append(String message)
    {
        Path target = file;
        if (target == null)
        {
            return;
        }
        String line = message + System.lineSeparator();
        synchronized (LOCK)
        {
            try
            {
                Files.writeString(target, line, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            catch (Throwable ignored)
            {
                // 静默：写日志本身失败不该影响游戏。这是本文件唯一该静默的地方，
                // 因为再往下没有更可靠的输出通道了。
            }
        }
    }
}
