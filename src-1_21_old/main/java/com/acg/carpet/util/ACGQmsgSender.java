package com.acg.carpet.util;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.BitSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把报警消息推送到 QQ（走 Qmsg 酱）。
 *
 * <h2>为什么用 Qmsg 而不是自建协议端</h2>
 * 自建 QQ 协议端（NapCat 之类）需要一台常开的机器，而且有封号风险。
 * Qmsg 是别人维护的推送服务，我们只需要发一个 HTTPS 请求 ——
 * 服务器不需要公网 IP，也不需要装任何东西，只要能出网。
 *
 * <h2>Qmsg 的两个坑（实测得出）</h2>
 * <ol>
 *   <li><b>提交成功不等于发出去</b>：{@code /v3/send} 立刻返回 {@code success: true}，
 *   但内容审核是异步的，真实结果要过几秒查 {@code /v3/msg/status}。
 *   状态码：{@code 0} 未回执 / {@code 1} 成功 / {@code 2} 违规 / {@code -1} 失败。
 *   所以这里发送后必须回查一次，违规要留日志。</li>
 *   <li><b>8 位及以上的连续数字会导致整条消息违规</b>：实测 7 位放行、8 位判违规。
 *   所以坐标必须经 {@link ACGCoordCodec} 做末位字母化处理。</li>
 * </ol>
 *
 * <h2>不阻塞服务器</h2>
 * HTTP 请求全部丢到一个单线程守护池里跑。发不出去、超时、DNS 失败 —— 全部只写日志，
 * 绝不让异常冒到游戏主线程。Qmsg 自身限流是每 3 秒一条，超出会返回错误，
 * 这里也做了最小间隔保护。
 */
public final class ACGQmsgSender
{
    /** Qmsg 的发送接口前缀 */
    private static final String SEND_URL = "https://qmsg.zendee.cn/v3/send/";

    /** Qmsg 的消息状态查询前缀 */
    private static final String STATUS_URL = "https://qmsg.zendee.cn/v3/msg/status/";

    /** 单条消息上限（Qmsg 是 1800，留点余量） */
    static final int MAX_MESSAGE_LENGTH = 1700;

    /** 最小发送间隔：Qmsg 限流每 3 秒一条，这里留 3.2 秒 */
    private static final long MIN_INTERVAL_MS = 3200L;

    /** 审核结果回查的延迟：给 Qmsg 一点时间跑审核 */
    private static final long STATUS_CHECK_DELAY_MS = 6000L;

    // Reserve one slot for a single notice when a burst exceeds the page budget.
    private static final int MAX_PENDING = 256;
    private static long mergedPages;
    private static final BitSet mergedZones = new BitSet(100);
    private static final Pattern ZONE = Pattern.compile("^\\[世吞 #([1-9][0-9]?)\\]");

    /** 单线程守护池：串行发送天然满足 Qmsg 的限流，也让日志顺序不乱 */
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(1, 1, 0L,
            TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(MAX_PENDING), r ->
    {
        Thread t = new Thread(r, "carpetacg-qmsg");
        t.setDaemon(true);
        return t;
    });

    /** 上次发送的时间戳，用于节流 */
    private static volatile long lastSentAt;
    private static volatile long generation;
    private static boolean enabled;

    // Called by the server thread. An in-flight HTTP request cannot be recalled.
    public static void updateEnabled(boolean next)
    {
        if (enabled && !next) invalidate();
        enabled = next;
    }

    static synchronized void invalidate()
    {
        generation++;
        mergedPages = 0;
        mergedZones.clear();
        POOL.getQueue().clear();
    }

    /** 解析出来的配置：key 与可选群号 */
    public record Config(String key, String groupId)
    {
    }

    /**
     * 从凭据文件取推送配置。
     *
     * <p>早先是从规则里读 {@code key:群号}，但 Carpet 会把规则值原样打在聊天栏里，
     * 等于每次看规则都在泄露 key。现在凭据单独存在 {@link ACGQmsgConfig} 里。</p>
     *
     * @return 解析结果；未绑定返回 null（表示不推送）
     */
    public static Config currentConfig()
    {
        if (!ACGQmsgConfig.isBound())
            return null;

        String group = ACGQmsgConfig.group();
        return new Config(ACGQmsgConfig.key(), group.isEmpty() ? null : group);
    }

    /**
     * 异步推送一条消息。立刻返回，不阻塞调用方。
     *
     * @param config  推送配置；null 表示不推送
     * @param message 消息正文（坐标请先经 {@link ACGCoordCodec} 处理）
     */
    public static void sendAsync(Config config, String message)
    {
        sendAsync(config, message, null);
    }

    /**
     * 异步推送一条消息，并且准备好了「被判违规时补发什么」。
     *
     * <p>用于报警这种「宁可少给点信息也得送到」的场合：正文里带坐标，
     * 万一被判违规，至少还能补一条纯文字的过去。</p>
     *
     * @param config   推送配置；null 表示不推送
     * @param message  首选正文
     * @param fallback 被判违规时补发的正文；null 表示不补发
     */
    public static synchronized void sendAsync(Config config, String message, String fallback)
    {
        if (config == null || message == null || message.isEmpty())
            return;

        // All submissions share this lock. The worker can only free slots, and
        // never holds the lock for I/O. Keep earlier pages in their original order.
        long session = generation;
        if (POOL.getQueue().remainingCapacity() <= 1)
        {
            Matcher zone = ZONE.matcher(message);
            if (zone.find()) mergedZones.set(Integer.parseInt(zone.group(1)));
            if (++mergedPages == 1)
                POOL.execute(() -> sendOverflowNotice(config, session));
            return;
        }

        String body = message.length() > MAX_MESSAGE_LENGTH
                ? message.substring(0, MAX_MESSAGE_LENGTH)
                : message;
        String spare = fallback == null || fallback.isEmpty() ? null
                : (fallback.length() > MAX_MESSAGE_LENGTH
                        ? fallback.substring(0, MAX_MESSAGE_LENGTH)
                        : fallback);

        POOL.execute(() -> doSend(config, body, spare, session));
    }

    private static void sendOverflowNotice(Config config, long session)
    {
        long count;
        String zones;
        synchronized (ACGQmsgSender.class)
        {
            if (session != generation) return;
            count = mergedPages;
            zones = mergedZones.isEmpty() ? "" : " 涉及编号 " + mergedZones;
            mergedPages = 0;
            mergedZones.clear();
        }
        ACGLog.warn("QQ 推送积压，已合并 " + count + " 条消息。" + zones + " 请查阅游戏内故障列表及日志。");
        doSend(config, "[MC] 世吞通知积压，部分消息已合并。" + zones
                + " 请上线用 /WorldEater Faults 查看当前故障。", null, session);
    }

    /** 实际发送 + 回查状态。跑在后台线程。 */
    private static void doSend(Config config, String message, String fallback, long session)
    {
        try
        {
            Long msgId = post(config, message, session);
            if (msgId == null || session != generation)
                return;

            // 提交成功不代表发出去：审核是异步的，必须回查
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            Thread.sleep(STATUS_CHECK_DELAY_MS);
            if (session != generation) return;
            boolean rejected = checkStatus(client, config.key(), msgId, session);

            if (rejected && fallback != null && session == generation)
            {
                ACGLog.info("原消息被判违规，补发一条不带数字的版本");
                Long spareId = post(config, fallback, session);
                if (spareId != null)
                {
                    Thread.sleep(STATUS_CHECK_DELAY_MS);
                    if (session == generation) checkStatus(client, config.key(), spareId, session);
                }
            }
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        catch (Exception e)
        {
            // 出网被禁、DNS 失败、超时 —— 全部只记日志，不影响游戏
            ACGLog.warn("QQ 推送异常：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 发一次 /v3/send。
     *
     * @return 拿到的 msgId；提交失败返回 null
     */
    private static Long post(Config config, String message, long session)
    {
        try
        {
            if (session != generation) return null;
            throttle();
            if (session != generation) return null;

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            StringBuilder form = new StringBuilder();
            form.append("msg=").append(URLEncoder.encode(message, StandardCharsets.UTF_8));
            if (config.groupId() != null && !config.groupId().isEmpty())
            {
                form.append("&group=").append(URLEncoder.encode(config.groupId(), StandardCharsets.UTF_8));
            }

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(SEND_URL + config.key()))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
                    .timeout(Duration.ofSeconds(20))
                    .build();

            if (session != generation) return null;
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (session != generation) return null;
            String json = response.body();

            if (!json.contains("\"success\":true") && !json.contains("\"success\": true"))
            {
                ACGLog.warn("QQ 推送提交失败：HTTP " + response.statusCode());
                return null;
            }

            Long msgId = extractMsgId(json);
            if (msgId == null)
                ACGLog.warn("QQ 推送已提交但没拿到 msgId");
            return msgId;
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return null;
        }
        catch (Exception e)
        {
            ACGLog.warn("QQ 推送异常：" + e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 回查审核结果。{@code data: 2} 表示内容违规。
     *
     * @return 是否被判违规
     */
    private static boolean checkStatus(HttpClient client, String key, long msgId, long session)
    {
        try
        {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(STATUS_URL + key + "?msgId=" + msgId))
                    .GET()
                    .timeout(Duration.ofSeconds(15))
                    .build();

            if (session != generation) return false;
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (session != generation) return false;
            String json = response.body();

            Matcher matcher = Pattern.compile("\"data\"\\s*:\\s*(-?\\d+)").matcher(json);
            if (!matcher.find())
                return false;

            int state = Integer.parseInt(matcher.group(1));
            switch (state)
            {
                case 1 -> ACGLog.info("QQ 推送成功（msgId " + msgId + "）");
                case 2 ->
                {
                    ACGLog.warn("QQ 推送被判违规（msgId " + msgId
                            + "）—— 消息里有连续 8 位以上数字或敏感词，请检查坐标是否做了编码");
                    return true;
                }
                case -1 -> ACGLog.warn("QQ 推送发送失败（msgId " + msgId + "）");
                default -> ACGLog.info("QQ 推送状态未回执（msgId " + msgId + "，state " + state + "）");
            }
        }
        catch (Exception e)
        {
            ACGLog.warn("QQ 推送状态查询异常：" + e.getClass().getSimpleName());
        }
        return false;
    }

    /** 保证两次发送之间至少隔 {@link #MIN_INTERVAL_MS}。 */
    private static void throttle() throws InterruptedException
    {
        long now = System.currentTimeMillis();
        long wait = lastSentAt + MIN_INTERVAL_MS - now;
        if (wait > 0)
            Thread.sleep(wait);
        lastSentAt = System.currentTimeMillis();
    }

    /** 从返回的 JSON 里抠出 msgId（{@code "data": 975020}）。 */
    private static Long extractMsgId(String json)
    {
        Matcher matcher = Pattern.compile("\"data\"\\s*:\\s*(\\d+)").matcher(json);
        if (matcher.find())
        {
            try
            {
                return Long.parseLong(matcher.group(1));
            }
            catch (NumberFormatException ignored)
            {
                return null;
            }
        }
        return null;
    }

    /** 当前队列里还有多少条待发（调试用）。 */
    public static int pendingCount()
    {
        return POOL.getQueue().size();
    }
}
