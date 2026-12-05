package com.delta.common.sms.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.sms.service.SmsGatewayClient.SmsGatewayRejectedException;
import com.delta.common.sms.service.SmsGatewayClient.SmsGatewayUnknownException;
import java.net.http.HttpResponse;

/** Classifies evidence for this send attempt; never infers rejection from message text. */
final class SmsSendResponse {
    private SmsSendResponse() {}
    static void requireAccepted(HttpResponse<String> response) {
        JSONObject result = null;
        try {
            result = JSON.parseObject(response.body());
        } catch (Exception ignored) {
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            // Only documented pre-dispatch errors are evidence of non-acceptance.
            // In particular an arbitrary JSON error from a proxy is not such evidence.
            String reason = result == null ? "" : java.util.Objects.toString(result.get("errorCode"), "");
            int http = response.statusCode();
            boolean rejected = switch (reason) {
                case "SMS_TEMPLATE_NOT_CONFIGURED", "SMS_CLIENT_VERSION_TOO_LOW",
                        "SMS_INSUFFICIENT_PACKAGE", "SMS_INSUFFICIENT_BALANCE" -> http == 409;
                case "SMS_ACCOUNT_DISABLED" -> http == 403;
                case "SMS_DAILY_LIMIT", "SMS_MONTHLY_LIMIT" -> http == 429;
                case "SMS_PHONE_INVALID", "SMS_TEMPLATE_INVALID", "SMS_CLIENT_VERSION_INVALID", "SMS_CLIENT_VERSION_REQUIRED" -> http == 400;
                case "SMS_TEMPLATE_VERSION_INVALID" -> http == 500;
                default -> false;
            };
            if (rejected) throw new SmsGatewayRejectedException(http, reason, "短信网关明确拒绝发送：" + reason);
            throw new SmsGatewayUnknownException("短信发送结果待确认，请稍后查询");
        }
        String status = result == null ? "" : result.getString("status");
        if ("ACCEPTED".equalsIgnoreCase(status) || "DELIVERED".equalsIgnoreCase(status)) {
            return;
        }
        if ("UNKNOWN".equalsIgnoreCase(status) || "RESERVED".equalsIgnoreCase(status)) {
            throw new SmsGatewayUnknownException("短信发送结果待确认，请稍后查询");
        }
        if ("FAILED".equalsIgnoreCase(status)) {
            String reason = "SMS_DELIVERY_FAILED".equals(result.getString("errorCode"))
                    ? "SMS_DELIVERY_FAILED" : "SMS_PROVIDER_REJECTED";
            throw new SmsGatewayRejectedException(503, reason, "短信发送失败");
        }
        throw new SmsGatewayUnknownException("短信发送结果待确认，请稍后查询");
    }
}
