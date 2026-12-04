package com.delta.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.moderation.TextModerationService;
import com.delta.common.tenant.TenantContext;
import com.delta.system.entity.SensitiveWord;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Loads enabled sensitive words per tenant with baseline fallbacks and evicts cache on change. */
@Service
@RequiredArgsConstructor
public class SensitiveWordModerationService implements TextModerationService {
    private static final List<String> BASELINE_WORDS = List.of("开挂", "外挂", "代练骗子");

    private final SensitiveWordService sensitiveWordService;
    private final ConcurrentHashMap<String, List<Pattern>> tenantPatterns = new ConcurrentHashMap<>();

    @Override
    public String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        for (Pattern pattern : patternsForCurrentTenant()) {
            result = pattern.matcher(result).replaceAll("***");
        }
        return result;
    }

    @Override
    public boolean containsSensitiveWord(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern pattern : patternsForCurrentTenant()) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    public void evictCurrentTenant() {
        tenantPatterns.remove(tenantKey());
    }

    private List<Pattern> patternsForCurrentTenant() {
        return tenantPatterns.computeIfAbsent(tenantKey(), ignored -> compilePatterns());
    }

    /** 将租户词库并入基础词，先匹配长词，按字面而非正则表达式解释运营输入。 */
    private List<Pattern> compilePatterns() {
        Map<String, String> unique = new LinkedHashMap<>();
        for (String baseline : BASELINE_WORDS) {
            unique.putIfAbsent(baseline.toLowerCase(Locale.ROOT), baseline);
        }
        List<SensitiveWord> configured = sensitiveWordService.list(
                new LambdaQueryWrapper<SensitiveWord>().eq(SensitiveWord::getStatus, 1));
        if (configured != null) {
            for (SensitiveWord row : configured) {
                if (row == null || row.getWord() == null) continue;
                String trimmed = row.getWord().trim();
                if (!trimmed.isEmpty()) {
                    unique.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
                }
            }
        }
        return unique.values().stream()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                .map(word -> Pattern.compile(Pattern.quote(word), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
                .toList();
    }

    private String tenantKey() {
        return Objects.toString(TenantContext.currentIdOrNull(), "default");
    }
}
