package com.delta.admin.sms;

import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.sms.service.AliyunSmsService;
import com.delta.common.sms.service.SmsGatewayClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class SmsGatewayClientTest {
    @Test
    void selfManagedAliyunModeReadsLegacySettingsAndSendsVerificationCodes() {
        CrossModuleMapper configs = Mockito.mock(CrossModuleMapper.class);
        when(configs.selectConfigValue("sms.provider.mode")).thenReturn("ALIYUN");
        when(configs.selectConfigValue("sms.aliyun.enabled")).thenReturn("true");
        when(configs.selectConfigValue("sms.aliyun.access_key_id")).thenReturn("LTAI-test");
        when(configs.selectConfigValue("sms.aliyun.access_key_secret")).thenReturn("secret-test");
        when(configs.selectConfigValue("sms.aliyun.sign_name")).thenReturn("KK云电竞");
        when(configs.selectConfigValue("sms.aliyun.endpoint")).thenReturn("dysmsapi.aliyuncs.com");
        when(configs.selectConfigValue("sms.aliyun.template_code.verification")).thenReturn("SMS_TEST");
        AliyunSmsService provider = Mockito.mock(AliyunSmsService.class);
        SmsGatewayClient client = new SmsGatewayClient(configs,
                Mockito.mock(com.delta.common.sms.service.InstanceIdentityProvider.class),
                Mockito.mock(com.delta.common.sms.service.GatewayCredentials.class));
        ReflectionTestUtils.setField(client, "legacyProvider", provider);
        assertThat(client.provider()).isEqualTo("ALIYUN");
        assertThat(client.enabled()).isTrue();
        assertThat(client.legacySettings().verificationTemplateCode()).isEqualTo("SMS_TEST");
        client.send("otp_login", "13800138000", Map.of("code", "123456"), "sms-test-key-2");
        verify(provider).sendTemplate(eq("dysmsapi.aliyuncs.com"), eq("LTAI-test"), eq("secret-test"),
                eq("KK云电竞"), eq("SMS_TEST"), eq("13800138000"), anyMap());
    }

    @Test
    void blankLegacyChatTemplateNeverCallsProviderEvenWithConfiguredAccount() {
        var configs = Mockito.mock(CrossModuleMapper.class);
        when(configs.selectConfigValue("sms.provider.mode")).thenReturn("ALIYUN");
        when(configs.selectConfigValue("sms.aliyun.enabled")).thenReturn("true");
        for (String suffix : java.util.List.of("access_key_id","access_key_secret","sign_name"))
            when(configs.selectConfigValue("sms.aliyun." + suffix)).thenReturn("fixture");
        when(configs.selectConfigValue("sms.aliyun.template_code.cs_message_reminder")).thenReturn("");
        var provider = Mockito.mock(AliyunSmsService.class);
        var client = new SmsGatewayClient(configs,
                Mockito.mock(com.delta.common.sms.service.InstanceIdentityProvider.class),
                Mockito.mock(com.delta.common.sms.service.GatewayCredentials.class));
        ReflectionTestUtils.setField(client,"legacyProvider",provider);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                client.send("chat_cs_message_reminder","13800000000", Map.of(),"fixture-message"))
                .hasMessageContaining("模板未配置");
        Mockito.verifyNoInteractions(provider);
    }

    @Test
    void signsTheExactJsonBodyAndAcceptsAValidGatewayResponse() throws Exception {
        AtomicReference<String> received = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/sms/v1/send", exchange -> handle(exchange, received));
        server.start();
        try {
            CrossModuleMapper configs = Mockito.mock(CrossModuleMapper.class);
            when(configs.selectConfigValue("sms.gateway.enabled")).thenReturn("true");
            var identity = Mockito.mock(com.delta.common.sms.service.InstanceIdentityProvider.class);
            var creds = Mockito.mock(com.delta.common.sms.service.GatewayCredentials.class);
            String id = "3309776b-7be2-4bfc-a0dd-ea62e3431212";
            when(identity.authorityOrigin()).thenReturn("http://127.0.0.1:" + server.getAddress().getPort());
            when(identity.currentInstanceId()).thenReturn(id);
            when(creds.secret(id)).thenReturn("sms-test-secret");
            when(configs.selectConfigValue("sms.gateway.timeout-ms")).thenReturn("3000");
            when(configs.selectConfigValue("sms.gateway.client-version")).thenReturn("1.16.5");
            SmsGatewayClient client = new SmsGatewayClient(configs, identity, creds);
            client.send("otp_login", "13800138000", Map.of("code", "123456"), "sms-test-key-1");
            assertThat(received.get()).contains("\"templateKey\":\"otp_login\"", "\"phone\":\"13800138000\"");
        } finally {
            server.stop(0);
        }
    }

    private static SmsGatewayClient localClient(HttpServer server, boolean enabled) {
        var configs = Mockito.mock(CrossModuleMapper.class);
        when(configs.selectConfigValue("sms.gateway.enabled")).thenReturn(Boolean.toString(enabled));
        var identity = Mockito.mock(com.delta.common.sms.service.InstanceIdentityProvider.class);
        var creds = Mockito.mock(com.delta.common.sms.service.GatewayCredentials.class);
        String id = "3309776b-7be2-4bfc-a0dd-ea62e3431212";
        when(identity.authorityOrigin()).thenReturn("http://127.0.0.1:" + server.getAddress().getPort());
        when(identity.currentInstanceId()).thenReturn(id);
        when(creds.secret(id)).thenReturn("sms-test-secret");
        return new SmsGatewayClient(configs, identity, creds);
    }

    @Test
    void onlyDocumentedNegativeResponsesAreDefinitive() throws Exception {
        record Reply(int http, String json, String reason) {}
        var reply = new AtomicReference<Reply>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/sms/v1/send", exchange -> {
            try (exchange) {
                var r = reply.get();
                var bytes = r.json().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(r.http(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var client = localClient(server, true);
            for (var r : java.util.List.of(
                    new Reply(409, "{\"errorCode\":\"SMS_TEMPLATE_NOT_CONFIGURED\"}", "SMS_TEMPLATE_NOT_CONFIGURED"),
                    new Reply(409, "{\"errorCode\":\"SMS_INSUFFICIENT_PACKAGE\"}", "SMS_INSUFFICIENT_PACKAGE"),
                    new Reply(429, "{\"errorCode\":\"SMS_DAILY_LIMIT\"}", "SMS_DAILY_LIMIT"),
                    new Reply(403, "{\"errorCode\":\"SMS_ACCOUNT_DISABLED\"}", "SMS_ACCOUNT_DISABLED"),
                    new Reply(400, "{\"errorCode\":\"SMS_TEMPLATE_INVALID\"}", "SMS_TEMPLATE_INVALID"),
                    new Reply(500, "{\"errorCode\":\"SMS_TEMPLATE_VERSION_INVALID\"}", "SMS_TEMPLATE_VERSION_INVALID"),
                    new Reply(503, "{\"errorCode\":\"SMS_TEMPLATE_VERSION_INVALID\"}", null),
                    new Reply(409, "{\"errorCode\":\"SMS_NOT_DOCUMENTED\"}", null),
                    new Reply(200, "{\"status\":\"FAILED\"}", "SMS_PROVIDER_REJECTED"),
                    new Reply(200, "{\"status\":\"FAILED\",\"errorCode\":\"SMS_DELIVERY_FAILED\"}", "SMS_DELIVERY_FAILED"),
                    new Reply(200, "{\"status\":\"UNKNOWN\"}", null), new Reply(200, "{\"status\":\"RESERVED\"}", null),
                    new Reply(200, "not-json", null), new Reply(409, "{\"message\":\"conflict\"}", null),
                    new Reply(502, "{\"errorCode\":\"SMS_TEMPLATE_NOT_CONFIGURED\"}", null),
                    new Reply(503, "{}", null))) {
                reply.set(r);
                var error = org.assertj.core.api.Assertions.catchThrowable(() ->
                        client.send("otp_login", "139" + "00000000", Map.of(), "case-key-1421"));
                if (r.reason() == null) assertThat(error).isInstanceOf(SmsGatewayClient.SmsGatewayUnknownException.class);
                else assertThat(error).isInstanceOfSatisfying(SmsGatewayClient.SmsGatewayRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(r.reason()));
            }
        } finally { server.stop(0); }
    }

    @Test
    void connectionClosedWithoutResponseIsUnknown() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/sms/v1/send", HttpExchange::close);
        server.start();
        try {
            var client = localClient(server, true);
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                    client.send("otp_login", "139" + "00000000", Map.of(), "lost-response"))
                    .isInstanceOf(SmsGatewayClient.SmsGatewayUnknownException.class);
        } finally { server.stop(0); }
    }

    @Test
    void recordsSignsOnlyLimitEvenWithSendingDisabledAndProjectsSafeFields() throws Exception {
        var received = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/sms/v1/records", exchange -> handle(exchange, received));
        server.start();
        try {
            var client = new com.delta.common.sms.service.SmsRecordsQuery(localClient(server, false));
            for (int limit : new int[]{0, 51}) org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.records(limit))
                    .isInstanceOf(com.delta.common.exception.BusinessException.class);
            assertThat(received.get()).isNull();
            var records = client.records(7);
            assertThat(received.get()).startsWith("{\"limit\":7}\n");
            assertThat(records.records()).singleElement().satisfies(row -> {
                assertThat(row.phoneMasked()).isEqualTo("****");
                assertThat(row.status()).isEqualTo("UNKNOWN");
            });
            assertThat(com.alibaba.fastjson2.JSON.toJSONString(records)).doesNotContain("privatePayload");
        } finally { server.stop(0); }
    }

    private static void handle(HttpExchange exchange, AtomicReference<String> received) throws java.io.IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String timestamp = exchange.getRequestHeaders().getFirst("x-sms-timestamp");
            String nonce = exchange.getRequestHeaders().getFirst("x-sms-nonce");
            String signature = exchange.getRequestHeaders().getFirst("x-sms-signature");
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
            boolean records = "/api/sms/v1/records".equals(exchange.getRequestURI().getPath());
            String key = java.util.Objects.toString(exchange.getRequestHeaders().getFirst("idempotency-key"), "");
            String message = exchange.getRequestMethod() + "\n" + exchange.getRequestURI().getRawPath() + "\n" + timestamp + "\n" + nonce + "\n" + key + "\n" + digest;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec("sms-test-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
            received.set(body + "\n" + signature + "\n" + expected);
            boolean valid = signature.equals(expected) && "POST".equals(exchange.getRequestMethod())
                    && "3309776b-7be2-4bfc-a0dd-ea62e3431212".equals(exchange.getRequestHeaders().getFirst("x-sms-instance"))
                    && (!records || key.isEmpty());
            byte[] response = (valid && records ? "{\"records\":[{\"status\":\"UNKNOWN\",\"phoneMasked\":\"bad-mask\",\"privatePayload\":\"hidden\"}]}" : valid
                    ? "{\"status\":\"ACCEPTED\",\"requestId\":\"req-test\"}"
                    : "{\"message\":\"invalid signature\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("content-type", "application/json");
            exchange.sendResponseHeaders(valid ? 200 : 401, response.length);
            exchange.getResponseBody().write(response);
        } catch (Exception error) {
            throw new java.io.IOException(error);
        }
    }
}
