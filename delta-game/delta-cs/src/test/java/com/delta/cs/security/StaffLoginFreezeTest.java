package com.delta.cs.security;

import com.delta.common.exception.BusinessException;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.service.*;
import com.delta.cs.dto.AdminLoginRequest;
import com.delta.cs.service.impl.AdminAuthServiceImpl;
import com.delta.system.entity.Admin;
import com.delta.system.service.AdminService;
import com.delta.system.service.OperationLogService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StaffLoginFreezeTest {
    @Test void futureFreezeCannotBeClearedByLogin() {
        var accounts = mock(AdminService.class);
        var tokens = mock(TokenService.class);
        var login = new AdminAuthServiceImpl(accounts, mock(PasswordEncoder.class), tokens,
                mock(OperationLogService.class), mock(RedisService.class), mock(RateLimitService.class),
                mock(VerificationService.class));
        var locked = new Admin();
        locked.setId(42L); locked.setStatus(1); locked.setRole("CS");
        locked.setLockTime(java.time.LocalDateTime.now().plusHours(1));
        when(accounts.getOne(any())).thenReturn(locked);
        var form = new AdminLoginRequest();
        form.setUsername("fixture");
        form.setPassword(java.util.UUID.randomUUID().toString());
        assertThrows(BusinessException.class, () -> login.login(form));
        verifyNoInteractions(tokens);
        verify(accounts,never()).updateById(any(Admin.class));
    }
}
