package com.delta.notification.service;

import com.delta.common.tenant.LeasedTenantJobs;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant-scoped queue persistence. The facade owns synchronization; the SQL claim also guards competing workers. */
@Slf4j
@RequiredArgsConstructor
final class OfficialWechatQueue {
 private final JdbcTemplate jdbc;
 private final WechatNotificationSender senders;

 @FunctionalInterface
 interface Delivery {
  void send(Map<String,Object> row, WechatNotificationSender.Selection sender) throws Exception;
 }
 static final class DeliveryError extends RuntimeException {
  DeliveryError(String code) { super(code); }
 }
 void enqueue(String event,String type,Long user,Long order,String message,String dedupeKey){
  if ("PLAYER_APPROVED".equals(event) || RefundChannelPolicy.refund(event)) return; // Requires a typed snapshot.
  persist(event,type,user,order,message,dedupeKey,null,null);
 }
 void enqueueRefund(String event,String type,Long user,Long order,String message,long requestId){
  if(user==null || !RefundChannelPolicy.hasAudience(event))return;
  persist(event,type,user,order,message,RefundChannelPolicy.key(order==null,requestId,event,type,user),null,
    order==null?null:requestId);
 }
 void enqueueApproval(String type,Long user,String message,String dedupeKey,com.delta.common.event.BusinessEvent.Approval approval){
  if(approval==null || approval.operator()==null || approval.operator().isBlank() || approval.approvedAt()==null
          || !WechatAccountService.approvalRole(type)) return;
  persist("PLAYER_APPROVED",type,user,null,message,dedupeKey,approval,null);
 }
 private void persist(String event,String type,Long user,Long order,String message,String dedupeKey,
                            com.delta.common.event.BusinessEvent.Approval approval,Long refundRequestId){
  if(!RefundChannelPolicy.allows(event,type) || (RefundChannelPolicy.refund(event)&&order!=null&&refundRequestId==null))return;
  if(user==null||dedupeKey==null||dedupeKey.isBlank())return;
  Integer exists=jdbc.queryForObject("SELECT COUNT(*) FROM wechat_notice_queue WHERE dedupe_key=?",Integer.class,dedupeKey);
  if(exists!=null&&exists>0)return;
  String safe=Objects.toString(message,"");
  try{
   String id=UUID.randomUUID().toString(), body=safe.substring(0,Math.min(1000,safe.length()));
   if(approval!=null) jdbc.update("INSERT INTO wechat_notice_queue(id,dedupe_key,event_type,user_type,user_id,order_id,message,approval_operator,approval_epoch_ms,status) VALUES (?,?,?,?,?,?,?,?,?,'PENDING')",
     id,dedupeKey,event,type,user,order,body,approval.operator(),approval.approvedAt().toEpochMilli());
   else if(refundRequestId!=null) jdbc.update("INSERT INTO wechat_notice_queue(id,dedupe_key,event_type,user_type,user_id,order_id,message,refund_request_id,status) VALUES (?,?,?,?,?,?,?,?,'PENDING')",
     id,dedupeKey,event,type,user,order,body,refundRequestId);
   else jdbc.update("INSERT INTO wechat_notice_queue(id,dedupe_key,event_type,user_type,user_id,order_id,message,status) VALUES (?,?,?,?,?,?,?,'PENDING')",
     id,dedupeKey,event,type,user,order,body);
  }catch(org.springframework.dao.DuplicateKeyException ignored){
   // A concurrent producer already queued this exact event.
  }
 }
 // 先用条件更新认领待发记录；请求结果不明确时记为送达未知，不自动重发。
 boolean deliver(BooleanSupplier licensed, Predicate<WechatNotificationSender.Selection> enabled, Delivery transport){
  try{
   jdbc.update("UPDATE wechat_notice_queue SET status='EXPIRED',last_error='WECHAT_EXPIRED' WHERE status IN ('PENDING','RETRY') AND created_at<?",LocalDateTime.now().minusDays(1));
   jdbc.update("DELETE FROM wechat_notice_queue WHERE status IN ('SENT','FAILED','EXPIRED') AND created_at<?",LocalDateTime.now().minusDays(30));
  }catch(Exception error){log.warn("公众号通知队列清理失败",error);}
  if(!licensed.getAsBoolean())return false;
  // Don't consume attempts while an administrator needs to select/enable a sender.
  jdbc.update("UPDATE wechat_notice_queue SET status='DELIVERY_UNKNOWN',last_error='WECHAT_DELIVERY_UNKNOWN' WHERE status='SENDING' AND next_at<CURRENT_TIMESTAMP");
  for(var row:jdbc.queryForList("SELECT * FROM wechat_notice_queue WHERE status IN ('PENDING','RETRY') AND next_at<=CURRENT_TIMESTAMP ORDER BY created_at LIMIT 20")){
   LeasedTenantJobs.checkpoint();
   if(!RefundChannelPolicy.prepare(jdbc,RefundChannelPolicy.Channel.WECHAT,row))continue;
   var sender=senders.current();
   if(!enabled.test(sender))return false;
   String id=(String)row.get("id");int attempts=((Number)row.get("attempts")).intValue()+1;
   if(jdbc.update("UPDATE wechat_notice_queue SET status='SENDING',attempts=?,next_at=? WHERE id=? AND status IN ('PENDING','RETRY')",attempts,LocalDateTime.now().plusMinutes(5),id)==0)continue;
   try{transport.send(row,sender);jdbc.update("UPDATE wechat_notice_queue SET status='SENT',last_error=NULL WHERE id=?",id);}
   catch(Exception error){
    LeasedTenantJobs.itemFailed();
    String code=error instanceof DeliveryError?error.getMessage():"WECHAT_TEMPORARILY_UNAVAILABLE";
    boolean ambiguous=!(error instanceof DeliveryError)||"WECHAT_HTTP_ERROR".equals(code);
    String status=ambiguous?"DELIVERY_UNKNOWN":attempts>=5 || Set.of("RECIPIENT_NOT_SUBSCRIBED","APPROVAL_SNAPSHOT_MISSING","APPROVAL_TEMPLATE_MISMATCH").contains(code)?"FAILED":"RETRY";
    jdbc.update("UPDATE wechat_notice_queue SET status=?,last_error=?,next_at=? WHERE id=?",status,code,LocalDateTime.now().plusSeconds(Math.min(3600,30L*(1<<attempts))),id);
   }
  }
  return true;
 }
 List<Map<String,Object>> notificationQueue(){
  return jdbc.queryForList("SELECT id,event_type,user_type,user_id,order_id,LEFT(COALESCE(message,''),240) AS message,status,attempts,last_error,created_at FROM wechat_notice_queue ORDER BY created_at DESC LIMIT 300");
 }
 void retryNotification(String id){
  var types=jdbc.queryForList("SELECT event_type FROM wechat_notice_queue WHERE id=? AND status IN ('FAILED','RETRY','DELIVERY_UNKNOWN')",String.class,id);
  if(types.isEmpty())return;
  String event=types.get(0);
  // A refund with an ambiguous provider result has no safe resend operation.
  // Recheck status in the UPDATE as the worker may claim the row after the SELECT.
  String retryable=RefundChannelPolicy.refund(event)?"('FAILED','RETRY')":"('FAILED','RETRY','DELIVERY_UNKNOWN')";
  jdbc.update("UPDATE wechat_notice_queue SET status='PENDING',attempts=0,next_at=CURRENT_TIMESTAMP,last_error=NULL WHERE id=? AND event_type=? AND status IN "+retryable,id,event);
 }
 int retryFailedNotifications(){
  return jdbc.update("UPDATE wechat_notice_queue SET status='PENDING',attempts=0,next_at=CURRENT_TIMESTAMP,last_error=NULL WHERE status IN ('FAILED','RETRY')");
 }
}
