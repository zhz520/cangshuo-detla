package com.delta.notification.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class WechatProvisioningReport {
    private int configured, preserved, optional;
    void optional() { optional++; }

    void configured() { configured++; }
    void preserved() { preserved++; }

    private final List<Map<String,String>> issues = new ArrayList<>();
    void issue(String role, String scenario, String code) {
        issue(role, scenario, code, null);
    }

    void issue(String role, String scenario, String code, String detail) {
        String reason = switch (code) {
            case "SCHEME_UNAVAILABLE", "INVALID_SCHEME" -> "请在授权中心检查公众号模板方案";
            case "DUPLICATE_SCHEME" -> "同一角色和场景存在多份方案，请先消除冲突";
            case "MAPPING_DISABLED" -> "已有映射已停用，保留原设置";
            case "SCHEME_DISABLED" -> "授权中心已停用此方案";
            case "CATALOG_UNAVAILABLE", "CATALOG_CHANGED" -> "模板库不可用或已变化，请重新同步";
            case "MAPPED_TEMPLATE_MISSING" -> "保留已有映射，但该模板已不在此公众号模板库中";
            case "MAPPED_FIELDS_CHANGED" -> "保留已有映射，但模板变量或数据源已不匹配，请手动核对";
            case "DUPLICATE_TITLE" -> "多个微信模板符合方案标题，请手动选择";
            case "LIBRARY_PARAMETERS_MISSING" -> "未找到匹配模板，请在授权中心配置模板库编号和关键词";
            case "ADD_OUTCOME_UNKNOWN", "ADD_PENDING" -> "微信添加结果待确认，不重复添加；请核对公众号模板库";
            case "REPAIR_PENDING" -> "补建请求已登记，微信结果尚未核实；不会重复添加，请核对本公众号模板库";
            case "REPAIR_CHANGED" -> "补建后原模板目录发生变化，已停止绑定；请核对原有模板";
            case "AUTO_ADD_HELD" -> "此前补建后原目录发生变化，已暂停自动添加；仍可使用本号已核实的模板";
            case "REPAIR_UNVERIFIED" -> "补建回执已收到，尚未核实新模板及其字段；请稍后重新同步";
            case "RECOVERY_AMBIGUOUS" -> "本公众号有多份模板同时符合方案，请在场景配置中选择正确模板";
            case "RECEIPT_NOT_IN_CATALOG" -> "原回执不在当前目录，未找到可唯一核实的替代模板；请核对本号模板库中的实际标题与关键词，或手动选择模板";
            case "ADDED_TEMPLATE_NOT_VERIFIED" -> "未能在此公众号模板库核实微信返回的模板，请稍后重试";
            case "CATALOG_FULL" -> "本公众号模板库已满，请在微信公众平台核对闲置模板，腾出名额后重试；系统不会删除原模板";
            case "FIELD_CONFLICT" -> detail != null ? detail : "微信模板变量与方案不能唯一对应，请手动配置";
            case "INTERRUPTED" -> "配置被中断，请重试";
            default -> code.startsWith("WECHAT_ADD_REJECTED_")
                    ? wechatRejectedReason(code.substring("WECHAT_ADD_REJECTED_".length()))
                    : "配置未完成，请检查授权和连接后重试";
        };
        issues.add(Map.of("role", role, "scenario", scenario, "code", code, "reason", reason));
    }
    private static String wechatRejectedReason(String errCode) {
        return switch (errCode) {
            case "48001" -> "公众号暂无模板消息接口权限（48001），需使用已认证服务号并开通「模板消息」插件";
            case "45026" -> "公众号模板库已满 25 个上限（45026），请先在微信公众平台清理闲置模板后重试";
            case "43116" -> "模板编号或关键词与当前公众号不匹配（43116），请在授权中心核对模板库编号与关键词";
            case "40037" -> "模板 ID 无效（40037），请重新同步公众号模板库";
            case "45009" -> "微信接口今日调用配额已达上限（45009），请稍后再试";
            case "40001", "40014", "42001" -> "公众号访问凭据已过期（" + errCode + "），请刷新或重新扫码授权";
            default -> "微信拒绝添加，请检查接口权限、模板编号和关键词（" + errCode + "）";
        };
    }
    Map<String,Object> summary() {
        return Map.of("configured", configured, "preserved", preserved, "optional", optional, "issues", List.copyOf(issues));
    }
}
