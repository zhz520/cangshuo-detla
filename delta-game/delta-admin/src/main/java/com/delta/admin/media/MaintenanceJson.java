package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** 将原始 JSON 转为维护请求，拒绝合法对象之后附带的额外数据。 */
@Component
final class MaintenanceJson {
    private final ObjectReader reader;

    MaintenanceJson(ObjectMapper mapper) {
        reader = mapper.readerFor(MediaLibraryController.MaintenanceRequest.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    MediaLibraryController.MaintenanceRequest read(byte[] body) {
        try {
            return reader.readValue(body);
        } catch (IOException malformed) {
            throw new BusinessException(400, "媒体库请求参数格式无效");
        }
    }
}
