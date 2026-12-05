package com.delta.common.sms.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** Reads the signed authority ledger, projecting only public record fields. */
@Component
@RequiredArgsConstructor
public class SmsRecordsQuery {
    private final SmsGatewayClient gateway;
    public record SmsDeliveryRecord(String createdAt, String completedAt, String scene, String phoneMasked,
                                    String status, String billingStatus, long chargedCents) {}
    public record SmsRecords(java.util.List<SmsDeliveryRecord> records) {}

    /** Read-only even when sending is switched off. Identity never comes from the browser. */
    public SmsRecords records(int limit) {
        if (limit < 1 || limit > 50) throw new BusinessException(400, "短信记录条数必须为 1–50");
        String origin = gateway.gatewayOrigin();
        if (origin.isBlank()) throw new BusinessException(503, "授权中心服务尚未接入");
        HttpRequest request = gateway.signedJsonRequest(URI.create(origin + "/api/sms/v1/records"), JSON.toJSONString(Map.of("limit", limit)))
                .timeout(Duration.ofMillis(gateway.timeoutMillis())).build();
        try {
            HttpResponse<String> response = gateway.execute(request);
            if (response.statusCode() == 429) throw new BusinessException(429, "短信记录查询过于频繁");
            if (response.statusCode() != 200) throw new BusinessException(503, "短信记录查询失败");
            JSONObject result = JSON.parseObject(response.body());
            if (result == null || !(result.get("records") instanceof java.util.List<?> rows) || rows.size() > limit)
                throw new BusinessException(503, "短信记录返回格式无效");
            var records = new java.util.ArrayList<SmsDeliveryRecord>();
            for (Object item : rows) {
                if (!(item instanceof JSONObject row)) throw new BusinessException(503, "短信记录返回格式无效");
                String phone = row.getString("phoneMasked");
                records.add(new SmsDeliveryRecord(row.getString("createdAt"), row.getString("completedAt"),
                        row.getString("scene"), phone != null && phone.matches("1[3-9][0-9]\\*{4}[0-9]{4}") ? phone : "****",
                        row.getString("status"), row.getString("billingStatus"), row.getLongValue("chargedCents")));
            }
            return new SmsRecords(records);
        } catch (BusinessException e) { throw e; }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(503, "短信记录查询被中断");
        } catch (Exception e) { throw new BusinessException(503, "短信记录查询失败"); }
    }
}
