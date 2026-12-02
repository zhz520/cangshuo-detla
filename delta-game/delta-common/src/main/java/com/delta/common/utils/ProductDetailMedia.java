package com.delta.common.utils;

import com.delta.common.exception.BusinessException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Set;

/** The same allowlist is used for site defaults and per-product writes. No CSS is stored. */
public final class ProductDetailMedia {
    public static final String SITE_KEY = "display.product_detail_media";
    public static final String PUBLIC_KEY = "product_detail_media";
    public static final String CARD_SITE_KEY = "display.product_card_media";
    public static final String CARD_PUBLIC_KEY = "product_card_media";
    public static final String DEFAULT = "{\"mode\":\"cover\"}";

    private static final int MAX_LENGTH = 256;
    private static final Set<String> MODES = Set.of("original", "contain", "cover", "fill", "custom");
    private static final Set<String> RATIOS = Set.of("1:1", "4:3", "16:9", "3:4", "9:16");
    private static final Set<String> FITS = Set.of("contain", "cover", "fill", "scale-down");
    private static final Set<String> ALIGNMENTS = Set.of("center", "top", "bottom", "left", "right");
    private static final Set<String> FIELDS = Set.of("mode", "ratio", "height", "maxHeight", "fit", "align", "radius");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private ProductDetailMedia() {}

    public static String validate(String value) {
        if (value == null || value.length() > MAX_LENGTH) throw invalid();
        try {
            var input = JSON.readTree(value);
            if (input == null || !input.isObject()) throw invalid();
            String mode = choice(input, "mode", MODES);
            if (!"custom".equals(mode)) {
                if (input.size() != 1) throw invalid();
                return "{\"mode\":\"" + mode + "\"}";
            }
            input.fieldNames().forEachRemaining(name -> {
                if (!FIELDS.contains(name)) throw invalid();
            });
            if (input.has("ratio") == input.has("height")) throw invalid();
            var result = JSON.createObjectNode().put("mode", "custom");
            if (input.has("ratio")) result.put("ratio", choice(input, "ratio", RATIOS));
            else result.put("height", integer(input, "height", 96, 720));
            if (input.has("maxHeight")) {
                int maxHeight = integer(input, "maxHeight", 96, 720);
                if (result.has("height") && maxHeight < result.get("height").intValue()) throw invalid();
                result.put("maxHeight", maxHeight);
            }
            result.put("fit", choice(input, "fit", FITS));
            result.put("align", choice(input, "align", ALIGNMENTS));
            result.put("radius", integer(input, "radius", 0, 32));
            return result.toString();
        } catch (IOException error) {
            throw invalid();
        }
    }

    public static String readOverride(String value) {
        if (value == null) return null;
        try {
            return validate(value);
        } catch (BusinessException ignored) {
            return null;
        }
    }

    public static String readDefault(String value) {
        var valid = readOverride(value);
        return valid != null ? valid : DEFAULT;
    }

    private static String choice(JsonNode input, String key, Set<String> allowed) {
        var node = input.path(key);
        if (!node.isTextual() || !allowed.contains(node.textValue())) throw invalid();
        return node.textValue();
    }

    private static int integer(JsonNode input, String key, int min, int max) {
        var node = input.path(key);
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < min || node.intValue() > max)
            throw invalid();
        return node.intValue();
    }

    private static BusinessException invalid() {
        return new BusinessException(400, "商品图片设置无效，请检查展示方式、尺寸、对齐和圆角");
    }
}
