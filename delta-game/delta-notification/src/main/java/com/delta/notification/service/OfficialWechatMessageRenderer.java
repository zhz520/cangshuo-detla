package com.delta.notification.service;

import java.net.URI;
import java.util.*;
import com.alibaba.fastjson2.JSONObject;
import com.delta.notification.service.OfficialWechatQueue.DeliveryError;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;

/** Renders channel fields and safe role-specific destinations; never queries bindings or sends messages. */
@RequiredArgsConstructor
final class OfficialWechatMessageRenderer {
 private final SysConfigService configs;
 static int maxFieldLength(String field){if(field.startsWith("thing"))return 20;if(field.startsWith("character_string"))return 32;if(field.startsWith("time"))return 64;if(field.startsWith("amount"))return 20;if(field.startsWith("phone_number"))return 17;if(field.startsWith("car_number"))return 8;if(field.startsWith("const"))return 20;if(field.startsWith("phrase"))return 5;return 200;}
 static String fieldValue(String field,String value){String clean=Objects.toString(value,"").replaceAll("[\\r\\n\\t]+"," ").trim();int max=maxFieldLength(field),length=clean.codePointCount(0,clean.length());return length<=max?clean:clean.substring(0,clean.offsetByCodePoints(0,max));}
 static String templateFieldValue(String field,String source,String value){String clean=fieldValue(field,value);return field.startsWith("amount")&&NotificationTemplateDataService.moneySource(source)?amountText(clean):clean;}
 static String amountText(Object value){String text=value==null?"0.00":String.valueOf(value).trim();return text.matches("^[¥￥$€£].*")?text:"￥"+text;}
 static Map<String,Object> messagePayload(String openid,String templateId,Map<String,Object> data,String rawUrl,JSONObject mini,String clientMessageId){
  if(openid==null||openid.isBlank()||templateId==null||templateId.isBlank()||data==null||data.isEmpty()||clientMessageId==null||clientMessageId.length()>128)throw new DeliveryError("TEMPLATE_CONFIG_INVALID");
  Map<String,Object> payload=new LinkedHashMap<>();payload.put("touser",openid);payload.put("template_id",templateId);payload.put("data",data);payload.put("client_msg_id",clientMessageId);
  String templateUrl=templateUrl(rawUrl);if(templateUrl!=null)payload.put("url",templateUrl);
  if(mini!=null&&(!Objects.toString(mini.getString("appid"),"").isBlank()||!Objects.toString(mini.getString("pagepath"),"").isBlank())){
   String appid=Objects.toString(mini.getString("appid"),"").trim(),pagepath=Objects.toString(mini.getString("pagepath"),"").trim();
   if(!appid.matches("[A-Za-z0-9_-]{2,64}")||pagepath.isBlank()||pagepath.length()>200)throw new DeliveryError("TEMPLATE_CONFIG_INVALID");
   payload.put("miniprogram",Map.of("appid",appid,"pagepath",pagepath));
  }
  return payload;
 }
 String resolveTargetUrl(Map<String,Object> row,String rawTemplateUrl,Map<String,String> values){
  String orderId=row.get("order_id")==null?"":String.valueOf(row.get("order_id"));
  String orderNo=values==null?"":Objects.toString(values.get("orderNo"),"");
  if(rawTemplateUrl!=null && !rawTemplateUrl.isBlank()){
   return rawTemplateUrl.trim()
     .replace("{orderId}",orderId)
     .replace("{orderNo}",orderNo);
  }
  String userType=Objects.toString(row.get("user_type"),"").toUpperCase(Locale.ROOT);
  String event=Objects.toString(row.get("event_type"),"");
  if("ADMIN".equals(userType) || "CS".equals(userType)){
   String staffOrigin=staffOrigin();
   if(staffOrigin==null) return null;
   String path;
   if(event.startsWith("REFUND_")) path="/h5/refund";
   else if(event.contains("COMPLAINT")) path="/h5/complaint";
   else if(event.startsWith("WITHDRAW_")) path="/h5/withdraw";
   else if(event.startsWith("MATERIAL_")) path="/h5/material-review";
   else if(event.startsWith("PLAYER_")) path="/h5/player";
   else path="/h5/order/list";
   return staffOrigin+path;
  }
  if(!"USER".equals(userType) && !"GUEST".equals(userType) && !"PLAYER".equals(userType)) return null;
  String origin=customerOrigin();
  if(origin==null) return null;
  String path;
  if("PLAYER".equals(userType)){
   if("ORDER_PAID".equals(event)) path="/work/player/hall";
   else if(event.startsWith("WITHDRAW_")) path="/work/player/withdraw/history";
   else if(event.startsWith("PLAYER_") || event.startsWith("MATERIAL_")) path="/work/player";
   else if(!orderId.isBlank()) path="/work/player/orders/"+orderId;
   else path="/work/player/orders";
  }else{
   if(event.contains("COMPLAINT")) path=!orderId.isBlank()?"/orders/"+orderId:"/complaints";
   else if(!orderId.isBlank()) path="/orders/"+orderId;
   else path="/orders";
  }
  return origin+path;
 }
 String customerOrigin(){
  for(String candidate:List.of(
    Objects.toString(configs.getConfigValue("site.customer_web_url",""),""),
    Objects.toString(configs.getConfigValue("wx.pay.official-return-origin",""),""))){
   String normalized=normalizeOrigin(candidate);
   if(normalized!=null) return normalized;
  }
  return null;
 }
 String staffOrigin(){
  return normalizeOrigin(Objects.toString(configs.getConfigValue("site.staff_web_url",""),""));
 }
 private static String normalizeOrigin(String value){
  if(value==null||value.isBlank()) return null;
  try{
   URI uri=URI.create(value.trim());
   String scheme=Objects.toString(uri.getScheme(),"").toLowerCase(Locale.ROOT);
   if(!Set.of("http","https").contains(scheme)||uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null) return null;
   return scheme+"://"+uri.getRawAuthority();
  }catch(Exception ignored){return null;}
 }
 static String templateUrl(String value){
  if(value==null||value.isBlank())return null;
  String clean=value.trim();if(clean.length()>2000)throw new DeliveryError("TEMPLATE_CONFIG_INVALID");
  try{URI uri=URI.create(clean);String scheme=Objects.toString(uri.getScheme(),"").toLowerCase(Locale.ROOT);if(!Set.of("http","https").contains(scheme)||uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null)throw new IllegalArgumentException();return clean;}
  catch(Exception error){throw new DeliveryError("TEMPLATE_CONFIG_INVALID");}
 }
}
