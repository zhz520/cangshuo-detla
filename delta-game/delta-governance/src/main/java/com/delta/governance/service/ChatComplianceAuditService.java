package com.delta.governance.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.mapper.ChatMessageMapper;
import com.delta.common.sms.service.SmsGatewayClient;
import com.delta.common.tenant.LeasedTenantJobs;
import com.delta.common.tenant.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 每日定时将前一日脱敏后的文本聊天记录分批提交至授权中心进行 AI 合规审查。
 * 授权中心仅做合规研判并在检出违法违规时邮件告警授权中心运营人员，不留存客户完整聊天档案。
 */
@Slf4j
@Service
public class ChatComplianceAuditService {
    private static final String POLICY_PATH = "/api/client/chat-audit/policy";
    private static final String DAILY_PATH = "/api/client/chat-audit/daily";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> AUDITED_SENDERS = Set.of("USER", "PLAYER", "CS");
    private static final int MAX_BATCH_BYTES = 44_000;
    private static final int MAX_MESSAGES_PER_DAY = 8_000;
    private static final Duration DONE_TTL = Duration.ofHours(72);

    private static final Pattern FORMAT_CONTROLS = Pattern.compile("\\p{Cf}");
    private static final Pattern LINK_PATTERN = Pattern.compile("(?iu)(?:https?://|www\\.)[^\\s<>\"“”，。；！？、,;!?]+");
    private static final Pattern CREDENTIAL_PATTERN = Pattern.compile("(?iu)((?:bearer|验证码|密码|口令|授权码|token|api[ _-]?key|secret|微信号|QQ号|账号)\\s*(?:[:=是为]\\s*)?)[A-Za-z0-9._~+/=@!#$%^-]{3,}");
    private static final Pattern PERSONAL_FIELD = Pattern.compile("(?u)((?:真实姓名|姓名|联系人|收货人|收件人|持卡人|地址|住址|证件号|身份证号|护照号)\\s*[:=是为]?\\s*)[^\\s，。；,;]{2,80}");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("[\\w.+-]+@(?:[\\w-]+\\.)+[A-Za-z]{2,}");
    private static final Pattern LONG_NUMBER_PATTERN = Pattern.compile("\\+?\\d(?:[ \\t().-]*\\d){6,}[xX]?");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\\b[A-Za-z0-9_-]{24,}\\b");

    public record AuditPolicy(boolean enabled, int auditHour, int maxSessionsPerBatch, int maxMessagesPerSession, int maxMessageChars) {}

    private final ChatMessageMapper chatMessageMapper;
    private final SmsGatewayClient smsGateway;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final HttpClient httpClient;

    @Autowired
    public ChatComplianceAuditService(ChatMessageMapper chatMessageMapper,
                                      SmsGatewayClient smsGateway,
                                      @Autowired(required = false) StringRedisTemplate redis) {
        this(chatMessageMapper, smsGateway, redis, Clock.system(ZONE),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
    }

    ChatComplianceAuditService(ChatMessageMapper chatMessageMapper,
                               SmsGatewayClient smsGateway,
                               StringRedisTemplate redis,
                               Clock clock,
                               HttpClient httpClient) {
        this.chatMessageMapper = chatMessageMapper;
        this.smsGateway = smsGateway;
        this.redis = redis;
        this.clock = clock;
        this.httpClient = httpClient;
    }

    public boolean runYesterdayIfDue() {
        if (!smsGateway.configured()) return false;
        LocalDate auditDate = LocalDate.now(clock).minusDays(1);
        String doneKey = doneRedisKey(auditDate);
        if (isAlreadyDone(doneKey)) return false;

        AuditPolicy policy = fetchPolicy();
        if (policy == null || !policy.enabled()) return false;
        if (LocalTime.now(clock).getHour() < policy.auditHour()) return false;

        LocalDateTime start = auditDate.atStartOfDay();
        LocalDateTime end = auditDate.plusDays(1).atStartOfDay();
        List<ChatMessage> messages = chatMessageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .ge(ChatMessage::getCreatedAt, start)
                .lt(ChatMessage::getCreatedAt, end)
                .eq(ChatMessage::getType, "TEXT")
                .in(ChatMessage::getSenderType, AUDITED_SENDERS)
                .orderByAsc(ChatMessage::getSessionId)
                .orderByAsc(ChatMessage::getId)
                .last("LIMIT " + (MAX_MESSAGES_PER_DAY + 1)));
        if (messages.size() > MAX_MESSAGES_PER_DAY) {
            throw new IllegalStateException("chat compliance daily message limit exceeded; audit not completed");
        }

        List<Map<String, Object>> sessions = groupSessions(messages, policy.maxMessagesPerSession(), policy.maxMessageChars());
        List<List<Map<String, Object>>> batches = splitIntoBatches(sessions, policy.maxSessionsPerBatch(), auditDate, smsGateway.currentInstanceId());

        if (batches.isEmpty()) {
            submitBatch(auditDate, 0, true, List.of());
        } else {
            for (int i = 0; i < batches.size(); i++) {
                LeasedTenantJobs.checkpoint();
                submitBatch(auditDate, i, i == batches.size() - 1, batches.get(i));
            }
        }
        markDone(doneKey);
        return true;
    }

    AuditPolicy fetchPolicy() {
        try {
            URI uri = smsGateway.authorityUri(POLICY_PATH);
            HttpRequest request = smsGateway.signedGetRequest(uri)
                    .timeout(Duration.ofSeconds(10))
                    .build();
            HttpResponse<String> response = execute(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("chat compliance policy fetch failed status={}", response.statusCode());
                return null;
            }
            JSONObject obj = JSON.parseObject(response.body());
            if (obj == null) return null;
            boolean enabled = obj.getBooleanValue("enabled");
            int hour = clamp(obj.getIntValue("auditHour", 3), 0, 23);
            int maxSessions = clamp(obj.getIntValue("maxSessionsPerBatch", 15), 1, 15);
            int maxMessages = clamp(obj.getIntValue("maxMessagesPerSession", 40), 1, 40);
            int maxChars = clamp(obj.getIntValue("maxMessageChars", 240), 60, 240);
            return new AuditPolicy(enabled, hour, maxSessions, maxMessages, maxChars);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("chat compliance policy fetch error: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    void submitBatch(LocalDate auditDate, int batchIndex, boolean finalBatch, List<Map<String, Object>> sessions) {
        Map<String, Object> payload = buildPayload(smsGateway.currentInstanceId(), auditDate, batchIndex, finalBatch, sessions);
        String raw = JSON.toJSONString(payload);
        if (raw.getBytes(StandardCharsets.UTF_8).length > 65_536) {
            throw new IllegalStateException("chat compliance batch exceeds the Authority byte limit");
        }
        try {
            URI uri = smsGateway.authorityUri(DAILY_PATH);
            HttpRequest request = smsGateway.signedJsonRequest(uri, raw)
                    .timeout(Duration.ofSeconds(35))
                    .build();
            HttpResponse<String> response = execute(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("chat compliance submit failed status=" + response.statusCode());
            }
            JSONObject receipt;
            try {
                receipt = JSON.parseObject(response.body());
            } catch (RuntimeException invalid) {
                throw new IllegalStateException("chat compliance returned invalid receipt");
            }
            if (receipt == null || !Boolean.TRUE.equals(receipt.get("accepted"))) {
                throw new IllegalStateException("chat compliance batch was not accepted");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("chat compliance submit interrupted", e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("chat compliance submit failed", e);
        }
    }

    HttpResponse<String> execute(HttpRequest request) throws Exception {
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    static List<Map<String, Object>> groupSessions(List<ChatMessage> messages, int maxMessagesPerSession, int maxChars) {
        if (messages == null || messages.isEmpty()) return List.of();
        Map<Long, List<Map<String, Object>>> bySession = new LinkedHashMap<>();
        for (ChatMessage msg : messages) {
            if (msg == null || msg.getSessionId() == null) continue;
            String sender = msg.getSenderType() == null ? "" : msg.getSenderType().trim().toUpperCase(Locale.ROOT);
            if (!AUDITED_SENDERS.contains(sender)) continue;
            String redacted = redactLocal(msg.getContent(), maxChars);
            if (redacted.isEmpty()) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("senderType", sender);
            item.put("text", redacted);
            item.put("at", msg.getCreatedAt() == null ? "" : msg.getCreatedAt().format(TS));
            bySession.computeIfAbsent(msg.getSessionId(), k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (var entry : bySession.entrySet()) {
            List<Map<String, Object>> all = entry.getValue();
            int part = 1;
            for (int start = 0; start < all.size(); start += maxMessagesPerSession) {
                int end = Math.min(all.size(), start + maxMessagesPerSession);
                String ref = part == 1 ? "S-" + entry.getKey() : "S-" + entry.getKey() + "-P" + part;
                Map<String, Object> session = new LinkedHashMap<>();
                session.put("sessionRef", ref);
                session.put("messages", new ArrayList<>(all.subList(start, end)));
                result.add(session);
                part++;
            }
        }
        return result;
    }

    static List<List<Map<String, Object>>> splitIntoBatches(List<Map<String, Object>> sessions,
                                                            int maxSessionsPerBatch,
                                                            LocalDate auditDate,
                                                            String instanceId) {
        if (sessions.isEmpty()) return List.of();
        List<List<Map<String, Object>>> batches = new ArrayList<>();
        List<Map<String, Object>> current = new ArrayList<>();
        for (Map<String, Object> session : sessions) {
            if (!current.isEmpty()) {
                List<Map<String, Object>> candidate = new ArrayList<>(current);
                candidate.add(session);
                int bytes = JSON.toJSONString(buildPayload(instanceId, auditDate, batches.size(), false, candidate))
                        .getBytes(StandardCharsets.UTF_8).length;
                if (candidate.size() > maxSessionsPerBatch || bytes > MAX_BATCH_BYTES) {
                    batches.add(current);
                    current = new ArrayList<>();
                }
            }
            current.add(session);
        }
        if (!current.isEmpty()) batches.add(current);
        return batches;
    }

    static String redactLocal(String text, int maxChars) {
        if (text == null) return "";
        String cleaned = FORMAT_CONTROLS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("").trim();
        if (cleaned.isEmpty()) return "";
        cleaned = LINK_PATTERN.matcher(cleaned).replaceAll("[链接]");
        cleaned = CREDENTIAL_PATTERN.matcher(cleaned).replaceAll("$1[凭证]");
        cleaned = PERSONAL_FIELD.matcher(cleaned).replaceAll("$1[个人信息]");
        cleaned = EMAIL_PATTERN.matcher(cleaned).replaceAll("[邮箱]");
        cleaned = LONG_NUMBER_PATTERN.matcher(cleaned).replaceAll("[数字]");
        cleaned = TOKEN_PATTERN.matcher(cleaned).replaceAll("[凭证]");
        int end = cleaned.offsetByCodePoints(0, Math.min(maxChars, cleaned.codePointCount(0, cleaned.length())));
        return cleaned.substring(0, end);
    }

    private static Map<String, Object> buildPayload(String instanceId, LocalDate auditDate, int batchIndex,
                                                    boolean finalBatch, List<Map<String, Object>> sessions) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("instanceId", instanceId);
        payload.put("auditDate", auditDate.toString());
        payload.put("batchIndex", batchIndex);
        payload.put("finalBatch", finalBatch);
        payload.put("sessions", sessions);
        return payload;
    }

    private String doneRedisKey(LocalDate auditDate) {
        String scope = TenantContext.currentIdOrNull();
        return "chat:audit:done:" + (scope == null || scope.isBlank() ? "single" : scope) + ":" + auditDate;
    }

    private boolean isAlreadyDone(String key) {
        if (redis == null) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey(key));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void markDone(String key) {
        if (redis == null) return;
        try {
            redis.opsForValue().set(key, "1", DONE_TTL);
        } catch (RuntimeException e) {
            log.warn("chat compliance done marker write failed: {}", e.getMessage());
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
