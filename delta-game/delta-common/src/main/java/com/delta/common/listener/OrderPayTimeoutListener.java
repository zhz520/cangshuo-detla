package com.delta.common.listener;

import com.delta.common.order.ExpiredOrderCancellation;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.listener.KeyExpirationEventMessageListener;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/** Redis 到期只触发检查；共享模式按事件所属租户执行，由数据库再次判定是否可取消。 */
@Slf4j
@Component
public class OrderPayTimeoutListener extends KeyExpirationEventMessageListener {
    private static final Pattern SOLO = Pattern.compile("order:pay_timeout:([1-9][0-9]{0,18})");
    private static final Pattern SHARED = Pattern.compile("delta:([^:]+):order:pay_timeout:([1-9][0-9]{0,18})");
    private final ExpiredOrderCancellation cancellation;
    private final TenantRegistry tenants;

    public OrderPayTimeoutListener(RedisMessageListenerContainer container, ExpiredOrderCancellation cancellation, TenantRegistry tenants) {
        super(container);
        this.cancellation=cancellation;
        this.tenants=tenants;
    }

    @Override
    public void onMessage(Message message,byte[] pattern) {
        try {
            String key=message.toString();
            if(tenants.isSharedEnabled()){
                var match=SHARED.matcher(key);
                if(!match.matches()) return;
                String tenant=match.group(1);
                long orderId=Long.parseLong(match.group(2));
                tenants.findById(tenant).filter(t->t.active()).ifPresent(t->
                        TenantContext.runAs(tenant,()->cancellation.cancel(orderId)));
            }else{
                var match=SOLO.matcher(key);
                if(match.matches()) cancellation.cancel(Long.parseLong(match.group(1)));
            }
        }catch(Exception error){
            log.warn("Redis 订单超时处理失败，等待数据库定时扫描重试",error);
        }
    }
}
