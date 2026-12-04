package com.delta.marketing.controller;

import com.delta.common.domain.R;
import com.delta.marketing.dto.GrabRiskDto.*;
import com.delta.marketing.service.GrabRiskService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** 供管理员处理抢单风控记录与例外名单；名单变更独立于正常的接单资格判断。 */
@RestController
@RequestMapping("/admin/grab-risk")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class GrabRiskController {
    private final GrabRiskService service;

    // The global catch-all otherwise maps enum/number conversion failures to a generic 500.
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public org.springframework.http.ResponseEntity<R<Void>> handleInvalidGrabRiskFilter() {
        return org.springframework.http.ResponseEntity.badRequest().body(R.fail(400,"风控查询参数无效"));
    }

    @GetMapping("/overview")
    public R<GrabRiskOverview> getGrabRiskOverview() { return R.ok(service.overview()); }

    @GetMapping("/events")
    public R<GrabRiskPage<GrabRiskEvent>> listGrabRiskEvents(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size,
                                 @RequestParam(required=false) Long playerId, @RequestParam(required=false) Status status,
                                 @RequestParam(required=false) EventType reason) {
        return R.ok(service.events(page,size,playerId,status,reason));
    }

    @PostMapping("/events/{id}/review")
    public R<Void> reviewGrabRiskEvent(@PathVariable long id, @Valid @RequestBody GrabRiskReview input) {
        service.review(id,input); return R.ok();
    }

    @GetMapping("/whitelist")
    public R<GrabRiskPage<GrabRiskWhitelist>> listGrabRiskWhitelist(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size,
                                        @RequestParam(required=false) Long playerId,
                                        @RequestParam(defaultValue="false") boolean includeRevoked) {
        return R.ok(service.whitelist(page,size,playerId,includeRevoked));
    }

    @PostMapping("/whitelist")
    public R<GrabRiskWhitelist> createGrabRiskWhitelist(@Valid @RequestBody GrabRiskCreate input) { return R.ok(service.create(input)); }

    @PutMapping("/whitelist/{id}")
    public R<GrabRiskWhitelist> updateGrabRiskWhitelist(@PathVariable long id, @Valid @RequestBody GrabRiskEdit input) { return R.ok(service.edit(id,input)); }

    @DeleteMapping("/whitelist/{id}")
    public R<Void> revokeGrabRiskWhitelist(@PathVariable long id) { service.delete(id); return R.ok(); }
}
