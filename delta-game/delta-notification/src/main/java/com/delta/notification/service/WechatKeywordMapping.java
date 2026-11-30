package com.delta.notification.service;

import com.delta.common.notification.NotificationTemplateSources;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;

/** Resolve actual catalogue labels within an already identified scheme/title family.
 * No positional inference, fuzzy matching, account IDs, or copying foreign variable numbers. */
final class WechatKeywordMapping {
    private WechatKeywordMapping() {}
    private static final Set<String> TEXT = Set.of("thing","character_string","const");
    private static final Set<String> PHONES = Set.of("customerPhone","playerPhone","recipientPhone");
    private static final Set<String> TIMES = Set.of("time","orderCreatedAt","payDeadline","assignTime","grabTime",
            "startTime","completeTime","confirmTime","settleTime","orderUpdatedAt","refundSubmittedAt",
            "refundCsReviewedAt","refundAdminDecidedAt","refundProcessingAt","refundCompletedAt","complaintCreatedAt",
            "complaintResolvedAt","withdrawAppliedAt","withdrawProcessedAt","approvalTime");

    static boolean admissible(String type, String source) {
        return switch(type) {
            case "amount" -> NotificationTemplateDataService.moneySource(source);
            case "time" -> TIMES.contains(source);
            case "phone_number" -> PHONES.contains(source) || "orderContact".equals(source);
            default -> true;
        };
    }

    private record Hint(String type, String source) {}
    static Map<String,String> resolve(String scenario, JsonNode suggestions, String content, Pattern variable) {
        Map<String,Hint> plan = new HashMap<>();
        Set<String> sources = new HashSet<>();
        for (var s : suggestions) {
            String label = WechatProvisioningScheme.normalize(s.path("label").asText());
            var hint = new Hint(s.path("type").asText(),s.path("source").asText());
            if (label.isEmpty() || plan.putIfAbsent(label,hint)!=null || !NotificationTemplateSources.KEYS.contains(hint.source)) return Map.of();
            sources.add(hint.source);
        }
        if (content == null || plan.isEmpty()) return Map.of();
        var m = variable.matcher(content);
        String literals = m.replaceAll("");
        if (literals.contains("{{") || literals.contains("}}")) return Map.of();
        m.reset();
        Map<String,String> fields = new LinkedHashMap<>();
        Set<String> labels = new HashSet<>();
        boolean core = false;
        int end = 0;
        while (m.find()) {
            String prefix = content.substring(end,m.start());
            end = m.end();
            String label = WechatProvisioningScheme.normalize(prefix.substring(prefix.lastIndexOf('\n')+1).strip().replaceFirst("[:：]$",""));
            if (label.isEmpty() || "客户卡号".equals(label) || !labels.add(label)) return Map.of();
            String type = m.group(2);
            Hint signed = plan.get(label);
            var known = meaning(scenario,label,signed);
            String source;
            if (known != null) {
                source = known.source;
                if (signed == null && !sources.contains(source) && (source.equals("customerName") ||
                        scenario.startsWith("staff_"))) return Map.of();
                if (!compatibleType(known.type,type)) return Map.of();
                // Extra phone numbers are not harmless optional fields. Never disclose a different
                // party's phone, or expand the role's signed selection to include an unsigned phone.
                if ((PHONES.contains(source) || NotificationTemplateDataService.moneySource(source)) &&
                        !sources.contains(source) && !("paidAmount".equals(source) && sources.contains("orderAmount"))) return Map.of();
            } else {
                if (signed==null || !compatibleType(signed.type,type)) return Map.of();
                source = signed.source;
            }
            if (source.startsWith("approval") || !admissible(type,source) || fields.putIfAbsent(m.group(1),source)!=null || fields.size()>20)
                return Map.of();
            if ((signed!=null || sources.contains(source)) && !TIMES.contains(source) && !PHONES.contains(source)) core = true;
        }
        // A date or phone alone isn't a substitute for a multi-field business message.
        return core || labels.equals(plan.keySet()) ? fields : Map.of();
    }

    private static boolean compatibleType(String expected,String actual) {
        return expected.equals(actual) || TEXT.contains(expected) && TEXT.contains(actual);
    }
    private static Hint text(String source) { return new Hint("thing",source); }
    private static Hint time(String source) { return new Hint("time",source); }
    private static Hint amount(String source) { return new Hint("amount",source); }

    private static Hint meaning(String scenario, String label, Hint signed) {
        boolean order = "new_order".equals(scenario) || "order_status".equals(scenario);
        boolean refund = "refund_status".equals(scenario), complaint = "complaint_status".equals(scenario);
        return switch(label) {
            case "订单编号","订单号" -> text("orderNo");
            case "退款单号","退款编号" -> text("refundNo");
            case "产品名称","申请产品","商品名称","服务名称","订单项目" -> text("productName");
            case "订单金额" -> amount("orderAmount");
            case "实付金额" -> amount("paidAmount");
            case "退款金额" -> amount("refundAmount");
            case "提现金额" -> amount("withdrawAmount");
            case "订单时间","下单时间","订单创建时间" -> time("orderCreatedAt");
            case "创建时间","申请时间" -> order ? time("orderCreatedAt") : refund ? time("refundSubmittedAt") : null;
            case "处理时间" -> refund && signed!=null && "refundProcessingAt".equals(signed.source) ? time("refundProcessingAt") : null;
            case "退款原因" -> text("refundReason");
            // "退款名称" is not a universal synonym for a product, status or refund reason.
            case "退款名称" -> refund && signed!=null && "refundReason".equals(signed.source) ? text("refundReason") : null;
            case "客户名称","客户姓名" -> text("customerName");
            case "联系人" -> order && signed!=null && "customerPhone".equals(signed.source) ? text("customerName") : null;
            case "手机号","客户手机号" -> order ? new Hint("phone_number","customerPhone") : null;
            case "投诉原因","投诉内容" -> complaint ? text("complaintContent") : null;
            case "投诉日期","投诉时间" -> complaint ? time("complaintCreatedAt") : null;
            case "完成时间" -> complaint ? time("complaintResolvedAt") : null;
            default -> null;
        };
    }
}
