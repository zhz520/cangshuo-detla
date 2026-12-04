package com.delta.admin.controller;

import com.delta.admin.service.AdminBalanceAdjustmentService;
import com.delta.pay.service.TransactionService;
import org.springframework.beans.factory.annotation.Autowired;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.BatchIds;
import com.delta.common.domain.BatchResult;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.user.entity.User;
import com.delta.user.entity.Wallet;
import com.delta.user.service.UserService;
import com.delta.user.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 后台用户管理入口；账号字段变更与资金调整分开，余额写入不经过普通用户资料保存。 */
@RestController
@Import(AdminBalanceAdjustmentService.class)
@RequestMapping("/admin/user")
@RequiredArgsConstructor
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {
    // Keep the public five-argument constructor; Spring must supply the transactional command proxy.
    @Autowired
    private AdminBalanceAdjustmentService balances;
    private final UserService userService;
    private final WalletService walletService;
    private final OrderService orderService;
    private final TransactionService transactionService;
    private final com.delta.admin.service.UserManagementService management;

    public record BatchStatusRequest(List<Long> ids, Integer status) {}
    public record BatchIdsRequest(List<Long> ids) {}

    @OpLog(module = "user", operation = "新增用户")
    @PostMapping
    public R<User> create(@jakarta.validation.Valid @RequestBody com.delta.admin.service.UserManagementService.UserRequest body) { return R.ok(management.save(null,body)); }
    @OpLog(module = "user", operation = "编辑用户")
    @PutMapping("/{id}")
    public R<User> update(@PathVariable Long id,@jakarta.validation.Valid @RequestBody com.delta.admin.service.UserManagementService.UserRequest body) { return R.ok(management.save(id,body)); }
    @OpLog(module = "user", operation = "删除用户")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {management.delete(id);return R.ok();}

    @GetMapping("/list")
    public R<Page<User>> list(PageQuery query,
                              @RequestParam(value = "keyword", required = false) String keyword,
                              @RequestParam(value = "status", required = false) Integer status) {
        if(keyword!=null&&keyword.length()>64) return R.fail(400,"搜索内容过长");
        LambdaQueryWrapper<User> w = new LambdaQueryWrapper<User>()
                .eq(User::getIsGuest, 0)
                .and(keyword != null && !keyword.isBlank(), q->q.like(User::getNickname,keyword).or().like(User::getPhone,keyword))
                .eq(status != null, User::getStatus, status)
                .orderByDesc(User::getCreatedAt);
        Page<User> page = userService.page(new Page<>(query.getPageNum(), query.getPageSize()), w);
        management.populateMemberships(page.getRecords());
        for (User u : page.getRecords()) {
            Wallet wallet = walletService.getByUserId(u.getId());
            u.setBalance(wallet != null ? wallet.getBalance() : java.math.BigDecimal.ZERO);
        }
        return R.ok(page);
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        Map<String, Object> data = new HashMap<>();
        data.put("user", userService.getById(id));
        data.put("wallet", walletService.getByUserId(id));
        long orderCount = orderService.count(new LambdaQueryWrapper<Order>().eq(Order::getUserId, id));
        data.put("orderCount", orderCount);
        return R.ok(data);
    }

    @OpLog(module = "user", operation = "更新用户状态")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @RequestParam("status") Integer status) {
        management.setStatus(id,status);
        return R.ok();
    }

    @OpLog(module = "user", operation = "批量更新用户状态")
    @PostMapping("/batch/status")
    public R<BatchResult> batchStatus(@RequestBody BatchStatusRequest body) {
        if (body.status() == null || (body.status() != 0 && body.status() != 1))
            throw new BusinessException(400, "用户状态无效");
        List<Long> ids = BatchIds.normalize(body.ids(), 200);
        int success = 0;
        var failedIds = new ArrayList<Long>();
        var messages = new ArrayList<String>();
        for (Long id : ids) {
            try {
                management.setStatus(id, body.status());
                success++;
            } catch (BusinessException error) {
                failedIds.add(id);
                messages.add("用户 " + id + "：" + error.getMessage());
            } catch (RuntimeException error) {
                failedIds.add(id);
                messages.add("用户 " + id + "：操作失败");
            }
        }
        return R.ok(new BatchResult(success, failedIds.size(), failedIds, messages));
    }

    @OpLog(module = "user", operation = "批量删除用户")
    @PostMapping("/batch/delete")
    public R<BatchResult> batchDelete(@RequestBody BatchIdsRequest body) {
        List<Long> ids = BatchIds.normalize(body.ids(), 50);
        int success = 0;
        var failedIds = new ArrayList<Long>();
        var messages = new ArrayList<String>();
        for (Long id : ids) {
            try {
                management.delete(id);
                success++;
            } catch (BusinessException error) {
                failedIds.add(id);
                messages.add("用户 " + id + "：" + error.getMessage());
            } catch (RuntimeException error) {
                failedIds.add(id);
                messages.add("用户 " + id + "：操作失败");
            }
        }
        return R.ok(new BatchResult(success, failedIds.size(), failedIds, messages));
    }

    @OpLog(module = "user", operation = "调整用户余额")
    @PutMapping("/{id}/balance")
    public R<Void> adjustBalance(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        balances.adjust(id, body, transactionService);
        return R.ok();
    }
}
