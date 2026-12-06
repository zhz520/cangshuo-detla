package com.delta.user.controller;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.user.service.UserProfileReviewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 客服与管理员审核用户头像/昵称修改申请。 */
@RestController
@RequestMapping("/cs/user-profile-reviews")
@RequiredArgsConstructor
public class UserProfileReviewController {
    private final UserProfileReviewService reviews;

    public record ReviewDecision(boolean approved, @Size(max = 255) String note) {}

    @GetMapping
    @PreAuthorize("@staffPermissions.allowed('media.review')")
    public R<Map<String, Object>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(reviews.list(status, keyword, pageNum, pageSize));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@staffPermissions.allowed('media.review')")
    @OpLog(module = "user", operation = "审核用户头像与昵称")
    public R<Void> review(@PathVariable Long id, @Valid @RequestBody ReviewDecision body) {
        reviews.review(id, body.approved(), body.note(), SecurityUtils.getUserId(), SecurityUtils.getUserType());
        return R.ok();
    }
}
