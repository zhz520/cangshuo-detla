package com.delta.admin.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.R;
import com.delta.order.dto.AdminReviewFilter;
import com.delta.order.dto.AdminReviewReference;
import com.delta.order.dto.AdminReviewWriteRequest;
import com.delta.order.dto.ReviewView;
import com.delta.order.service.ReviewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/admin/review")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN','CS')")
public class AdminReviewController {
    private final ReviewService reviewService;

    @GetMapping("/list")
    public R<Page<ReviewView>> list(@RequestParam(defaultValue = "1") int pageNum,
                                   @RequestParam(defaultValue = "10") int pageSize,
                                   @RequestParam(required = false) Long productId,
                                   @RequestParam(required = false) Long playerId,
                                   @RequestParam(required = false) Integer rating,
                                   @RequestParam(required = false) Boolean anonymous,
                                   @RequestParam(required = false) String keyword,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                                   LocalDateTime startTime,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                                   LocalDateTime endTime) {
        return R.ok(reviewService.adminReviews(
                new AdminReviewFilter(productId, playerId, rating, anonymous, keyword, startTime, endTime), pageNum, pageSize));
    }

    @GetMapping("/references")
    public R<List<AdminReviewReference>> references(@RequestParam String kind,
                                                    @RequestParam(required = false) String keyword) {
        return R.ok(reviewService.adminReferences(kind, keyword));
    }

    @PostMapping
    public R<Void> create(@Valid @RequestBody AdminReviewWriteRequest request) {
        reviewService.createAdminReview(request);
        return R.ok();
    }

    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody AdminReviewWriteRequest request) {
        reviewService.updateAdminReview(id, request);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        reviewService.deleteAdminReviews(List.of(id));
        return R.ok();
    }

    @PostMapping("/batch-delete")
    public R<Void> batchDelete(@Valid @RequestBody BatchDelete request) {
        reviewService.deleteAdminReviews(request.ids());
        return R.ok();
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public R<Void> invalidFilter() {
        return R.fail(400, "评价参数格式无效");
    }

    public record BatchDelete(@NotEmpty @Size(max = 100) List<@NotNull @Positive Long> ids) {}
}
