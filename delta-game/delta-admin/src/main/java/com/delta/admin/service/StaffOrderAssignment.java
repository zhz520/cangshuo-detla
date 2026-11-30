package com.delta.admin.service;

import com.delta.common.domain.R;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.common.security.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class StaffOrderAssignment {
    private final OrderService orderService;

    @Transactional(rollbackFor = Exception.class)
    public R<Void> assignCs(Long id, Map<String, Long> body) {
        Order order = orderService.getById(id);
        if (order == null) return R.fail(404, "订单不存在");
        Long csId = body == null ? null : body.get("csId");
        orderService.assignCs(id, csId, SecurityUtils.getUserId());
        return R.ok();
    }
}
