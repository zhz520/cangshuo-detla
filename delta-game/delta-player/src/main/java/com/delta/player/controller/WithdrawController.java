package com.delta.player.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.player.dto.WithdrawRequest;
import com.delta.player.entity.Withdraw;
import com.delta.player.service.PlayerWithdrawService;
import com.delta.player.service.WithdrawDepositPolicy;
import com.delta.player.service.WithdrawProofReader;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/player/withdraw")
@RequiredArgsConstructor
public class WithdrawController {
    private final PlayerWithdrawService withdraws;
    private final WithdrawProofReader proofs;

    @GetMapping("/deposit-status")
    public R<WithdrawDepositPolicy.Status> depositStatus() {
        return R.ok(withdraws.depositStatus(SecurityUtils.getUserId()));
    }

    @GetMapping({"" , "/list"})
    public R<Page<Withdraw>> list(PageQuery query) {
        return R.ok(withdraws.list(SecurityUtils.getUserId(), query));
    }

    @GetMapping("/{id}")
    public R<Withdraw> detail(@PathVariable Long id) {
        return R.ok(withdraws.detail(SecurityUtils.getUserId(), id));
    }

    @GetMapping(value = "/{id}/proof", produces = {"image/png", "image/jpeg", "image/gif"})
    @PreAuthorize("hasRole('PLAYER')")
    public ResponseEntity<byte[]> proof(@PathVariable Long id, HttpServletRequest request) {
        if (!"PLAYER".equals(SecurityUtils.getUserType())) return ResponseEntity.status(403).build();
        var recorded = withdraws.ownedProof(SecurityUtils.getUserId(), id);
        if (recorded == null || recorded.isBlank()) return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        var picture = proofs.open(recorded, request.getServerName());
        if (picture.isEmpty()) return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "inline")
                .contentType(picture.get().type()).body(picture.get().bytes());
    }

    @PostMapping
    public R<Void> apply(@RequestBody WithdrawRequest req) {
        withdraws.apply(SecurityUtils.getUserId(), req);
        return R.ok();
    }
}
