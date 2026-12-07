package com.delta.player.controller;

import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.service.OrderService;
import com.delta.player.service.PlayerDirectoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 面向普通用户的打手查询与指定接口
 * 路径挂在 /order 下，与前端 api/order.js 对应
 */
@RestController
@RequestMapping("/order")
@RequiredArgsConstructor
public class UserPlayerController {
    private final OrderService orderService;
    private final PlayerDirectoryService directory;

    @GetMapping("/available-players")
    public R<Map<String, Object>> availablePlayers(PageQuery query,
                                                    @RequestParam(value = "keyword", required = false) @jakarta.validation.constraints.Size(max = 50) String keyword) {
        return R.ok(directory.checkoutCandidates(query, keyword));
    }

    /** 指定打手并直接指派（订单 PAID 且未分配时可用） */
    @PostMapping("/{id}/designate-player")
    public R<Void> designatePlayer(@PathVariable Long id, @RequestBody Map<String, Long> body) {
        orderService.designateByCustomer(id, body == null ? null : body.get("playerId"),
                SecurityUtils.getUserId(), SecurityUtils.getUserType());
        return R.ok();
    }
}
