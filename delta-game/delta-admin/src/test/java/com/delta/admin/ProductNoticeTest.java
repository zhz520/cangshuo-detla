package com.delta.admin;

import com.delta.product.service.ProductNotice;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductNoticeTest {
    @Test void keepsSafeFormattingOnlyAndIsIdempotent() {
        String clean = ProductNotice.sanitize("<h2 style='text-align:center;position:fixed'>须知</h2>"
                + "<p style='color:rgb(12, 45, 90);background-color:#EAC;background:url(https://example.invalid)'>"
                + "<strong>阅读</strong><a href='https://example.invalid/rules' onclick='bad()'>服务条款</a>"
                + "<img src='/file/product/notice.jpg' width=857 onerror='bad()'>"
                + "<a href='java&#9;script:bad()'>外链</a><img src='//example.invalid/a'>"
                + "<img src='/file/%2e%2e/admin'><img src='data:image/svg+xml,x'>"
                + "<svg><a xlink:href='javascript:bad()'>伪造链接</a></svg><script>bad()</script></p>");
        assertThat(clean).contains("<h2 style=\"text-align: center\">须知</h2>", "color: rgb(12, 45, 90); background-color: #eac",
                        "<strong>阅读</strong>", "https://example.invalid/rules", "/file/product/notice.jpg")
                .doesNotContain("onclick", "onerror", "position", "javascript:", "url(", "%2e", "伪造链接", "data:", "bad()", "//example.invalid/a");
        assertThat(ProductNotice.sanitize(clean)).isEqualTo(clean);
    }

    @Test void emptyPromptAndStaleOrOtherProductRevision() {
        assertThat(ProductNotice.sanitize("<p><br>&nbsp;\u200b</p>")).isNull();
        assertThat(ProductNotice.requireAcknowledged(5L, null, null)).isNull();
        String first = ProductNotice.sanitize("<p>本次须知</p>");
        String revision = ProductNotice.revision(5L, first);
        assertThat(revision).hasSize(64);
        assertThat(ProductNotice.requireAcknowledged(5L, first, revision)).isEqualTo(revision);
        assertThatThrownBy(() -> ProductNotice.requireAcknowledged(5L, "<p>更新须知</p>", revision)).hasMessageContaining("最新");
        assertThatThrownBy(() -> ProductNotice.requireAcknowledged(6L, first, revision)).hasMessageContaining("最新");
        assertThatThrownBy(() -> ProductNotice.sanitize("长".repeat(32_001))).hasMessageContaining("过长");
    }
}
