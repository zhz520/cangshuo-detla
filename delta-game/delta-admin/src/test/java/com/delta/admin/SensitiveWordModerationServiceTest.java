package com.delta.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.delta.common.tenant.TenantContext;
import com.delta.system.entity.SensitiveWord;
import com.delta.system.service.SensitiveWordModerationService;
import com.delta.system.service.SensitiveWordService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SensitiveWordModerationServiceTest {
    private static SensitiveWord word(String text, int status) {
        SensitiveWord item = new SensitiveWord();
        item.setWord(text);
        item.setStatus(status);
        return item;
    }

    @Test
    void masksConfiguredWordsLongestFirstCaseInsensitivelyAndRespectsBaseline() {
        SensitiveWordService words = mock(SensitiveWordService.class);
        when(words.list(any(Wrapper.class))).thenReturn(List.of(
                word("VX", 1),
                word("加VX号", 1),
                word("停用词", 1)
        ));
        SensitiveWordModerationService service = new SensitiveWordModerationService(words);

        assertThat(service.mask("请加vx号联系或找代练骗子")).isEqualTo("请***联系或找***");
        assertThat(service.containsSensitiveWord("合法昵称")).isFalse();
        assertThat(service.containsSensitiveWord("测试加vx号")).isTrue();
        assertThat(service.containsSensitiveWord("测试外挂")).isTrue();
    }

    @Test
    void isolatesCachePerTenantAndEvictsOnChange() throws Exception {
        SensitiveWordService words = mock(SensitiveWordService.class);
        when(words.list(any(Wrapper.class)))
                .thenReturn(List.of(word("租户甲词", 1)))
                .thenReturn(List.of(word("租户乙词", 1)))
                .thenReturn(List.of(word("更新词", 1)));
        SensitiveWordModerationService service = new SensitiveWordModerationService(words);

        TenantContext.callAs("tenant-a", () -> {
            assertThat(service.containsSensitiveWord("租户甲词")).isTrue();
            assertThat(service.containsSensitiveWord("租户乙词")).isFalse();
            return null;
        });
        TenantContext.callAs("tenant-b", () -> {
            assertThat(service.containsSensitiveWord("租户乙词")).isTrue();
            assertThat(service.containsSensitiveWord("租户甲词")).isFalse();
            return null;
        });
        TenantContext.callAs("tenant-a", () -> {
            service.evictCurrentTenant();
            assertThat(service.containsSensitiveWord("更新词")).isTrue();
            return null;
        });
        verify(words, times(3)).list(any(Wrapper.class));
    }
}
