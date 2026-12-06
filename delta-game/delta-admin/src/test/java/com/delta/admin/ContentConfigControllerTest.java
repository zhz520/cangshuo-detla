package com.delta.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.delta.common.exception.BusinessException;
import com.delta.system.controller.ContentConfigController;
import com.delta.system.entity.ContentConfig;
import com.delta.system.service.ContentConfigService;
import com.delta.system.service.impl.ContentConfigServiceImpl;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ContentConfigControllerTest {
    @Test
    void addNormalizesKeyAndStoresRichText() {
        ContentConfigService service = mock(ContentConfigService.class);
        when(service.count(any(Wrapper.class))).thenReturn(0L);
        ContentConfigController controller = new ContentConfigController(service);
        ContentConfig input = new ContentConfig();
        input.setConfigKey("  Privacy_Policy  ");
        input.setConfigValue("  <h1>隐私政策</h1>  ");
        input.setRemark(" 隐私政策 ");

        assertThat(controller.add(input).getCode()).isEqualTo(200);
        ArgumentCaptor<ContentConfig> captor = ArgumentCaptor.forClass(ContentConfig.class);
        verify(service).save(captor.capture());
        assertThat(captor.getValue().getConfigKey()).isEqualTo("privacy_policy");
        assertThat(captor.getValue().getConfigValue()).isEqualTo("<h1>隐私政策</h1>");
        assertThat(captor.getValue().getRemark()).isEqualTo("隐私政策");
    }

    @Test
    void addRejectsInvalidEmptyAndDuplicateKeys() {
        ContentConfigService service = mock(ContentConfigService.class);
        ContentConfigController controller = new ContentConfigController(service);
        ContentConfig invalid = new ContentConfig();
        invalid.setConfigKey("隐私政策");
        invalid.setConfigValue("内容");
        assertThatThrownBy(() -> controller.add(invalid))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));

        ContentConfig empty = new ContentConfig();
        empty.setConfigKey("privacy_policy");
        empty.setConfigValue("  ");
        assertThatThrownBy(() -> controller.add(empty))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));

        when(service.count(any(Wrapper.class))).thenReturn(1L);
        ContentConfig duplicate = new ContentConfig();
        duplicate.setConfigKey("privacy_policy");
        duplicate.setConfigValue("内容");
        assertThatThrownBy(() -> controller.add(duplicate))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409));
        verify(service, never()).save(any());
    }

    @Test
    void internalLevelIconConfigIsNeitherReadableNorWritableThroughGenericContentApi() {
        var service = mock(ContentConfigService.class);
        var controller = new ContentConfigController(service);
        var internal = new ContentConfig();
        internal.setId(27L);
        internal.setConfigKey("player_level_icons");
        internal.setConfigValue("{}");
        when(service.list()).thenReturn(java.util.List.of(internal));
        when(service.getById(27L)).thenReturn(internal);
        assertThat(controller.list().getData()).isEmpty();
        assertThat(controller.getByKey(" PLAYER_LEVEL_ICONS ").getData()).isNull();
        verify(service, never()).getOne(any());

        var input = new ContentConfig();
        input.setConfigKey(" PLAYER_LEVEL_ICONS ");
        input.setConfigValue("{}");
        assertThatThrownBy(() -> controller.add(input)).isInstanceOf(BusinessException.class);
        input.setId(27L);
        input.setConfigKey("public_name");
        assertThatThrownBy(() -> controller.update(input)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.delete(27L)).isInstanceOf(BusinessException.class);
        verify(service, never()).save(any());
        verify(service, never()).updateWithMedia(any());
        verify(service, never()).deleteWithMedia(any());
    }

    @Test
    void updateKeepsTheStableKeyAndMissingRowsReturnNotFound() {
        var service = spy(new ContentConfigServiceImpl(mock(ApplicationEventPublisher.class)));
        ContentConfigController controller = new ContentConfigController(service);
        ContentConfig existing = new ContentConfig();
        existing.setId(1L);
        existing.setConfigKey("privacy_policy");
        existing.setConfigValue("old");
        doReturn(existing).when(service).getById(1L);
        doReturn(true).when(service).updateById(any());

        ContentConfig changed = new ContentConfig();
        changed.setId(1L);
        changed.setConfigKey("other_key");
        changed.setConfigValue("new");
        assertThatThrownBy(() -> controller.update(changed))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));

        ContentConfig valid = new ContentConfig();
        valid.setId(1L);
        valid.setConfigKey("privacy_policy");
        valid.setConfigValue("new");
        valid.setRemark("隐私政策");
        assertThat(controller.update(valid).getCode()).isEqualTo(200);
        verify(service).updateById(argThat(item -> item.getId().equals(1L) && item.getCreatedAt() == null));

        doReturn(null).when(service).getById(8L);
        doReturn(false).when(service).removeById(8L);
        assertThatThrownBy(() -> controller.delete(8L))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(404));
    }
}
