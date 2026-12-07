package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.platform.PlatformService;
import com.delta.common.event.BusinessEvent;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.sms.service.SmsGatewayClient;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Central recipient routing for official-account and business SMS notifications. */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationCenterService {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Asia/Shanghai");
    private static final Set<String> ORDER_EVENTS=Set.of(
            "ORDER_PAID","ORDER_ASSIGNED","ORDER_REASSIGNED","ORDER_ACCEPTED","ORDER_STARTED","ORDER_COMPLETED",
            "ORDER_CONFIRMED");
    private static final Set<String> REFUND_EVENTS=Set.of(
            "REFUND_REQUESTED","REFUND_CS_REVIEWING","REFUND_CS_REVIEWED","REFUND_ADMIN_APPROVED",
            "REFUND_ADMIN_REJECTED","REFUND_PROCESSING","REFUND_SUCCEEDED","REFUND_FAILED");
    private static final Set<String> COMPLAINT_EVENTS=Set.of(
            "NEW_COMPLAINT","COMPLAINT_APPEALED","COMPLAINT_REFUND_PENDING","COMPLAINT_RESOLVED");
    private static final Set<String> TAILORED_COMPLAINT_EVENTS=Set.of(
            "COMPLAINT_APPEALED","COMPLAINT_REFUND_PENDING","COMPLAINT_RESOLVED");
    private static final Set<String> STAFF_REVIEW_EVENTS=Set.of(
            "PLAYER_APPLICATION_SUBMITTED","PLAYER_APPROVED","PLAYER_REJECTED",
            "MATERIAL_SUBMITTED","MATERIAL_REVIEWED","PLAYER_FROZEN","PLAYER_UNFROZEN");
    private static final Set<String> WITHDRAW_EVENTS=Set.of(
            "WITHDRAW_APPLY","WITHDRAW_COMPLETED","WITHDRAW_REJECTED");
    private final JdbcTemplate jdbc;
    private final OfficialWechatService wechat;
    private final SmsNoticeService sms;
    private final StaffPermissions permissions;
    private final PlatformService platform;
    private final SmsGatewayClient smsGateway;
    @Autowired(required=false) private SysConfigService configs;

    static final List<Map<String,String>> CUSTOM_COPY_PLACEHOLDERS=List.of(
            Map.of("key","{siteName}","label","站点名称"),
            Map.of("key","{orderNo}","label","订单编号"),
            Map.of("key","{productName}","label","商品名称"),
            Map.of("key","{amount}","label","订单金额"),
            Map.of("key","{status}","label","当前状态"),
            Map.of("key","{customerName}","label","客户昵称"),
            Map.of("key","{playerName}","label","打手昵称"),
            Map.of("key","{message}","label","默认内容")
    );

    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void onBusinessEvent(BusinessEvent event){
        try{
            dispatch(event.getEventType(),event.getUserType(),event.getUserId(),event.getOrderId(),
                    event.getMessage(),Long.toString(event.getTimestamp()),event.getApproval(),event.getRefundRequestId());
        }catch(Exception error){
            log.error("通知中心事件分发失败: {}",event.getEventType(),error);
        }
    }

    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void onOrderConfirmed(OrderConfirmedEvent event){
        try{
            String operator=event.getOperatorType();
            dispatch("ORDER_CONFIRMED","SYSTEM",null,event.getOrderId(),
                    "订单已确认完成"+("ADMIN".equals(operator)?"（管理员确认）":"CS".equals(operator)?"（客服确认）":""),
                    Long.toString(event.getTimestamp()),null,null);
        }catch(Exception error){
            log.error("订单确认通知分发失败: orderId={}",event.getOrderId(),error);
        }
    }

    // 按业务事件及订单归属确定收件人；退款使用退款单维度去重，不与普通订单提醒混用。
    private void dispatch(String eventType,String sourceType,Long sourceId,Long orderId,String baseMessage,String eventStamp,
                          BusinessEvent.Approval approval,Long refundRequestId){
        String group=OfficialWechatService.groupForEvent(eventType);
        if(!isSupported(eventType,group))return;
        boolean refund=RefundChannelPolicy.refund(eventType);
        if(refund && (refundRequestId==null || !RefundChannelPolicy.hasAudience(eventType)))return;
        Map<String,Recipient> recipients=new LinkedHashMap<>();
        Map<String,Object> order=orderId==null||WITHDRAW_EVENTS.contains(eventType)?null:order(orderId);
        if(refund && orderId!=null && order==null)return;

        if(sourceId!=null&&sourceType!=null&&!dynamicSubmission(eventType)&&(!refund || orderId==null&&"PLAYER".equals(sourceType))){
            add(recipients,sourceType,sourceId,null);
        }
        // Complaint publishers emit one tailored event per customer/player. Routing each event to
        // every order party would make the first event suppress the second recipient's message.
        if(order!=null&&!TAILORED_COMPLAINT_EVENTS.contains(eventType)){
            if(RefundChannelPolicy.allows(eventType,"USER"))add(recipients,"USER",number(order.get("user_id")),null);
            if(!"ORDER_PAID".equals(eventType)&&!"ORDER_CONFIRMED".equals(eventType)&&RefundChannelPolicy.allows(eventType,"PLAYER"))addOrderPlayers(recipients,orderId,order);
        }
        if(ORDER_EVENTS.contains(eventType)&&"ORDER_PAID".equals(eventType))addNewOrderPlayers(recipients,order);
        if(REFUND_EVENTS.contains(eventType)||COMPLAINT_EVENTS.contains(eventType)||STAFF_REVIEW_EVENTS.contains(eventType)
                ||WITHDRAW_EVENTS.contains(eventType)||ORDER_EVENTS.contains(eventType)){
            if(RefundChannelPolicy.allows(eventType,"CS"))addStaff(recipients,group,order);
        }

        String orderText=orderSummary(order,eventType);
        String defaultMessage=baseMessage==null||baseMessage.isBlank()?orderText:baseMessage;
        JSONObject customCopy=customCopyMap();
        String siteName=configs==null?"":java.util.Objects.toString(configs.getConfigValue("site_name",""),"");
        for(Recipient recipient:recipients.values()){
            if (!RefundChannelPolicy.allows(eventType,recipient.type)) continue;
            try{
                String message=messageFor(recipient,eventType,group,defaultMessage,orderText,order,customCopy,siteName);
                String scope;
                if(refund){
                    if(platform.featureEnabled("official_wechat_notifications"))
                        wechat.enqueueRefund(eventType,recipient.type,recipient.id,orderId,message,refundRequestId);
                    if(smsGateway!=null&&smsGateway.enabled()){
                        String phone=recipient.phone==null?sms.phoneFor(recipient.type,recipient.id):recipient.phone;
                        sms.enqueueRefund(eventType,group,recipient.type,recipient.id,orderId,phone,message,refundRequestId);
                    }
                    continue;
                } else if(ORDER_EVENTS.contains(eventType)){
                    scope=LocalDate.now(BUSINESS_ZONE).toString();
                }else if(COMPLAINT_EVENTS.contains(eventType)
                        &&("ADMIN".equals(recipient.type)||"CS".equals(recipient.type))){
                    // Paired customer/player complaint events share one staff notice.
                    scope=LocalDate.now(BUSINESS_ZONE).toString();
                }else{
                    // Refund numbers, review notes and tailored complaint text distinguish real repeat events.
                    scope="event:"+eventStamp+"|"+defaultMessage;
                }
                String dedupe=digest(scope+"|"+eventType+"|"+orderId+"|"+recipient.type+"|"+recipient.id);
                if(platform.featureEnabled("official_wechat_notifications")){
                    if ("PLAYER_APPROVED".equals(eventType))
                        wechat.enqueueApproval(recipient.type,recipient.id,message,dedupe,approval);
                    else wechat.enqueue(eventType,recipient.type,recipient.id,orderId,message,dedupe);
                }
                String phone=recipient.phone==null?sms.phoneFor(recipient.type,recipient.id):recipient.phone;
                if(phone==null)phone="";
                if(smsGateway!=null&&smsGateway.enabled())
                    sms.enqueue(eventType,group,recipient.type,recipient.id,orderId,phone,message,digest("sms|"+dedupe));
            }catch(Exception error){
                log.error("通知接收人入队失败: event={}, recipient={}:{}",eventType,recipient.type,recipient.id,error);
            }
        }
    }

    private boolean isSupported(String event,String group){
        return ORDER_EVENTS.contains(event)||REFUND_EVENTS.contains(event)||COMPLAINT_EVENTS.contains(event)
                ||STAFF_REVIEW_EVENTS.contains(event)||WITHDRAW_EVENTS.contains(event);
    }

    private boolean dynamicSubmission(String event){
        return "PLAYER_APPLICATION_SUBMITTED".equals(event)||"MATERIAL_SUBMITTED".equals(event);
    }

    private void addOrderPlayers(Map<String,Recipient> recipients,Long orderId,Map<String,Object> order){
        add(recipients,"PLAYER",number(order.get("player_id")),null);
        for(Map<String,Object> row:jdbc.queryForList(
                "SELECT player_id FROM order_player WHERE order_id=? AND status='ACCEPTED'",orderId)){
            add(recipients,"PLAYER",number(row.get("player_id")),null);
        }
    }

    private void addNewOrderPlayers(Map<String,Recipient> recipients,Map<String,Object> order){
        Long primary=number(order==null?null:order.get("player_id"));
        if(primary!=null){add(recipients,"PLAYER",primary,null);return;}
        Long designated=number(order==null?null:order.get("designated_player_id"));
        if(designated!=null){add(recipients,"PLAYER",designated,null);return;}
        List<Map<String,Object>> online=jdbc.queryForList(
                "SELECT id,phone FROM player WHERE deleted=0 AND status='ACTIVE' AND is_online=1");
        List<Map<String,Object>> targets=online.isEmpty()?
                jdbc.queryForList("SELECT id,phone FROM player WHERE deleted=0 AND status='ACTIVE'"):online;
        String noOnline=online.isEmpty()?"当前暂无打手在线":null;
        for(Map<String,Object> player:targets){
            add(recipients,"PLAYER",number(player.get("id")),player.get("phone")==null?null:String.valueOf(player.get("phone")),noOnline);
        }
    }

    // 有归属客服时仅考虑该客服，且必须当班并具备对应通知类别的权限。
    private void addStaff(Map<String,Recipient> recipients,String group,Map<String,Object> order){
        Long owner = order == null || order.get("cs_id") == null ? null : ((Number) order.get("cs_id")).longValue();
        for(Map<String,Object> staff:jdbc.queryForList(
                "SELECT a.id,a.role,a.phone,COALESCE(s.online,0) AS shift_online FROM admin a " +
                        "LEFT JOIN staff_shift s ON s.admin_id=a.id WHERE a.status=1 AND a.deleted=0")){
            String role=com.delta.common.security.utils.AdminRolePolicy.effectiveRole(String.valueOf(staff.get("role")));
            if("CS".equals(role)&&((Number)staff.get("shift_online")).intValue()!=1)continue;
            if("CS".equals(role)&&owner!=null&&!owner.equals(((Number)staff.get("id")).longValue()))continue;
            if(!permissionFor(role,number(staff.get("id")),group))continue;
            add(recipients,role,number(staff.get("id")),staff.get("phone")==null?null:String.valueOf(staff.get("phone")));
        }
    }

    private boolean permissionFor(String role,Long id,String group){
        if("ADMIN".equals(role))return true;
        List<String> grants=permissions.forStaff(id,role);
        if("refund_status".equals(group))return grants.contains("order.refund");
        if(grants.contains("*"))return true;
        return switch(group){
            case "new_order"->grants.contains("order.read")||grants.contains("order.manage");
            case "order_status"->grants.contains("order.read")||grants.contains("order.manage");
            case "complaint_status"->grants.contains("order.manage")||grants.contains("order.read");
            case "staff_review"->grants.contains("player.manage")||grants.contains("media.review");
            default->false;
        };
    }

    private String messageFor(Recipient recipient,String event,String group,String base,String orderText,
                              Map<String,Object> order,JSONObject customCopy,String siteName){
        String standard=standardMessageFor(recipient,event,group,base,orderText);
        if(customCopy==null||customCopy.isEmpty()) return standard;
        String wechatGroup=OfficialWechatService.wechatGroupForEvent(event);
        String template=customCopy.getString(recipient.type+":"+wechatGroup);
        if((template==null||template.isBlank()) && !wechatGroup.equals(group))
            template=customCopy.getString(recipient.type+":"+group);
        if(template==null||template.isBlank()) return standard;
        String orderNo=order==null?"-":java.util.Objects.toString(order.get("order_no"),"-");
        String productName=order==null?"-":java.util.Objects.toString(order.get("product_name"),"-");
        String amount=order==null||order.get("amount")==null?"0.00":String.valueOf(order.get("amount"));
        String customerName=order==null||order.get("customer_name")==null?"-":String.valueOf(order.get("customer_name"));
        String playerName=order==null||order.get("player_name")==null?"未指派":String.valueOf(order.get("player_name"));
        String rendered=template
                .replace("{siteName}",siteName)
                .replace("{orderNo}",orderNo)
                .replace("{productName}",productName)
                .replace("{amount}",amount)
                .replace("{status}",baseStatus(event))
                .replace("{customerName}",customerName)
                .replace("{playerName}",playerName)
                .replace("{message}",standard)
                .replaceAll("[\\r\\n\\t]+"," ").trim();
        return rendered.isEmpty()?standard:rendered.substring(0,Math.min(1000,rendered.length()));
    }

    private String standardMessageFor(Recipient recipient,String event,String group,String base,String orderText){
        if(WITHDRAW_EVENTS.contains(event)&&("ADMIN".equals(recipient.type)||"CS".equals(recipient.type)))
            return "提现流程更新："+base;
        if("PLAYER".equals(recipient.type)&&"ORDER_PAID".equals(event))
            return "新订单待接单："+orderText+(recipient.note==null?"":"；"+recipient.note);
        if("ADMIN".equals(recipient.type)||"CS".equals(recipient.type)){
            return switch(group){
                case "new_order"->"新订单待处理："+orderText;
                case "order_status"->"订单状态更新："+orderText;
                case "refund_status"->"退款流程更新："+base;
                case "complaint_status"->"投诉处理更新："+base;
                case "staff_review"->"人员审核更新："+base;
                default->base;
            };
        }
        return base;
    }

    private JSONObject customCopyMap(){
        if(configs==null) return null;
        try{
            String raw=configs.getConfigValue("wechat.notice.custom_copy","{}");
            return raw==null||raw.isBlank()?null:JSON.parseObject(raw);
        }catch(Exception ignored){return null;}
    }

    private String orderSummary(Map<String,Object> order,String event){
        if(order==null)return baseStatus(event);
        Object amount=order.get("amount");
        return "订单"+order.get("order_no")+" "+baseStatus(event)+"，客户："+(order.get("customer_name")==null?"-":order.get("customer_name"))+
                "，打手："+(order.get("player_name")==null?"未指派":order.get("player_name"))+"，商品："+order.get("product_name")+"，金额：¥"+amount;
    }

    private static String baseStatus(String event){return SmsNoticeService.statusText(event);}

    private Map<String,Object> order(Long id){
        List<Map<String,Object>> rows=jdbc.queryForList(
                "SELECT o.id,o.order_no,o.user_id,o.player_id,o.designated_player_id,o.product_name,o.amount,o.status,o.cs_id,u.nickname AS customer_name,p.nickname AS player_name FROM `order` o LEFT JOIN `user` u ON u.id=o.user_id LEFT JOIN player p ON p.id=o.player_id WHERE o.id=?",id);
        return rows.isEmpty()?null:rows.get(0);
    }

    private static void add(Map<String,Recipient> recipients,String type,Long id,String phone){add(recipients,type,id,phone,null);}
    private static void add(Map<String,Recipient> recipients,String type,Long id,String phone,String note){
        if(id==null||type==null)return;
        String normalized=type.toUpperCase(Locale.ROOT);
        if("BOTH".equals(normalized))normalized="ADMIN";
        if(!Set.of("USER","GUEST","PLAYER","ADMIN","CS").contains(normalized))return;
        recipients.putIfAbsent(normalized+":"+id,new Recipient(normalized,id,phone,note));
    }
    private static Long number(Object value){return value instanceof Number n?n.longValue():value==null?null:Long.valueOf(String.valueOf(value));}
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private record Recipient(String type,Long id,String phone,String note){}
}
