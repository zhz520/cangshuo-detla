package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import com.delta.system.service.SysConfigService;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.RequiredArgsConstructor;
import java.util.*;
import java.util.function.Supplier;

/** Operator-facing notification settings and recipient directory; does not send or grant permissions. */
@RequiredArgsConstructor
final class OfficialWechatDirectory {
 private final JdbcTemplate jdbc;
 private final SysConfigService configs;
 private final WechatNotificationSender senders;
 Map<String,Object> customCopySettings(){
  Map<String,String> copy=new LinkedHashMap<>();
  try{
   JSONObject parsed=JSON.parseObject(configs.getConfigValue("wechat.notice.custom_copy","{}"));
   if(parsed!=null)parsed.forEach((k,v)->{if(v!=null&&!String.valueOf(v).isBlank())copy.put(k,String.valueOf(v));});
  }catch(Exception ignored){}
  Map<String,Object> result=new LinkedHashMap<>();
  result.put("customCopy",copy);
  result.put("siteName",configs.getConfigValue("site_name",""));
  result.put("placeholders",NotificationCenterService.CUSTOM_COPY_PLACEHOLDERS);
  return result;
 }
 Map<String,Object> saveCustomCopySettings(Map<String,Object> body){
  Map<String,String> clean=new LinkedHashMap<>();
  Object rawMap=body!=null && body.get("customCopy") instanceof Map<?,?> m ? m : body;
  if(rawMap instanceof Map<?,?> map){
   for(var entry:map.entrySet()){
    String key=Objects.toString(entry.getKey(),"").trim();
    if(!key.matches("(USER|PLAYER|ADMIN|CS):(new_order|order_status|refund_status|complaint_status|staff_review|staff_approved)")) continue;
    String value=Objects.toString(entry.getValue(),"").replaceAll("[\\r\\n\\t]+"," ").trim();
    if(value.isEmpty()) continue;
    if(value.length()>200) throw new BusinessException(400,"自定义通知文案长度不能超过 200 字");
    clean.put(key,value);
   }
  }
  String jsonValue=JSON.toJSONString(clean);
  int updated=jdbc.update("UPDATE sys_config SET config_value=?,updated_at=CURRENT_TIMESTAMP WHERE config_key='wechat.notice.custom_copy'",jsonValue);
  if(updated==0){
   jdbc.update("INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark) VALUES('wechat.notice.custom_copy','公众号自定义通知文案',?,'json','公众号通知','按角色和场景定制公众号与短信通知摘要')",jsonValue);
  }
  configs.evictCache("wechat.notice.custom_copy");
  return customCopySettings();
 }
 Map<String,Object> recipients(Supplier<String> customerOrigin, Supplier<String> staffOrigin){
  var sender=senders.current();
  List<Map<String,Object>> items;
  if(sender.managed() && !sender.appId().isBlank()){
   items=jdbc.queryForList("""
     SELECT r.user_type AS userType,r.user_id AS userId,
            COALESCE(u.nickname,p.nickname,NULLIF(a.nickname,''),a.username,CONCAT(r.user_type,' #',r.user_id)) AS displayName
     FROM wechat_notice_recipient r
     LEFT JOIN `user` u ON r.user_type IN ('USER','GUEST') AND u.id=r.user_id
     LEFT JOIN player p ON r.user_type='PLAYER' AND p.id=r.user_id
     LEFT JOIN admin a ON r.user_type IN ('ADMIN','CS') AND a.id=r.user_id
     WHERE r.app_id=?
     ORDER BY r.user_type,r.user_id LIMIT 500
     """,sender.appId());
  }else if(sender.ready()){
   items=jdbc.queryForList("""
     SELECT b.user_type AS userType,b.user_id AS userId,
            COALESCE(u.nickname,p.nickname,NULLIF(a.nickname,''),a.username,CONCAT(b.user_type,' #',b.user_id)) AS displayName
     FROM wechat_official_binding b
     LEFT JOIN `user` u ON b.user_type IN ('USER','GUEST') AND u.id=b.user_id
     LEFT JOIN player p ON b.user_type='PLAYER' AND p.id=b.user_id
     LEFT JOIN admin a ON b.user_type IN ('ADMIN','CS') AND a.id=b.user_id
     ORDER BY b.user_type,b.user_id LIMIT 500
     """);
  }else items=List.of();
  Map<String,Integer> byRole=new LinkedHashMap<>();
  for(var item:items){
   String role=Objects.toString(item.get("userType"),"USER");
   byRole.merge(role,1,Integer::sum);
  }
  Map<String,Object> result=new LinkedHashMap<>();
  result.put("total",items.size());
  result.put("byRole",byRole);
  result.put("senderStatus",sender.status());
  result.put("appId",sender.appId());
  result.put("customerOrigin",Objects.toString(customerOrigin.get(),""));
  result.put("staffOrigin",Objects.toString(staffOrigin.get(),""));
  result.put("items",items);
  return result;
 }
}
