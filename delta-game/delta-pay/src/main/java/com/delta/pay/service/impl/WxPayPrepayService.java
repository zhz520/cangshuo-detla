package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.IdGenerator;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.WechatPayScene;
import com.delta.system.dto.RechargePackage;
import com.delta.system.service.SysConfigService;
import com.wechat.pay.java.service.payments.h5.model.H5Info;
import com.wechat.pay.java.service.payments.h5.model.PrepayResponse;
import com.wechat.pay.java.service.payments.h5.model.SceneInfo;
import com.wechat.pay.java.service.payments.jsapi.model.Amount;
import com.wechat.pay.java.service.payments.jsapi.model.Payer;
import com.wechat.pay.java.service.payments.jsapi.model.PrepayRequest;
import com.wechat.pay.java.service.payments.jsapi.model.PrepayWithRequestPaymentResponse;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Channel-scoped local payment creation and SDK prepay requests. Remote prepay stays outside the local transaction. */
@Service
@RequiredArgsConstructor
public class WxPayPrepayService {
    private final OrderService orderService;
    private final SysConfigService sysConfigService;
    private final WxPayConfiguration wxPayConfiguration;
    private final PaymentAccounts accounts;
    private final WxPayQueryService queries;

    Payment createWxPayment(IService<Payment> payments, Long orderId, Long userId, WechatPayScene scene, String wxAppId) {
        Order order = orderService.getById(orderId);
        if (order == null || !userId.equals(order.getUserId())) throw new BusinessException(404, "订单不存在");
        if (scene == WechatPayScene.MINIAPP && accounts.isGuestUser(userId))
            throw new BusinessException(403, "游客订单不能使用小程序支付，请使用网页微信支付");
        if (!OrderStatusEnum.PENDING_PAYMENT.name().equals(order.getStatus()))
            throw new BusinessException("订单状态不允许支付");
        com.delta.common.utils.Money.positive(order.getAmount());
        if (order.getPayDeadline() != null && order.getPayDeadline().isBefore(LocalDateTime.now()))
            throw new BusinessException("订单已超时，请重新下单");

        Payment paidPayment = payments.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getOrderId, orderId)
                .eq(Payment::getBizType, "ORDER")
                .eq(Payment::getStatus, "PAID")
                .last("LIMIT 1"));
        if (paidPayment != null) {
            throw new BusinessException(4010, "该订单已支付，请勿重复支付");
        }

        Payment existingPayment = payments.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getOrderId, orderId)
                .eq(Payment::getBizType, "ORDER")
                .eq(Payment::getStatus, "PAYING")
                .eq(Payment::getPayMethod, scene.payMethod())
                .eq(Payment::getWxAppId, normalizedAppId(wxAppId)));
        if (existingPayment != null) {
            return existingPayment;
        }

        Payment payment = new Payment();
        payment.setPaymentNo(IdGenerator.nextPaymentNo());
        payment.setOrderId(orderId);
        payment.setUserId(userId);
        payment.setBizType("ORDER");
        payment.setAmount(order.getAmount());
        payment.setPayMethod(scene.payMethod());
        payment.setWxAppId(normalizedAppId(wxAppId));
        payment.setStatus("PAYING");
        payments.save(payment);
        return payment;
    }

    Payment createPlayerDepositPayment(IService<Payment> payments, Long userId, WechatPayScene scene, String wxAppId) {
        accounts.lockUser(userId);
        BigDecimal amount = accounts.playerDepositRequiredAmount(userId);
        if(amount.signum()<=0) throw new BusinessException("当前无需缴纳打手押金");
        BigDecimal paid=accounts.playerDepositPaidAmount(userId);
        if (paid.compareTo(amount)>=0) throw new BusinessException("您已足额缴纳押金，无需重复支付");
        BigDecimal payable=amount.subtract(paid);
        closeOtherPendingPlayerDeposits(payments, userId, scene, wxAppId, payable);
        Payment paying = payments.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getUserId, userId)
                .eq(Payment::getBizType, "PLAYER_DEPOSIT")
                .eq(Payment::getStatus, "PAYING")
                .eq(Payment::getAmount, payable)
                .eq(Payment::getPayMethod, scene.payMethod())
                .eq(Payment::getWxAppId, normalizedAppId(wxAppId))
                .last("LIMIT 1"));
        if (paying != null) return paying;
        Payment payment = new Payment();
        payment.setPaymentNo(IdGenerator.nextPaymentNo());
        payment.setOrderId(null);
        payment.setUserId(userId);
        payment.setBizType("PLAYER_DEPOSIT");
        payment.setAmount(payable);
        payment.setPayMethod(scene.payMethod());
        payment.setWxAppId(normalizedAppId(wxAppId));
        payment.setStatus("PAYING");
        payments.save(payment);
        return payment;
    }

    Payment createRechargePayment(IService<Payment> payments, String packageId, Long userId, WechatPayScene scene, String wxAppId) {
        accounts.lockUser(userId);
        RechargePackage rechargePackage = sysConfigService.getRechargePackages(true).stream()
                .filter(item -> packageId != null && packageId.equals(item.getId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException("充值套餐不存在或已下架"));
        com.delta.common.utils.Money.positive(rechargePackage.getAmount());
        if(rechargePackage.getBonus()==null || rechargePackage.getBonus().signum()<0 || rechargePackage.getBonus().compareTo(new BigDecimal("1000000"))>0
                || rechargePackage.getBonus().stripTrailingZeros().scale()>2) throw new BusinessException(400,"充值赠送金额无效");

        Payment existing = payments.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getUserId, userId)
                .eq(Payment::getBizType, "RECHARGE")
                .eq(Payment::getStatus, "PAYING")
                .eq(Payment::getAmount, rechargePackage.getAmount())
                .eq(Payment::getRechargeBonus, rechargePackage.getBonus())
                .eq(Payment::getPayMethod, scene.payMethod())
                .eq(Payment::getWxAppId, normalizedAppId(wxAppId))
                .last("LIMIT 1"));
        if (existing != null) return existing;

        Payment payment = new Payment();
        payment.setPaymentNo(IdGenerator.nextPaymentNo());
        payment.setOrderId(null);
        payment.setUserId(userId);
        payment.setBizType("RECHARGE");
        payment.setAmount(rechargePackage.getAmount());
        payment.setRechargeBonus(rechargePackage.getBonus());
        payment.setPayMethod(scene.payMethod());
        payment.setWxAppId(normalizedAppId(wxAppId));
        payment.setStatus("PAYING");
        payments.save(payment);
        return payment;
    }

    Payment createPlayerRewardPayment(IService<Payment> payments, Long orderId, Long userId, BigDecimal amount, WechatPayScene scene, String wxAppId) {
        Order order = orderService.getById(orderId);
        if (order == null || !userId.equals(order.getUserId())) throw new BusinessException(404, "订单不存在");
        com.delta.common.utils.Money.positive(amount);
        String targetAppId = normalizedAppId(wxAppId);
        var pending = payments.list(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getUserId, userId)
                .eq(Payment::getOrderId, orderId)
                .eq(Payment::getBizType, "PLAYER_REWARD")
                .eq(Payment::getStatus, "PAYING")
                .last("FOR UPDATE"));
        var otherScenes = pending.stream().filter(item ->
                !scene.payMethod().equals(item.getPayMethod()) || !targetAppId.equals(item.getWxAppId())
                        || amount.compareTo(item.getAmount()) != 0).toList();
        if (!otherScenes.isEmpty()) {
            var clients = wxPayConfiguration.getClients();
            if (clients == null) throw new BusinessException(503, "暂时无法确认原打赏支付状态，请稍后重试");
            for (Payment item : otherScenes) {
                var resolution = queries.resolvePendingPayment(payments, item, clients, true);
                if (resolution == WxPayQueryService.PendingPaymentResolution.PAID)
                    throw new BusinessException(409, "该订单已完成打赏，请刷新状态");
                if (resolution == WxPayQueryService.PendingPaymentResolution.PROCESSING)
                    throw new BusinessException(409, "原打赏支付正在处理中，请稍后刷新");
            }
        }
        for (Payment item : pending) {
            if (scene.payMethod().equals(item.getPayMethod()) && targetAppId.equals(item.getWxAppId())
                    && amount.compareTo(item.getAmount()) == 0) {
                return item;
            }
        }
        Payment payment = new Payment();
        payment.setPaymentNo(IdGenerator.nextPaymentNo());
        payment.setOrderId(orderId);
        payment.setUserId(userId);
        payment.setBizType("PLAYER_REWARD");
        payment.setAmount(amount);
        payment.setPayMethod(scene.payMethod());
        payment.setWxAppId(targetAppId);
        payment.setStatus("PAYING");
        payments.save(payment);
        return payment;
    }

    private String normalizedAppId(String appId) {
        if(appId==null || appId.isBlank()) throw new BusinessException(400,"微信支付 AppID 未配置");
        return appId.trim();
    }

    private void closeOtherPendingPlayerDeposits(IService<Payment> payments, Long userId, WechatPayScene scene, String wxAppId, BigDecimal amount) {
        String targetAppId=normalizedAppId(wxAppId);
        java.util.List<Payment> pending=payments.list(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getUserId,userId)
                .eq(Payment::getBizType,"PLAYER_DEPOSIT")
                .eq(Payment::getStatus,"PAYING")
                .last("FOR UPDATE"));
        java.util.List<Payment> otherScenes=pending.stream().filter(payment ->
                !scene.payMethod().equals(payment.getPayMethod()) || !targetAppId.equals(payment.getWxAppId())
                        || amount.compareTo(payment.getAmount()) != 0)
                .toList();
        if(otherScenes.isEmpty()) return;
        var clients=wxPayConfiguration.getClients();
        if(clients==null) throw new BusinessException(503,"暂时无法确认原押金支付状态，请稍后重试");
        for(Payment payment:otherScenes) {
            WxPayQueryService.PendingPaymentResolution resolution=queries.resolvePendingPayment(payments, payment,clients,true);
            if(resolution==WxPayQueryService.PendingPaymentResolution.PAID)
                throw new BusinessException(409,"押金已支付，请刷新状态");
            if(resolution==WxPayQueryService.PendingPaymentResolution.PROCESSING)
                throw new BusinessException(409,"原押金支付正在处理中，请稍后刷新");
        }
    }

    public static PrepayWithRequestPaymentResponse jsapi(WxPayConfiguration.CachedClients clients, String appId,
                                                         Payment payment, String openid, String description) {
        var config = clients.getConfig();
        PrepayRequest request = new PrepayRequest();
        request.setAppid(appId);
        request.setMchid(config.mchId());
        request.setDescription(description);
        request.setOutTradeNo(payment.getPaymentNo());
        request.setNotifyUrl(config.notifyUrl());

        Amount amount = new Amount();
        amount.setTotal(com.delta.common.utils.Money.cents(payment.getAmount()));
        amount.setCurrency("CNY");
        request.setAmount(amount);

        Payer payer = new Payer();
        payer.setOpenid(openid);
        request.setPayer(payer);

        return clients.getJsapiService().prepayWithRequestPayment(request);
    }

    public static Map<String, String> paymentParams(PrepayWithRequestPaymentResponse response) {
        Map<String, String> params = new HashMap<>();
        params.put("timeStamp", response.getTimeStamp());
        params.put("nonceStr", response.getNonceStr());
        params.put("package", response.getPackageVal());
        params.put("signType", response.getSignType());
        params.put("paySign", response.getPaySign());
        return params;
    }

    public static PrepayResponse h5(WxPayConfiguration.CachedClients clients, Payment payment,
                                    String description, String clientIp) {
        com.wechat.pay.java.service.payments.h5.model.PrepayRequest request =
                new com.wechat.pay.java.service.payments.h5.model.PrepayRequest();
        request.setAppid(clients.getConfig().appId());
        request.setMchid(clients.getConfig().mchId());
        request.setDescription(description);
        request.setOutTradeNo(payment.getPaymentNo());
        request.setNotifyUrl(clients.getConfig().notifyUrl());
        com.wechat.pay.java.service.payments.h5.model.Amount amount =
                new com.wechat.pay.java.service.payments.h5.model.Amount();
        amount.setTotal(com.delta.common.utils.Money.cents(payment.getAmount()));
        amount.setCurrency("CNY");
        request.setAmount(amount);
        SceneInfo sceneInfo = new SceneInfo();
        sceneInfo.setPayerClientIp(clientIp);
        H5Info h5Info = new H5Info();
        h5Info.setType(clients.getConfig().h5Type());
        h5Info.setAppName(clients.getConfig().h5AppName());
        sceneInfo.setH5Info(h5Info);
        request.setSceneInfo(sceneInfo);
        return clients.getH5Service().prepay(request);
    }
}
