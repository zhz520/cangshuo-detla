package com.delta.marketing.service;

import com.alibaba.fastjson2.JSON;
import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.FileService;
import com.delta.common.file.service.impl.LocalFileServiceImpl;
import com.delta.common.membership.MembershipTierRules.Tier;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.ArgumentCaptor;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MembershipAdminServiceTest {
    private static final String VALID_TIERS = "[{\"code\":\"NORMAL\",\"name\":\"普通会员\",\"minSpend\":0,\"discountRate\":1},{\"code\":\"SILVER\",\"name\":\"白银会员\",\"minSpend\":500,\"discountRate\":0.98}]";

    private static final String OWN_ICON = "/file/tenant-a/2026/01/01/0123456789abcdef0123456789abcdef.png";
    private final RateLimitService limits = mock(RateLimitService.class);

    @BeforeEach
    void authenticateAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", 7L, "userType", "ADMIN"), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void currentExposesTheEffectiveEnabledStateAndRules() {
        SysConfigService configs = mock(SysConfigService.class);
        when(configs.getConfigValue(eq("membership.tiers"), anyString())).thenReturn(VALID_TIERS);
        when(configs.getConfigValue("membership.enabled", "false")).thenReturn("true");

        Map<String, Object> result = new MembershipAdminService(configs, mock(FileService.class), limits).current();

        assertThat(result.get("enabled")).isEqualTo(true);
        assertThat((List<?>) result.get("tiers")).hasSize(2);
        assertThat(result.toString()).contains("SILVER", "iconKey=lv2", "iconSize=18");
        assertThat(result.get("automaticIconCodes")).isEqualTo(List.of("NORMAL", "SILVER"));
    }

    @Test
    void saveRejectsInvalidRulesBeforeWritingAnything() {
        SysConfigService configs = mock(SysConfigService.class);
        MembershipAdminService service = new MembershipAdminService(configs, mock(FileService.class), limits);

        assertThatThrownBy(() -> service.save(true, List.of(Map.of(
                "code", "SILVER", "name", "白银会员", "minSpend", 500, "discountRate", 0.98))))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));
        verify(configs, never()).save(any(SysConfig.class));
        verify(configs, never()).updateById(any(SysConfig.class));
        verify(configs, never()).evictCache(anyString());
    }

    @Test
    void saveNormalizesAndReadsBackBothConfigurationKeys() throws Exception {
        SysConfigService configs = mock(SysConfigService.class);
        when(configs.getOne(any())).thenReturn(null);
        Map<String, String> saved = new ConcurrentHashMap<>();
        when(configs.getConfigValue(anyString(), anyString())).thenAnswer(call ->
                saved.getOrDefault(call.getArgument(0), call.getArgument(1)));
        when(configs.save(any(SysConfig.class))).thenAnswer(call -> {
            SysConfig config = call.getArgument(0);
            saved.put(config.getConfigKey(), config.getConfigValue());
            return true;
        });
        MembershipAdminService service = new MembershipAdminService(configs, mock(FileService.class), limits);

        var response = TenantContext.callAs("tenant-a", () -> service.save(true, List.of(
                Map.of("code", "silver", "name", "白银会员", "minSpend", 500, "discountRate", 0.98,
                        "iconKey", "lv8", "iconUrl", OWN_ICON, "iconSize", 40),
                Map.of("code", "normal", "name", "普通会员", "minSpend", 0, "discountRate", 1))));

        assertThat(response).isEqualTo(service.current()).containsEntry("automaticIconCodes", List.of("NORMAL"));
        var tiers = (List<?>) response.get("tiers");
        Tier first = (Tier) tiers.get(0);
        Tier second = (Tier) tiers.get(1);
        assertThat(first.rank()).isEqualTo(1);
        assertThat(first.iconKey()).isEqualTo("lv1");
        assertThat(second.rank()).isEqualTo(2);
        assertThat(second.iconKey()).isEqualTo("lv8");
        assertThat(second.iconUrl()).isEqualTo(OWN_ICON);
        assertThat(second.iconSize()).isEqualTo(40);

        ArgumentCaptor<SysConfig> captor = ArgumentCaptor.forClass(SysConfig.class);
        verify(configs, times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(SysConfig::getConfigKey)
                .containsExactly("membership.enabled", "membership.tiers");
        assertThat(JSON.parseArray(captor.getAllValues().get(1).getConfigValue()).getJSONObject(0).getString("code"))
                .isEqualTo("NORMAL");
        verify(configs).evictCache("membership.enabled");
        verify(configs).evictCache("membership.tiers");
    }

    @Test
    void rejectsForeignTenantIconBeforeWriting() {
        SysConfigService configs = mock(SysConfigService.class);
        var service = new MembershipAdminService(configs, mock(FileService.class), limits);
        assertThatThrownBy(() -> TenantContext.runAs("tenant-b", () -> service.save(true, List.of(
                Map.of("code", "NORMAL", "name", "普通会员", "minSpend", 0, "discountRate", 1, "iconUrl", OWN_ICON)))))
                .hasMessageContaining("当前站点");
        verifyNoInteractions(configs);
    }

    @Test
    void validatesAndReencodesTheUploadedImageIntoTheRequestTenant(@TempDir Path root) throws Exception {
        var files = new LocalFileServiceImpl();
        var properties = new TenantProperties();
        properties.setEnabled(true);
        ReflectionTestUtils.setField(files, "tenantProperties", properties);
        ReflectionTestUtils.setField(files, "uploadPath", root.toString());
        ReflectionTestUtils.setField(files, "urlPrefix", "http://localhost:8080/file/");
        var service = new MembershipAdminService(mock(SysConfigService.class), files, limits);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 5, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        String path = TenantContext.callAs("tenant-a", () ->
                service.uploadIcon(new MockMultipartFile("file", "badge.png", "image/png", bytes.toByteArray())));
        assertThat(path).matches("/file/tenant-a/\\d{4}/\\d{2}/\\d{2}/[a-f0-9]{32}\\.png");
        var output = root.resolve(path.substring("/file/".length()));
        assertThat(Files.isRegularFile(output)).isTrue();
        assertThat(ImageIO.read(output.toFile()).getHeight()).isEqualTo(5);
        verify(limits).check("membership-icon-upload:7", 30, 60);
    }

    @Test
    void rejectsUploadWithWrongMimeSignatureOrSizeBeforeStorage() throws Exception {
        var files = mock(FileService.class);
        var service = new MembershipAdminService(mock(SysConfigService.class), files, limits);
        byte[] data = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        for (var file : List.of(
                new MockMultipartFile("file", "badge.svg", "image/svg+xml", data),
                new MockMultipartFile("file", "badge.png", "image/jpeg", data),
                new MockMultipartFile("file", "badge.jpeg", "image/jpeg", data),
                new MockMultipartFile("file", "badge.png", "image/png", new byte[0]),
                new MockMultipartFile("file", "badge.png", "image/png", new byte[2 * 1024 * 1024 + 1]))) {
            assertThatThrownBy(() -> service.uploadIcon(file)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(files);
    }
}
