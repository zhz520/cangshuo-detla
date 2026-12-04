package com.delta.common.chat.controller;

import com.delta.common.chat.service.ChatHandoffService;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** 交接信息与操作仅向有聊天管理权限的工作人员开放，具体会话归属由服务层校验。 */
@RestController
@RequestMapping("/common/chat/session")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('chat.manage')")
public class ChatHandoffController {
    private final ChatHandoffService handoff;
    public record TransferRequest(@NotNull @Positive Long targetCsId, @NotNull @PositiveOrZero Long version, @Size(max=500) String note) {}

    @GetMapping("/{id}/transfer-options")
    public R<ChatHandoffService.Options> options(@PathVariable long id) {
        return R.ok(handoff.options(id, SecurityUtils.getUserId(), SecurityUtils.getUserType()));
    }

    @GetMapping("/{id}/handoff-context")
    public R<ChatHandoffService.Context> context(@PathVariable long id) {
        return R.ok(handoff.context(id, SecurityUtils.getUserId(), SecurityUtils.getUserType()));
    }

    @PostMapping("/{id}/transfer")
    public R<Long> transfer(@PathVariable long id, @Valid @RequestBody TransferRequest body) {
        return R.ok(handoff.transfer(id, SecurityUtils.getUserId(), SecurityUtils.getUserType(), body.targetCsId(),body.version(),body.note()));
    }
}
