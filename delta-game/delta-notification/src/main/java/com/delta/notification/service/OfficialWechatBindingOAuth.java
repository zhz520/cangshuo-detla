package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import com.delta.platform.PlatformService;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import static com.delta.notification.service.OfficialWechatService.encode;

/** OAuth state and membership proof. The facade keeps authorization and transactional ownership of local bindings. */
@RequiredArgsConstructor
final class OfficialWechatBindingOAuth {
 private final SysConfigService configs;
 private final PlatformService platform;
 private final WechatOpenPlatformClient openPlatform;
 private final StringRedisTemplate redis;
 private final HttpClient http;
 private final Function<String,String> namespaced;

 String start(String type, Long id, String requestDomain, WechatNotificationSender.Selection sender,
              Supplier<String> staffOrigin, Supplier<String> customerOrigin) {
  boolean staff="ADMIN".equals(type)||"CS".equals(type);
  String redirectKey=staff?"wechat.official.staff_redirect_url":"wechat.official.redirect_url";
  String appId=sender.appId();
  String redirect=configs.getConfigValue(redirectKey,"");URI uri;
  if((sender.managed() || "DIRECT".equals(sender.status())) && (redirect==null || redirect.isBlank())){
   // Same-origin deployments and unified DIRECT accounts derive from allowed domains or configured web origins.
   String host=Objects.toString(requestDomain,"").toLowerCase(Locale.ROOT);
   var overview=platform.overview();
   var allowed=overview==null?List.<String>of():overview.allowedDomains();
   String suffix=staff?"/h5/wechat-binding":"/";
   if(host.matches("[a-z0-9.-]{1,253}") && allowed.stream().anyMatch(host::equalsIgnoreCase))
    redirect="https://"+host+suffix;
   else {
    String fallback=staff?staffOrigin.get():customerOrigin.get();
    if(fallback!=null) redirect=fallback+suffix;
   }
  }
  redirect=Objects.toString(redirect,"");
  if(staff)redirect=redirect.replace("/mobile/wechat-binding","/h5/wechat-binding");
  try{uri=URI.create(redirect);if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getFragment()!=null||uri.getQuery()!=null)throw new IllegalArgumentException();}catch(Exception e){throw new BusinessException(400,staff?"请先配置管理员与客服的公众号绑定回调页":"请先配置客户与打手的公众号绑定回调页");}
  if(appId.isBlank())throw new BusinessException(400,"请先配置公众号AppID");
  String state=null, component="";
  if(sender.managed()){
   var binding=openPlatform.bindingComponent(appId,redirect);
   redirect=binding.redirectUri();
   state=binding.relayState();
   component="&component_appid="+encode(binding.componentAppId());
  }
  // H5 saves the authorize URL's state; the callback and the tenant claim must use that same value.
  if(state==null)state=UUID.randomUUID().toString().replace("-","");
  redis.opsForValue().set(namespaced.apply("wechat:binding:"+state),JSON.toJSONString(Map.of(
    "type",type,"id",id,"appId",appId,"accountId",sender.accountId(),"sender",sender.status())),Duration.ofMinutes(5));
  return "https://open.weixin.qq.com/connect/oauth2/authorize?appid="+encode(appId)+"&redirect_uri="+encode(redirect)+"&response_type=code&scope=snsapi_base"+component+"&state="+state+"#wechat_redirect";
 }

 JSONObject consumeClaim(String type,Long id,String state,String code) {
  if(state==null||!state.matches("[a-f0-9]{32}")||code==null||!code.matches("[!-~]{1,256}"))throw new BusinessException(400,"绑定凭据无效");
  String value=redis.opsForValue().getAndDelete(namespaced.apply("wechat:binding:"+state));if(value==null)throw new BusinessException(400,"绑定凭据已过期，请重新操作");
  JSONObject claim=JSON.parseObject(value);if(!type.equals(claim.getString("type"))||id.longValue()!=claim.getLongValue("id"))throw new BusinessException(403,"绑定身份不匹配");
  return claim;
 }

 String verifiedFollower(WechatNotificationSender.Selection sender,String code,WechatAccountService accounts) throws Exception {
   String openid=openPlatform.bindingOpenid(sender.appId(),code);
   var follower=accounts.apiGet(sender.accountId(),"/cgi-bin/user/info?openid="+encode(openid)+"&lang=zh_CN");
   if(follower==null || follower.getIntValue("errcode")!=0 || !follower.containsKey("subscribe"))
    throw new BusinessException(502,"暂时无法核验关注状态，请稍后重新绑定");
   if(follower.getIntValue("subscribe")!=1 || !openid.equals(follower.getString("openid")))
    throw new BusinessException(409,"请先关注当前通知公众号，再重新绑定");
   return openid;
 }
 String exchangeDirectCode(String appId,String secret,String code)throws Exception{
  if(appId.isBlank()||secret.isBlank())throw new BusinessException(503,"公众号登录尚未配置");
  String url="https://api.weixin.qq.com/sns/oauth2/access_token?appid="+encode(appId)+"&secret="+encode(secret)+"&code="+encode(code)+"&grant_type=authorization_code";
  var response=http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),HttpResponse.BodyHandlers.ofString());
  JSONObject result=JSON.parseObject(response.body());String openid=result.getString("openid");
  if(response.statusCode()!=200||openid==null||!openid.matches("[A-Za-z0-9_-]{10,128}"))throw new BusinessException(400,"微信授权未完成，请重新操作");
  return openid;
 }
}
