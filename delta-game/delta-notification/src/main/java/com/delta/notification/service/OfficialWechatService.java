package com.delta.notification.service;


import org.springframework.beans.factory.annotation.Autowired;
import com.delta.common.tenant.TenantKeyEncoder;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;

import com.alibaba.fastjson2.*;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.platform.PlatformService;
import com.delta.system.service.SysConfigService;
import com.delta.notification.service.OfficialWechatQueue.DeliveryError;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.event.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
public class OfficialWechatService {
 private final JdbcTemplate jdbc;
 private final WechatNotificationSender senders;
 private final OfficialWechatBindingOAuth bindingOAuth;
 private final SysConfigService configs;
 private final NotificationTemplateDataService templateData;
 private final StaffPermissions permissions;
 private final PlatformService platform;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 private com.delta.common.sms.service.SmsGatewayClient smsGateway;
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 private WechatAccountService accounts;
 private final org.springframework.data.redis.core.StringRedisTemplate redis;
 @Autowired(required = false) private TenantKeyEncoder tenantKeys;
 @Autowired(required = false) private TenantProperties tenantProperties;
 private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
 private final ConcurrentHashMap<String,AccessToken> accessTokens=new ConcurrentHashMap<>();
 private final OfficialWechatQueue queue;
 private final OfficialWechatDirectory directory;
 private final OfficialWechatMessageRenderer renderer;

 public OfficialWechatService(JdbcTemplate jdbc, WechatNotificationSender senders, WechatOpenPlatformClient openPlatform,
                              SysConfigService configs, NotificationTemplateDataService templateData, StaffPermissions permissions,
                              PlatformService platform, org.springframework.data.redis.core.StringRedisTemplate redis) {
  this.jdbc=jdbc; this.senders=senders; this.configs=configs;
  this.templateData=templateData; this.permissions=permissions; this.platform=platform; this.redis=redis;
  this.queue=new OfficialWechatQueue(jdbc,senders);
  this.bindingOAuth=new OfficialWechatBindingOAuth(configs,openPlatform,redis,http,this::namespaced);
  this.renderer=new OfficialWechatMessageRenderer(configs);
  this.directory=new OfficialWechatDirectory(jdbc,configs,senders);
 }

 public static final String FEATURE_ID="official_wechat_notifications";
 private static final DefaultRedisScript<Long> RELEASE_BINDING_LOCK=new DefaultRedisScript<>(
   "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",Long.class);
 public void enqueue(String event,String type,Long user,Long order,String message,String dedupeKey){
  if ("PLAYER_APPROVED".equals(event)) return; // A historic or generic event does not carry an approval snapshot.
  queue.enqueue(event,type,user,order,message,dedupeKey,null);
 }
 public void enqueueApproval(String type,Long user,String message,String dedupeKey,com.delta.common.event.BusinessEvent.Approval approval){
  if(approval==null || approval.operator()==null || approval.operator().isBlank() || approval.approvedAt()==null
          || !WechatAccountService.approvalRole(type)) return;
  queue.enqueue("PLAYER_APPROVED",type,user,null,message,dedupeKey,approval);
 }
 synchronized boolean deliver(){
  return queue.deliver(() -> platform.featureEnabled(FEATURE_ID), this::enabled, this::send);
 }
 private List<String> recipient(WechatNotificationSender.Selection sender,Object type,Object id){
  if(!sender.ready())return List.of();
  if(sender.managed())return jdbc.queryForList("SELECT openid FROM wechat_notice_recipient WHERE app_id=? AND user_type=? AND user_id=?",String.class,sender.appId(),type,id);
  return jdbc.queryForList("SELECT openid FROM wechat_official_binding WHERE user_type=? AND user_id=?",String.class,type,id);
 }
 private boolean enabled(WechatNotificationSender.Selection sender){
  String setting=configs.getConfigValue("wechat.official.enabled","auto");
  // Managed and Direct accounts in wechat_mp_account carry explicit enabled state and must not be blocked by legacy sys_config toggles.
  return sender.ready() && (sender.managed() || "DIRECT".equals(sender.status()) || "true".equals(setting));
 }
 private void send(Map<String,Object> row,WechatNotificationSender.Selection sender)throws Exception{
  var bindings=recipient(sender,row.get("user_type"),row.get("user_id"));
  if(bindings.isEmpty())throw new DeliveryError("RECIPIENT_NOT_BOUND");
  String event=(String)row.get("event_type"), group=wechatGroupForEvent(event);
  if(WechatAccountService.APPROVAL_SCENARIO.equals(group) &&
          (!WechatAccountService.approvalRole((String)row.get("user_type")) || !NotificationTemplateDataService.hasApprovalSnapshot(row)))
   throw new DeliveryError("APPROVAL_SNAPSHOT_MISSING");
  JSONObject template=sender.accountId().isEmpty()?templateFor((String)row.get("user_type"),event,group):
    accounts.templateFor(sender.accountId(),(String)row.get("user_type"),group);
  if(template==null)throw new DeliveryError("TEMPLATE_NOT_CONFIGURED");
  String templateId=template.getString("templateId");var fields=template.getJSONObject("fields");if(templateId==null||templateId.isBlank()||fields==null||fields.isEmpty())throw new DeliveryError("TEMPLATE_NOT_CONFIGURED");
  if(!approvalMappingValid(group,fields)) throw new DeliveryError("APPROVAL_TEMPLATE_MISMATCH");
  Map<String,String> values=templateData.resolve(row);
  Map<String,Object> data=new LinkedHashMap<>();for(String field:fields.keySet()){if(!field.matches("[A-Za-z_]+[0-9]*"))throw new DeliveryError("TEMPLATE_CONFIG_INVALID");String source=fields.getString(field),value=values.get(source);if(value==null)throw new DeliveryError("TEMPLATE_CONFIG_INVALID");data.put(field,Map.of("value",OfficialWechatMessageRenderer.templateFieldValue(field,source,value)));}
  String targetUrl=resolveTargetUrl(row,template.getString("url"),values);
  Map<String,Object> payload=OfficialWechatMessageRenderer.messagePayload(bindings.get(0),templateId,data,targetUrl,template.getJSONObject("miniprogram"),"cangshuo-"+row.get("id"));
  String token;
  try{token=sender.accountId().isEmpty()?legacyToken(sender.appId()):accounts.notificationToken(sender);}
  catch(Exception error){throw new DeliveryError("WECHAT_TOKEN_UNAVAILABLE");} // no send attempted
  var result=post("https://api.weixin.qq.com/cgi-bin/message/template/send?access_token="+encode(token),payload);
  if(result==null || !result.containsKey("errcode"))throw new DeliveryError("WECHAT_HTTP_ERROR");
  if(result.getIntValue("errcode")!=0){
   int code=result.getIntValue("errcode");
   if(Set.of(40001,40014,42001).contains(code))accessTokens.remove(scope()+":"+sender.appId());
   if(code==43004 && sender.managed()){
    jdbc.update("DELETE FROM wechat_notice_recipient WHERE app_id=? AND user_type=? AND user_id=? AND openid=?",
      sender.appId(),row.get("user_type"),row.get("user_id"),bindings.get(0));
    throw new DeliveryError("RECIPIENT_NOT_SUBSCRIBED");
   }
   throw new DeliveryError("WECHAT_"+code);
  }
 }
 private synchronized String legacyToken(String appId)throws Exception{
  String key=scope()+":"+appId;
  AccessToken cached=accessTokens.get(key);if(cached!=null&&System.currentTimeMillis()<cached.until())return cached.value();
  var result=post("https://api.weixin.qq.com/cgi-bin/stable_token",Map.of("grant_type","client_credential","appid",appId,"secret",configs.getConfigValue("wechat.official.app_secret","")));
  String value=result.getString("access_token");if(value==null||value.isBlank())throw new DeliveryError("WECHAT_TOKEN_UNAVAILABLE");
  accessTokens.put(key,new AccessToken(value,System.currentTimeMillis()+Math.max(60,result.getIntValue("expires_in")-120)*1000L));return value;
 }
 public Map<String,Object> binding(String rawType,Long id){
  String type=canonicalUserType(rawType);
  var sender=senders.current();
  boolean licensed=platform.featureEnabled(FEATURE_ID),enabled=licensed&&enabled(sender);
  boolean bound=!recipient(sender,type,id).isEmpty();
  List<String> missingTemplates, readyScenarios;
  String role = "GUEST".equals(type) ? "USER" : type;
  if(sender.ready() && !sender.accountId().isEmpty()){
   var status=accounts.scenarioAvailability(sender.accountId(),type);
   missingTemplates=status.entrySet().stream().filter(e->!e.getValue()).map(Map.Entry::getKey).toList();
   readyScenarios=status.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
  }else{
   var applicable = WechatAccountService.scenariosFor(role,false);
   // Legacy accounts have no signed short-ID requirement. Surface a manually configured review,
   // but do not report unconfigured optional review as a missing or ready notification.
   if(!sender.ready() || missingTemplateGroups(type,List.of("staff_review")).contains("staff_review"))
    applicable=applicable.stream().filter(s->!"staff_review".equals(s)).toList();
   missingTemplates=sender.ready()?missingTemplateGroups(type,applicable):applicable;
   readyScenarios=applicable.stream().filter(s->!missingTemplates.contains(s)).toList();
  }
  String accountName=sender.candidates().stream().filter(c->c.id().equals(sender.accountId())).map(WechatNotificationSender.Candidate::name).findFirst().orElse("");
  Map<String,Object> result=new LinkedHashMap<>();
  result.put("licensed",licensed);result.put("enabled",enabled);result.put("bound",bound);result.put("role",type);
  result.put("templateReady",missingTemplates.isEmpty());result.put("missingTemplateGroups",missingTemplates);
  result.put("accountName",accountName);result.put("appId",sender.appId());result.put("senderStatus",sender.status());
  result.put("readyScenarios",readyScenarios);
  return result;
 }
 public List<Map<String,Object>> notificationQueue(){ return queue.notificationQueue(); }
 public void retryNotification(String id){ queue.retryNotification(id); }
 public int retryFailedNotifications(){ return queue.retryFailedNotifications(); }

 public Map<String,Object> customCopySettings(){ return directory.customCopySettings(); }
 public Map<String,Object> saveCustomCopySettings(Map<String,Object> body){ return directory.saveCustomCopySettings(body); }
 public Map<String,Object> recipients(){ return directory.recipients(renderer::customerOrigin,renderer::staffOrigin); }
 public List<Map<String,Object>> smsQueue(){
  return jdbc.queryForList("SELECT id,event_type,event_group,user_type,user_id,order_id,CONCAT(LEFT(phone,3),'****',RIGHT(phone,4)) AS phone,status,attempts,last_error,created_at,sent_at FROM sms_notice_queue ORDER BY created_at DESC LIMIT 300");
 }
 public void retrySms(String id){
  if(smsGateway==null||!smsGateway.enabled())throw new BusinessException(403,"授权中心短信服务未启用");
  jdbc.update("UPDATE sms_notice_queue SET status='PENDING',attempts=0,delivery_key=UUID(),next_at=CURRENT_TIMESTAMP,last_error=NULL WHERE id=? AND status IN ('FAILED','RETRY')",id);
 }
 public String startBinding(String rawType,Long id,String requestDomain){
  String type=canonicalUserType(rawType);
  platform.requireFeature(FEATURE_ID,requestDomain);
  var sender=senders.current();
  if(!enabled(sender))throw new BusinessException(503,"尚未启用或选择通知发送公众号");
  return bindingOAuth.start(type,id,requestDomain,sender);
 }
 @Transactional(rollbackFor=Exception.class)
 public void finishBinding(String rawType,Long id,String code,String state,String requestDomain)throws Exception{
  String type=canonicalUserType(rawType);
  platform.requireFeature(FEATURE_ID,requestDomain);
  JSONObject claim=bindingOAuth.consumeClaim(type,id,state,code);
  var sender=senders.current();
  if(!enabled(sender)||!sender.appId().equals(claim.getString("appId"))||!sender.accountId().equals(claim.getString("accountId"))
      ||!sender.status().equals(claim.getString("sender")))throw new BusinessException(409,"通知发送公众号已变更，请重新绑定");
  if(sender.managed()){
   String openid=bindingOAuth.verifiedFollower(sender,code,accounts);
   saveVerifiedRecipient(sender.appId(),type,id,openid);
   wakeUnbound(type,id);
   return;
  }
  String openid=bindingOAuth.exchangeDirectCode(sender.appId(),"DIRECT".equals(sender.status())?accounts.directNotificationSecret(sender):
    configs.getConfigValue("wechat.official.app_secret","").trim(),code);
  String lockKey="wechat:binding:openid:"+openid,lockValue=UUID.randomUUID().toString();
  Boolean acquired=redis.opsForValue().setIfAbsent(namespaced(lockKey),lockValue,Duration.ofSeconds(15));
  if(!Boolean.TRUE.equals(acquired))throw new BusinessException(409,"该微信正在绑定其他账号，请稍后刷新重试");
  boolean synchronizationActive=TransactionSynchronizationManager.isSynchronizationActive();
  if(synchronizationActive)TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
   @Override public void afterCompletion(int status){releaseBindingLock(lockKey,lockValue);}
  });
  try{
   // Login, transfer and detach lock a USER before changing the shared binding row.
   if ("USER".equals(type)) {
    if (jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted=0 AND status=1 FOR UPDATE", Long.class, id).isEmpty())
     throw new BusinessException(403,"账号暂不可用，请联系客服");
    var current = jdbc.queryForList("SELECT openid FROM wechat_official_binding WHERE user_type='USER' AND user_id=? FOR UPDATE", String.class, id);
    if (!current.isEmpty() && !current.get(0).equals(openid))
     throw new BusinessException(409,"当前账号已绑定其他微信，请在账号安全中管理绑定");
   }
   saveBinding(type,id,openid);
  }finally{
   if(!synchronizationActive)releaseBindingLock(lockKey,lockValue);
  }
  wakeUnbound(type,id);
 }
 private void wakeUnbound(String type,Long id){
  jdbc.update("UPDATE wechat_notice_queue SET status='PENDING',attempts=0,next_at=CURRENT_TIMESTAMP WHERE user_type=? AND user_id=? AND status IN ('RETRY','FAILED') AND last_error IN ('RECIPIENT_NOT_BOUND','RECIPIENT_NOT_SUBSCRIBED') AND created_at>?",type,id,LocalDateTime.now().minusDays(1));
 }
 private void saveVerifiedRecipient(String appId,String type,Long id,String openid){
  // Transactional delete + insert: a conflicting OpenID rolls back instead of stealing another recipient's binding.
  jdbc.update("DELETE FROM wechat_notice_recipient WHERE app_id=? AND user_type=? AND user_id=?",appId,type,id);
  try{
   jdbc.update("INSERT INTO wechat_notice_recipient(app_id,user_type,user_id,openid) VALUES(?,?,?,?)",appId,type,id,openid);
  }catch(DuplicateKeyException error){throw new BusinessException(409,"该微信或当前账号已绑定，请刷新后重试");}
 }
 @Transactional(rollbackFor=Exception.class)
 public void removeNotificationBinding(String rawType,Long id){
  String type=canonicalUserType(rawType);
  var sender=senders.current();
  if(!sender.ready())throw new BusinessException(409,"请先选择通知发送公众号");
  if(sender.managed())jdbc.update("DELETE FROM wechat_notice_recipient WHERE app_id=? AND user_type=? AND user_id=?",sender.appId(),type,id);
  else removeBinding(type,id);
 }
 public String exchangeOpenid(String code)throws Exception{
  if(accounts!=null&&accounts.hasDefaultAccount()){String managed=accounts.exchangeOpenid(code);if(managed!=null)return managed;}
  String appId=configs.getConfigValue("wechat.official.app_id","").trim();
  String secret=configs.getConfigValue("wechat.official.app_secret","").trim();
  return bindingOAuth.exchangeDirectCode(appId,secret,code);
 }
 void saveBinding(String rawType,Long id,String openid){
  String type=canonicalUserType(rawType);
  Long used=jdbc.queryForObject("SELECT COUNT(*) FROM wechat_official_binding WHERE openid=? AND (user_type<>? OR user_id<>?)",Long.class,openid,type,id);
  if(used!=null&&used>0)throw new BusinessException(409,"该微信已绑定其他账号，请先在原账号解除绑定");
  jdbc.update("DELETE FROM wechat_official_binding WHERE user_type=? AND user_id=?",type,id);
  try{
   jdbc.update("INSERT INTO wechat_official_binding(user_type,user_id,openid) VALUES (?,?,?)",type,id,openid);
  }catch(DuplicateKeyException error){
   throw new BusinessException(409,"该微信或当前账号刚完成其他绑定，请刷新后重试");
  }
 }
 @Transactional(rollbackFor=Exception.class)
 public void removeBinding(String rawType,Long id){
  String type=canonicalUserType(rawType);
  if ("USER".equals(type)) {
   var phones=jdbc.query("SELECT phone FROM `user` WHERE id=? AND deleted=0 FOR UPDATE",
       (rs,n)->rs.getString("phone"),id);
   if (phones.isEmpty() || phones.get(0)==null || !phones.get(0).matches("1[0-9]{10}"))
    throw new BusinessException(409,"请先绑定手机号，再解绑微信");
   var policy = new com.delta.user.service.WebLoginPolicy(configs);
   if (policy.wechatEnabled() && (!policy.phoneEnabled() || !smsConfigured()))
    throw new BusinessException(409,"手机验证码登录暂不可用，请先联系平台开启，再解绑微信");
  }
  jdbc.update("DELETE FROM wechat_official_binding WHERE user_type=? AND user_id=?",type,id);
 }
 private boolean smsConfigured() {
  return smsGateway!=null && smsGateway.enabled() && "true".equalsIgnoreCase(configs.getConfigValue("sms.aliyun.otp_enabled","false"));
 }
 private void releaseBindingLock(String key,String value){
  try{redis.execute(RELEASE_BINDING_LOCK,List.of(namespaced(key)),value);}catch(Exception error){log.warn("释放公众号绑定锁失败",error);}
 }
 private List<String> missingTemplateGroups(String type,List<String> applicable){
  String role=templateRole(type);if(role==null)return applicable;

  JSONObject templates;
  try{templates=JSON.parseObject(configs.getConfigValue("wechat.official.templates."+role,"{}"));}catch(Exception error){return applicable;}
  List<String> missing=new ArrayList<>();
  for(String group:applicable){
   Object node=templates==null?null:templates.get(group);
   if(!(node instanceof JSONObject template)||!validTemplate(template))missing.add(group);
  }
  return missing;
 }
 private static boolean validTemplate(JSONObject template){
  return template!=null&&Objects.toString(template.getString("templateId"),"").isBlank()==false
    &&template.getJSONObject("fields")!=null&&!template.getJSONObject("fields").isEmpty();
 }
 static String canonicalUserType(String value){
  String type=Objects.toString(value,"").trim().toUpperCase(Locale.ROOT);
  if("BOTH".equals(type))return "ADMIN";
  if(Set.of("USER","GUEST","PLAYER","ADMIN","CS").contains(type))return type;
  throw new BusinessException(400,"当前账号身份不支持公众号通知绑定");
 }
 private static String templateRole(String value){
  return switch(canonicalUserType(value)){case "USER","GUEST"->"user";case "PLAYER"->"player";case "ADMIN"->"admin";case "CS"->"cs";default->null;};
 }
 JSONObject post(String url,Object body)throws Exception{var response=http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(body))).build(),HttpResponse.BodyHandlers.ofString());if(response.statusCode()!=200||response.body().length()>100000)throw new DeliveryError("WECHAT_HTTP_ERROR");return JSON.parseObject(response.body());}
 JSONObject templateFor(String userType,String group){return templateFor(userType,null,group);}
 JSONObject templateFor(String userType,String event,String group){

  String role=switch(Objects.toString(userType,"").toUpperCase(java.util.Locale.ROOT)){case "USER","GUEST"->"user";case "PLAYER"->"player";case "ADMIN","BOTH"->"admin";case "CS"->"cs";default->null;};
  if(role!=null){
   try{
    JSONObject roleTemplates=JSON.parseObject(configs.getConfigValue("wechat.official.templates."+role,"{}"));
    Object node=roleTemplates.get(group);
    if(node instanceof JSONObject template&&!template.isEmpty()){
     if(template.getString("templateId")==null||template.getString("templateId").isBlank()||template.getJSONObject("fields")==null||template.getJSONObject("fields").isEmpty())throw new DeliveryError("TEMPLATE_CONFIG_INVALID");
     return template;
    }
   }catch(DeliveryError error){throw error;}catch(Exception error){throw new DeliveryError("TEMPLATE_CONFIG_INVALID");}
  }
  String legacyGroup=legacyGroupFor(event,group);
  try{return JSON.parseObject(configs.getConfigValue("wechat.official.template."+legacyGroup,"{}"));}
  catch(Exception error){throw new DeliveryError("TEMPLATE_CONFIG_INVALID");}
 }
 static String groupForEvent(String event){return switch(event){
  case "NEW_ORDER","ORDER_PAID"->"new_order";
  case "ORDER_ASSIGNED","ORDER_ACCEPTED","ORDER_STARTED","ORDER_COMPLETED","ORDER_CONFIRMED","ORDER_CANCELLED","ORDER_REFUNDED"->"order_status";
  case "REFUND_REQUESTED","REFUND_CS_REVIEWING","REFUND_CS_REVIEWED","REFUND_ADMIN_APPROVED","REFUND_ADMIN_REJECTED","REFUND_PROCESSING","REFUND_SUCCEEDED","REFUND_FAILED","WITHDRAW_APPLY","WITHDRAW_COMPLETED","WITHDRAW_REJECTED"->"refund_status";
  case "NEW_COMPLAINT","COMPLAINT_APPEALED","COMPLAINT_REFUND_PENDING","COMPLAINT_RESOLVED"->"complaint_status";
  case "PLAYER_APPLICATION_SUBMITTED","PLAYER_APPROVED","PLAYER_REJECTED","MATERIAL_SUBMITTED","MATERIAL_REVIEWED","PLAYER_FROZEN","PLAYER_UNFROZEN"->"staff_review";
  default->"order_status";
 };}
 static String wechatGroupForEvent(String event){
  return "PLAYER_APPROVED".equals(event) ? WechatAccountService.APPROVAL_SCENARIO : groupForEvent(event);
 }
 static boolean approvalMappingValid(String group,JSONObject fields){
  var sources=new HashSet<>(fields.values());
  if(WechatAccountService.APPROVAL_SCENARIO.equals(group))
   return fields.size()==2 && sources.equals(Set.of("approvalOperator","approvalTime"));
  return !sources.contains("approvalOperator") && !sources.contains("approvalTime");
 }
 private static String legacyGroupFor(String event,String group){
  if(event==null)return group;
  return switch(event){
   case "ORDER_COMPLETED","ORDER_CONFIRMED"->"order_completed";
   case "PLAYER_APPROVED"->WechatAccountService.APPROVAL_SCENARIO;
   case "MATERIAL_SUBMITTED","MATERIAL_REVIEWED","PLAYER_FROZEN","PLAYER_APPLICATION_SUBMITTED","PLAYER_REJECTED","PLAYER_UNFROZEN"->"material_reviewed";
   case "REFUND_REQUESTED","REFUND_CS_REVIEWING","REFUND_CS_REVIEWED","REFUND_ADMIN_APPROVED","REFUND_ADMIN_REJECTED","REFUND_PROCESSING","REFUND_SUCCEEDED","REFUND_FAILED","ORDER_REFUNDED","WITHDRAW_APPLY","WITHDRAW_COMPLETED","WITHDRAW_REJECTED"->"withdraw_reviewed";
   default->"order_accepted";
  };
 }
 private static String statusText(String event){return SmsNoticeService.statusText(event);}
 String resolveTargetUrl(Map<String,Object> row,String url,Map<String,String> values){
  return renderer.resolveTargetUrl(row,url,values);
 }
 private String namespaced(String key){return tenantKeys==null?key:tenantKeys.key(key);}
 private String scope(){if(tenantProperties==null||!tenantProperties.isEnabled())return "default";return TenantContext.requireId();}
 private record AccessToken(String value,long until){}
 static String encode(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
}
