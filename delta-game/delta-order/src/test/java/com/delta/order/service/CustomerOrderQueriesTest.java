package com.delta.order.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CustomerOrderQueriesTest {
    final OrderService orders = mock(OrderService.class);
    final OrderPlayerService players = mock(OrderPlayerService.class);
    final CrossModuleMapper users = mock(CrossModuleMapper.class);
    final CustomerOrderQueries queries = new CustomerOrderQueries(orders, players, users);

    @AfterEach void clearActor() {
        SecurityContextHolder.clearContext();
    }

    @Test void onlyAuthenticatedCustomerOwningTheOrderGetsAPreciseLinkedPublicId() {
        authenticate(41L, "USER");
        Order order = order();
        when(orders.getById(77L)).thenReturn(order);
        when(players.list(org.mockito.ArgumentMatchers.<Wrapper<OrderPlayer>>any())).thenReturn(List.of());
        when(users.selectPublicUserIdByPlayerId(81L)).thenReturn(9007199254740993L);

        assertThat(queries.detail(77L).getData().getPlayerUserId()).isEqualTo("9007199254740993");

        authenticate(42L, "USER");
        assertThatThrownBy(() -> queries.detail(77L)).isInstanceOf(BusinessException.class);
        verify(users, times(1)).selectPublicUserIdByPlayerId(81L);
    }

    @Test void guestsCannotFollowTheLinkedPublicCustomerIdentity() {
        authenticate(41L, "GUEST");
        when(orders.getById(77L)).thenReturn(order());
        when(players.list(org.mockito.ArgumentMatchers.<Wrapper<OrderPlayer>>any())).thenReturn(List.of());

        assertThat(queries.detail(77L).getData().getPlayerUserId()).isNull();
        verify(users, never()).selectPublicUserIdByPlayerId(81L);
    }

    private Order order() {
        Order order = new Order();
        order.setId(77L);
        order.setUserId(41L);
        order.setPlayerId(81L);
        return order;
    }

    private void authenticate(Long id, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", id, "userType", role), null, List.of()));
    }
}
