package com.delta.governance.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.mapper.ChatMessageMapper;
import com.delta.common.sms.service.SmsGatewayClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatComplianceAuditServiceTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void redactsLocalPiiAndSplitsLongSessions() {
        String redacted = ChatComplianceAuditService.redactLocal("联系我 13800138000 或 test@example.com，token=abcdefghijklmnopqrstuvwxyz1234", 240);
        assertThat(redacted).doesNotContain("13800138000", "test@example.com", "abcdefghijklmnopqrstuvwxyz1234");
        assertThat(redacted).contains("[数字]", "[邮箱]", "[凭证]");

        List<ChatMessage> msgs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ChatMessage m = new ChatMessage();
            m.setId((long) (i + 1));
            m.setSessionId(101L);
            m.setSenderType("USER");
            m.setType("TEXT");
            m.setContent("消息 " + i);
            m.setCreatedAt(LocalDateTime.of(2026, 12, 5, 10, i));
            msgs.add(m);
        }
        List<Map<String, Object>> sessions = ChatComplianceAuditService.groupSessions(msgs, 2, 240);
        assertThat(sessions).hasSize(3);
        assertThat(sessions.get(0).get("sessionRef")).isEqualTo("S-101");
        assertThat(sessions.get(1).get("sessionRef")).isEqualTo("S-101-P2");
        assertThat(sessions.get(2).get("sessionRef")).isEqualTo("S-101-P3");
    }

    @Test
    void skipsBeforeConfiguredAuditHour() {
        ChatMessageMapper mapper = mock(ChatMessageMapper.class);
        SmsGatewayClient sms = mock(SmsGatewayClient.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(sms.configured()).thenReturn(true);
        when(sms.authorityUri(anyString())).thenReturn(URI.create("https://auth.example.com/api/client/chat-audit/policy"));
        when(sms.signedGetRequest(any())).thenReturn(HttpRequest.newBuilder(URI.create("https://auth.example.com/api/client/chat-audit/policy")).GET());
        when(redis.hasKey(anyString())).thenReturn(false);

        Clock clock = Clock.fixed(Instant.parse("2026-12-06T01:15:00+08:00"), SHANGHAI);
        ChatComplianceAuditService service = new ChatComplianceAuditService(mapper, sms, redis, clock, mock(HttpClient.class)) {
            @Override
            HttpResponse<String> execute(HttpRequest request) {
                @SuppressWarnings("unchecked")
                HttpResponse<String> response = mock(HttpResponse.class);
                when(response.statusCode()).thenReturn(200);
                when(response.body()).thenReturn("{\"enabled\":true,\"auditHour\":3,\"maxSessionsPerBatch\":15,\"maxMessagesPerSession\":40,\"maxMessageChars\":240}");
                return response;
            }
        };

        assertThat(service.runYesterdayIfDue()).isFalse();
        verify(mapper, never()).selectList(any());
    }

    @Test
    void submitsYesterdayMessagesAndMarksDoneInRedis() {
        ChatMessageMapper mapper = mock(ChatMessageMapper.class);
        SmsGatewayClient sms = mock(SmsGatewayClient.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.hasKey(anyString())).thenReturn(false);
        when(sms.configured()).thenReturn(true);
        when(sms.currentInstanceId()).thenReturn("11111111-1111-1111-1111-111111111111");
        when(sms.authorityUri(anyString())).thenAnswer(inv -> URI.create("https://auth.example.com" + inv.getArgument(0)));
        when(sms.signedGetRequest(any())).thenAnswer(inv -> HttpRequest.newBuilder(inv.getArgument(0)).GET());
        List<String> postedPayloads = new ArrayList<>();
        when(sms.signedJsonRequest(any(), anyString())).thenAnswer(inv -> {
            postedPayloads.add(inv.getArgument(1));
            return HttpRequest.newBuilder(inv.getArgument(0)).POST(HttpRequest.BodyPublishers.ofString(inv.getArgument(1)));
        });

        ChatMessage msg = new ChatMessage();
        msg.setId(88L);
        msg.setSessionId(42L);
        msg.setSenderType("PLAYER");
        msg.setType("TEXT");
        msg.setContent("老板加我手机 13800138000 私下转");
        msg.setCreatedAt(LocalDateTime.of(2026, 12, 5, 21, 30));
        when(mapper.selectList(any())).thenReturn(List.of(msg));

        Clock clock = Clock.fixed(Instant.parse("2026-12-06T04:15:00+08:00"), SHANGHAI);
        ChatComplianceAuditService service = new ChatComplianceAuditService(mapper, sms, redis, clock, mock(HttpClient.class)) {
            @Override
            HttpResponse<String> execute(HttpRequest request) {
                @SuppressWarnings("unchecked")
                HttpResponse<String> response = mock(HttpResponse.class);
                when(response.statusCode()).thenReturn(200);
                if (request.uri().getPath().endsWith("/policy")) {
                    when(response.body()).thenReturn("{\"enabled\":true,\"auditHour\":3,\"maxSessionsPerBatch\":15,\"maxMessagesPerSession\":40,\"maxMessageChars\":240}");
                } else {
                    when(response.body()).thenReturn("{\"accepted\":true,\"totalFlagged\":1,\"alertQueued\":true}");
                }
                return response;
            }
        };

        assertThat(service.runYesterdayIfDue()).isTrue();
        assertThat(postedPayloads).hasSize(1);
        JSONObject posted = JSON.parseObject(postedPayloads.get(0));
        assertThat(posted.getString("auditDate")).isEqualTo(LocalDate.of(2026, 12, 5).toString());
        assertThat(posted.getBoolean("finalBatch")).isTrue();
        assertThat(postedPayloads.get(0)).doesNotContain("13800138000");
        verify(valueOps).set(org.mockito.ArgumentMatchers.contains("2026-12-05"), org.mockito.ArgumentMatchers.eq("1"), any());
    }
}
