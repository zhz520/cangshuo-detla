package com.delta.admin.observability;

import com.delta.admin.service.UserManagementService;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.system.entity.OperationLog;
import com.delta.system.service.OperationLogService;
import com.delta.user.entity.User;
import com.delta.user.mapper.UserMapper;
import com.delta.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AccountAuditPrivacyTest {
    @Test
    void editPreservesActualIdentifiersButAuditsChangesWithoutTheirValues() {
        var users = mock(UserService.class);
        var linkage = mock(CrossModuleMapper.class);
        var logs = mock(OperationLogService.class);
        var service = new UserManagementService(users, mock(UserMapper.class), null, null, null, null,
                null, null, null, linkage, logs, null);
        String previous = "100" + "0".repeat(8);
        String next = "100" + "1".repeat(8);
        var user = new User();
        user.setId(7L);
        user.setStatus(1);
        user.setPhone(previous);
        user.setOpenid("h5:" + previous);
        user.setNickname("fixture-old-label");
        when(users.getOne(any())).thenReturn(user);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", 11L, "userType", "ADMIN"), null, List.of()));
        try {
            service.save(7L, new UserManagementService.UserRequest(next, "fixture-new-label", "", 1, null));
        } finally {
            SecurityContextHolder.clearContext();
        }
        verify(linkage).syncVerifiedIdentity("h5:" + previous, "h5:" + next, next);
        var saved = ArgumentCaptor.forClass(OperationLog.class);
        verify(logs).save(saved.capture());
        assertThat(saved.getValue().getOperatorId()).isEqualTo(11L);
        assertThat(saved.getValue().getTargetId()).isEqualTo(7L);
        assertThat(saved.getValue().getDetail()).contains("\"phoneChanged\":true", "\"nicknameChanged\":true")
                .doesNotContain(previous, next, "h5:", "fixture-");
    }
}
