package com.delta.order.service;

import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.system.service.SysConfigService;
import java.math.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** One settlement budget for invitations and immediate staff changes. */
public final class OrderTeamShares {
    private OrderTeamShares() {}

    public static void validateShares(Order order, List<OrderPlayer> roster, SysConfigService config) {
        validateShares(order, roster, config, false);
    }

    /** New commitments must leave at least the smallest currency unit for the active primary. */
    public static void validateNewShares(Order order, List<OrderPlayer> roster, SysConfigService config) {
        validateShares(order, roster, config, true);
    }

    private static void validateShares(Order order, List<OrderPlayer> roster, SysConfigService config, boolean reservePrimary) {
        if (roster.isEmpty()) return;
        var current = roster.stream().filter(m -> "ACCEPTED".equals(m.getStatus())).toList();
        var standalone = roster.stream().filter(m -> "INVITED".equals(m.getStatus()) && m.getReplacesParticipantId() == null).toList();
        var replacements = roster.stream().filter(m -> "INVITED".equals(m.getStatus()) && m.getReplacesParticipantId() != null)
                .collect(Collectors.toMap(OrderPlayer::getReplacesParticipantId, Function.identity()));
        BigDecimal rate = order.getCommissionRate() == null
                ? new BigDecimal(config.getConfigValue("settlement.commission_rate", "0.2")) : order.getCommissionRate();
        if (rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0)
            throw new BusinessException(409, "抽佣比例无效");
        BigDecimal available = order.getAmount().subtract(order.getAmount().multiply(rate).setScale(2, RoundingMode.HALF_UP));
        if (available.signum() <= 0) throw new BusinessException(409, "订单没有可分配的收益");
        // Check every possible headcount. Within each headcount, select the largest share
        // for each replacement slot and the largest ordinary invitations.
        for (int added = 0; added <= standalone.size(); added++) {
            int sharing = current.size() + added;
            BigDecimal total = BigDecimal.ZERO;
            for (OrderPlayer m : current) {
                BigDecimal share = share(m, available, sharing);
                OrderPlayer incoming = replacements.get(m.getId());
                // 换人前后共用同一席位；按两种结果中较高的分成预留，而不是同时计算两人。
                if (incoming != null) share = share.max(share(incoming, available, sharing));
                total = total.add(share);
            }
            total = total.add(standalone.stream().map(m -> share(m, available, sharing))
                    .sorted(Comparator.reverseOrder()).limit(added).reduce(BigDecimal.ZERO, BigDecimal::add));
            if (total.compareTo(available) > 0) throw new BusinessException(409, "队伍分成总额超过可结算收益");
            if (reservePrimary && available.subtract(total).compareTo(new BigDecimal("0.01")) < 0)
                throw new BusinessException(409, "新的分成必须为主打手至少保留一分");
        }
    }

    public static BigDecimal share(OrderPlayer m, BigDecimal amount, int sharing) {
        String split = Objects.toString(m.getSplitType(), "FIFTY_FIFTY");
        return switch (split) {
            case "CUSTOM" -> {
                if (m.getSplitAmount() == null || m.getSplitAmount().signum() <= 0)
                    throw new BusinessException(409, "自定义分成必须大于零");
                yield m.getSplitAmount().setScale(2, RoundingMode.HALF_UP);
            }
            case "FORTY_SIXTY" -> amount.multiply(new BigDecimal("0.4")).setScale(2, RoundingMode.HALF_UP);
            case "THIRTY_SEVENTY" -> amount.multiply(new BigDecimal("0.3")).setScale(2, RoundingMode.HALF_UP);
            case "FIFTY_FIFTY" -> amount.divide(BigDecimal.valueOf(sharing + 1L), 2, RoundingMode.HALF_UP);
            default -> throw new BusinessException(409, "分成方式无效");
        };
    }

}
