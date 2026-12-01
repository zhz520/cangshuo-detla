package com.delta.admin.chat;

import com.delta.common.chat.controller.ChatController;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.chat.handler.ChatWebSocketHandler;
import com.delta.common.chat.service.ChatAccessService;
import com.delta.common.chat.service.ChatServiceImpl;
import com.delta.common.chat.service.ChatSmsReminderService;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.customer.CsRoutingService;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.sms.service.SmsGatewayClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ChatSmsReminderSwitchTest {
    private static final String KEY = "chat.sms_remind.enabled";
    private static final long USER = ChatParticipantId.encodeUser(7), PLAYER = ChatParticipantId.encodePlayer(9);
    private static final String USER_COOLDOWN = "chat:sms:reminder:cooldown:USER:7";
    private final ChatServiceImpl rooms = mock(ChatServiceImpl.class);
    private final CrossModuleMapper config = mock(CrossModuleMapper.class);
    private final RedisService cooldown = mock(RedisService.class);
    private final JdbcTemplate wallet = mock(JdbcTemplate.class);
    private final SmsGatewayClient gateway = mock(SmsGatewayClient.class);
    private final RateLimitService limits = mock(RateLimitService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        var reminders = new ChatSmsReminderService(rooms, config, cooldown, wallet);
        ReflectionTestUtils.setField(reminders, "smsGateway", gateway);
        var api = new ChatController(rooms, reminders, mock(ChatAccessService.class), limits,
                mock(CsRoutingService.class), mock(com.delta.common.chat.service.ChatMembershipViews.class), mock(ChatWebSocketHandler.class));
        mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new GlobalExceptionHandler()).build();
        var room = new ChatSession();
        room.setId(31L);
        room.setId1(USER);
        room.setId2(PLAYER);
        room.setStatus("ACTIVE");
        when(rooms.getOne(any(), eq(false))).thenReturn(room);
    }

    @AfterEach void clearIdentity() { SecurityContextHolder.clearContext(); }

    private ResultActions send(String role, long id) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", id, "userType", role), null, List.of()));
        return mvc.perform(post("/common/chat/sms-reminder").param("chatRole", role)
                .contentType(MediaType.APPLICATION_JSON).content("{\"sessionId\":31,\"reminderCode\":\"CS_MESSAGE_REMINDER\"}"));
    }

    @Test void disabledBeforeEntryDoesNotConsumeQuotaOrTouchTheRoom() throws Exception {
        when(config.selectConfigValue(KEY)).thenReturn("false");
        send("PLAYER", 9).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("聊天短信提醒已关闭"));
        verifyNoInteractions(rooms, limits, cooldown, wallet, gateway);
    }

    @Test void switchClosedAfterAdmissionStillStopsBeforeCooldownChargeAndDelivery() throws Exception {
        when(config.selectConfigValue(KEY)).thenReturn("true", "false");
        send("PLAYER", 9).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("聊天短信提醒已关闭"));
        verify(limits).check("chat-sms-sender:" + PLAYER, 5, 3600);
        verify(config, never()).selectPhoneByEncodedId(anyLong());
        verifyNoInteractions(cooldown, wallet, gateway);
    }

    @ParameterizedTest @NullSource @ValueSource(strings = "true")
    void absentOrEnabledSwitchStillUsesBothRateLimitsAndTheOriginalTemplate(String setting) throws Exception {
        when(config.selectConfigValue(KEY)).thenReturn(setting);
        when(config.selectPhoneByEncodedId(PLAYER)).thenReturn("test-recipient");
        when(gateway.enabled()).thenReturn(true);
        when(cooldown.tryLock(USER_COOLDOWN, 600, TimeUnit.SECONDS)).thenReturn(true);
        send("USER", 7).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        verify(limits).check("chat-sms-sender:" + USER, 5, 3600);
        verify(limits).check("chat-sms-ip:127.0.0.1", 20, 3600);
        verify(gateway).send(eq("chat_cs_message_reminder"), eq("test-recipient"), eq(Map.of()), startsWith("chat:31:USER:"));
        verify(cooldown, never()).unlock(USER_COOLDOWN);
        verifyNoInteractions(wallet);
    }

    @Test void enablingDoesNotBypassRoomMembershipOrCooldown() throws Exception {
        when(config.selectConfigValue(KEY)).thenReturn("true");
        send("USER", 8).andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("无权限操作该会话"));
        verifyNoInteractions(cooldown, wallet, gateway);
        when(config.selectPhoneByEncodedId(PLAYER)).thenReturn("test-recipient");
        when(gateway.enabled()).thenReturn(true);
        send("USER", 7).andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("每10分钟只能发送一次短信提醒"));
        verify(cooldown).tryLock(USER_COOLDOWN, 600, TimeUnit.SECONDS);
        verify(gateway, never()).send(anyString(), anyString(), anyMap(), anyString());
        verifyNoInteractions(wallet);
    }
}
