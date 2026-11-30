package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;

final class WechatOperationValues {
    private WechatOperationValues() {}

    static void requireSuccess(JSONObject response, String message) {
        if (response.getIntValue("errcode") != 0) {
            int code = response.getIntValue("errcode");
            throw new BusinessException(502, message + "（错误码 " + code + "）");
        }
    }

    static Object parse(String value, Object fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return JSON.parse(value); } catch (Exception error) { return fallback; }
    }

    static String text(Object value) { return value == null ? "" : String.valueOf(value).trim(); }

    static String truncate(String value, int max) { return value == null || value.length() <= max ? value : value.substring(0, max); }
}
