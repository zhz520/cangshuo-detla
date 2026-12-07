package com.delta.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.delta.admin.controller.AdminOrderController;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.mapper.StatsMapper;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.order.service.OrderViewService;
import com.delta.pay.refund.OrderRefundWorkflowService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminOrderDetailTest {
    @Test
    void detailIncludesTeammateProfileStatusAndSplitPlan() {
        if (TableInfoHelper.getTableInfo(Order.class) == null)
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "staff-order-detail"), Order.class);
        OrderService orders = mock(OrderService.class);
        OrderPlayerService players = mock(OrderPlayerService.class);
        CrossModuleMapper cross = mock(CrossModuleMapper.class);
        Order order = new Order();
        order.setId(9L);
        order.setOrderNo("O-9");
        order.setUserId(7L);
        order.setPlayerId(3L);
        order.setStaffActionBlocks("CLAIM");
        OrderPlayer teammate = new OrderPlayer();
        teammate.setId(21L);
        teammate.setOrderId(9L);
        teammate.setPlayerId(5L);
        teammate.setRole("TEAMMATE");
        teammate.setStatus("ACCEPTED");
        teammate.setSplitType("FORTY_SIXTY");
        teammate.setSplitAmount(new BigDecimal("12.50"));
        teammate.setInvitedAt(LocalDateTime.of(2026, 11, 12, 10, 0));
        teammate.setAcceptedAt(LocalDateTime.of(2026, 11, 12, 10, 2));
        when(orders.getOne(any(Wrapper.class))).thenReturn(order);
        when(players.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(List.of(teammate));
        when(cross.selectUserNickname(7L)).thenReturn("下单用户");
        when(cross.selectUserPhone(7L)).thenReturn("13900000000");
        when(cross.selectPlayerNickname(3L)).thenReturn("主打手");
        when(cross.selectPlayerNickname(5L)).thenReturn("协同打手");
        when(cross.selectPlayerAvatar(5L)).thenReturn("/file/player.png");
        var membershipQuery = mock(com.delta.common.membership.CustomerMembershipQuery.class);
        var badge = new com.delta.common.membership.CustomerMembership("GOLD", "黄金会员",
                BigDecimal.ZERO, BigDecimal.ONE, 3, "lv3", null, 24);
        when(membershipQuery.find(List.of(7L))).thenReturn(java.util.Map.of(7L, badge));
        var orderView = new OrderViewService(cross, mock(StatsMapper.class), mock(JdbcTemplate.class), membershipQuery);
        var controller = new AdminOrderController(orders, mock(OrderProgressService.class), players, orderView,
                mock(OrderRefundWorkflowService.class));

        Order detail = controller.detail(9L).getData();

        assertThat(detail.getPlayerName()).isEqualTo("主打手");
        assertThat(detail.getStaffActionBlocks()).isEqualTo("CLAIM");
        assertThat(detail.getCustomerMembership()).isEqualTo(badge);
        assertThat(detail.getTeammates()).singleElement().satisfies(member -> {
            assertThat(member.getNickname()).isEqualTo("协同打手");
            assertThat(member.getAvatar()).isEqualTo("/file/player.png");
            assertThat(member.getStatus()).isEqualTo("ACCEPTED");
            assertThat(member.getSplitType()).isEqualTo("FORTY_SIXTY");
            assertThat(member.getSplitAmount()).isEqualByComparingTo("12.50");
            assertThat(member.getAcceptedAt()).isEqualTo(LocalDateTime.of(2026, 11, 12, 10, 2));
        });
    }
}
