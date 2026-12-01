package com.delta.cs.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.chat.service.ChatConversationQueryService;
import com.delta.common.security.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cs/chat")
@RequiredArgsConstructor
public class CsChatController {
    private final ChatConversationQueryService conversationQueryService;

    @GetMapping("/sessions")
    public R<Page<ChatSession>> sessions(PageQuery query, @RequestParam(required = false) String type) {
        Long myId = SecurityUtils.getUserId();
        String myType = SecurityUtils.getUserType();
        Page<ChatSession> page = conversationQueryService.pageCsSessions(myId, myType, type, query);
        return R.ok(page);
    }

    @GetMapping("/session/list")
    public R<Page<ChatSession>> sessionList(PageQuery query,
                                            @RequestParam(required = false) Long participantId) {
        return R.ok(conversationQueryService.pageLegacyCsSessions(SecurityUtils.getUserId(), query));
    }

    @GetMapping("/message/list")
    public R<Page<ChatMessage>> messageList(@RequestParam Long sessionId, PageQuery query) {
        return R.ok(conversationQueryService.pageLegacyCsMessages(SecurityUtils.getUserId(),
                "ADMIN".equals(SecurityUtils.getUserType()), sessionId, query));
    }
}
