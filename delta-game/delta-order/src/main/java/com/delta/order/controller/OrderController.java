package com.delta.order.controller;

import com.delta.order.service.CustomerOrderQueries;
import org.springframework.context.annotation.Import;
import com.delta.order.service.CustomerOrderReplacement;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderProgress;
import com.delta.order.entity.PlayerReplaceRequest;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@Import({CustomerOrderReplacement.class, CustomerOrderQueries.class})
@RequestMapping("/order")
@RequiredArgsConstructor
public class OrderController {
    private final CustomerOrderReplacement commands;
    private final CustomerOrderQueries queries;

    private final OrderService orderService;
    private final com.delta.order.service.OrderPricingService orderPricing;
    private final OrderProgressService orderProgressService;
    private final com.delta.common.security.service.RateLimitService limits;

    /** 查询服务端报价而不创建订单；规格、指派打手和优惠只作为待校验的报价条件。 */
    @GetMapping("/quote")
    public R<com.delta.order.dto.OrderQuote> quote(@RequestParam Long productId,
            @RequestParam(required=false) Long designatedPlayerId,@RequestParam(required=false) Integer playerLevelId,
            @RequestParam(required=false) Long couponId,@RequestParam(required=false) Long skuId,
            @RequestParam(required=false) Integer quantity,
            @RequestParam(required=false) List<Long> addonIds,
            jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store, private");
        Long userId=null;
        try{userId=SecurityUtils.getUserId();}catch(Exception ignored){}
        return R.ok(addonIds == null || addonIds.isEmpty()
                ? orderPricing.quote(productId,designatedPlayerId,playerLevelId,userId,couponId,skuId,false,quantity)
                : orderPricing.quote(productId,designatedPlayerId,playerLevelId,userId,couponId,skuId,false,quantity,addonIds));
    }

    /** 从登录态取买家并限流，订单金额和实际占用在下单事务中确定。 */
    @PostMapping
    public R<Order> create(@jakarta.validation.Valid @RequestBody CreateOrderRequest request) {
        Long userId=SecurityUtils.getUserId();
        limits.check("order-create:"+userId,10,60);
        return R.ok(orderService.createOrder(userId, request));
    }

    @GetMapping("/my")
    public R<Page<Order>> myOrders(PageQuery query, @RequestParam(required = false) String status) {
        return queries.myOrders(query, status);
    }

    @GetMapping("/{id}")
    public R<Order> detail(@PathVariable Long id) {
        return queries.detail(id);
    }

    /** 先校验调用者拥有此订单，再读取履约记录。 */
    @GetMapping("/{id}/progress")
    public R<List<OrderProgress>> progress(@PathVariable Long id) {
        queries.requireOwner(orderService.getById(id));
        List<OrderProgress> history = orderProgressService.list(new LambdaQueryWrapper<OrderProgress>()
                .eq(OrderProgress::getOrderId, id).orderByAsc(OrderProgress::getCreatedAt));
        history.forEach(entry -> {
            if (entry.getType() != null && entry.getType().startsWith("TEAMMATE_")) entry.setRemark(null);
        });
        return R.ok(history);
    }

    /** 校验归属后依据订单是否已支付选择取消或发起退款流程。 */
    @PostMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable Long id) {
        Order order=orderService.getById(id);
        queries.requireOwner(order);
        orderService.cancelOrder(id, order.getUserId());
        return R.ok();
    }

    /** 只有订单归属人可以提交完成确认；服务端重新校验可确认状态。 */
    @PostMapping("/{id}/confirm")
    public R<Void> confirm(@PathVariable Long id) {
        Order order=orderService.getById(id);
        queries.requireOwner(order);
        orderService.confirmOrder(id, order.getUserId());
        return R.ok();
    }

    @PostMapping("/{id}/replace")
    public R<Void> requestReplace(@PathVariable Long id, @RequestBody PlayerReplaceRequest req) {
        return commands.requestReplace(id, req);
    }
}
