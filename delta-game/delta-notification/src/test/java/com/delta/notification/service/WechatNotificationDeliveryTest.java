package com.delta.notification.service;

import com.delta.system.service.config.InstanceWebUrls;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.platform.PlatformService;
import com.delta.system.service.SysConfigService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;


import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatNotificationDeliveryTest {
    static final String A="wx1111111111111111", B="wx2222222222222222", OPENID="verified-follower-1";
    JdbcTemplate db;
    SysConfigService configs=mock(SysConfigService.class);
    WechatOpenPlatformClient gateway=mock(WechatOpenPlatformClient.class);
    PlatformService platform=mock(PlatformService.class);
    StringRedisTemplate redis=mock(StringRedisTemplate.class);
    WechatNotificationSender senders;
    WechatAccountService accounts;
    OfficialWechatService official;
    List<String> urls=new ArrayList<>();
    List<Map<?,?>> payloads=new ArrayList<>();
    int responseCode;

    @BeforeEach void setup() throws Exception {
        var ds=new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        db=new JdbcTemplate(ds);
        db.execute("CREATE TABLE wechat_mp_account(id VARCHAR PRIMARY KEY,name VARCHAR,app_id VARCHAR,account_mode VARCHAR,enabled INT,is_default INT DEFAULT 0,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,app_secret_encrypted VARCHAR)");
        db.execute("CREATE TABLE wechat_mp_template(account_id VARCHAR,role VARCHAR,scenario VARCHAR,template_id VARCHAR,fields_json VARCHAR,url VARCHAR,miniprogram_json VARCHAR,enabled INT,source VARCHAR DEFAULT 'LOCAL')");
        db.execute("CREATE TABLE wechat_mp_template_catalog(account_id VARCHAR,template_id VARCHAR,content TEXT,title VARCHAR,PRIMARY KEY(account_id,template_id))");
        db.execute("CREATE TABLE wechat_notice_sender(id INT PRIMARY KEY,mode VARCHAR,account_id VARCHAR)");
        db.execute("CREATE TABLE wechat_role_notice_recipient(app_id VARCHAR,user_type VARCHAR,user_id BIGINT,openid VARCHAR,PRIMARY KEY(app_id,user_type,user_id),UNIQUE(app_id,user_type,openid))");
        db.execute("CREATE TABLE wechat_official_binding(user_type VARCHAR,user_id BIGINT,openid VARCHAR)");
        db.execute("CREATE TABLE wechat_notice_queue(id VARCHAR PRIMARY KEY,dedupe_key VARCHAR UNIQUE,event_type VARCHAR,user_type VARCHAR,user_id BIGINT,order_id BIGINT,message VARCHAR,approval_operator VARCHAR,approval_epoch_ms BIGINT,status VARCHAR,attempts INT DEFAULT 0,last_error VARCHAR,next_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        senders=new WechatNotificationSender(db,configs);
        accounts=spy(new WechatAccountService(db,null,platform,gateway));
        var data=mock(NotificationTemplateDataService.class);
        when(data.resolve(anyMap())).thenAnswer(call->{
            Map<String,Object> row=call.getArgument(0);
            return "PLAYER_APPROVED".equals(row.get("event_type"))?new NotificationTemplateDataService(db).resolve(row):Map.of("message","fixture");
        });
        official=new OfficialWechatService(db,senders,gateway,configs,data,mock(StaffPermissions.class),platform,redis){
            @Override JSONObject post(String url,Object body){
                urls.add(url);
                payloads.add((Map<?,?>)body);
                if(url.endsWith("/stable_token"))return JSONObject.of("access_token","legacy-token","expires_in",7200);
                return JSONObject.of("errcode",responseCode);
            }
        };
        ReflectionTestUtils.setField(official,"accounts",accounts);
        when(configs.getConfigValue(anyString(),anyString())).thenAnswer(i->i.getArgument(1));
        when(configs.currentWebUrls()).thenReturn(new InstanceWebUrls(List.of("shop.test","staff.test","h5.kk520yy.com")));
        when(platform.featureEnabled(OfficialWechatService.FEATURE_ID)).thenReturn(true);
        when(gateway.accessToken(A)).thenReturn("token-A");
        when(gateway.accessToken(B)).thenReturn("token-B");
    }
    void account(String id,String app,String mode){
        db.update("INSERT INTO wechat_mp_account(id,name,app_id,account_mode,enabled,app_secret_encrypted) VALUES(?,?,?,?,1,?)",id,id,app,mode,"DIRECT".equals(mode)?"configured":"");
        db.update("INSERT INTO wechat_mp_template_catalog(account_id,template_id,content) VALUES(?,?,?)",id,"tpl-"+id,"内容：{{thing1.DATA}}");
        db.update("INSERT INTO wechat_mp_template(account_id,role,scenario,template_id,fields_json,enabled) VALUES(?,'USER','new_order',?,'{\"thing1\":\"message\"}',1)",id,"tpl-"+id);
    }
    void bind(String app,String openid){db.update("INSERT INTO wechat_role_notice_recipient VALUES(?,'USER',7,?)",app,openid);}
    void enqueue(){official.enqueue("ORDER_PAID","USER",7L,null,"fixture","one");}
    String field(String field){return db.queryForObject("SELECT "+field+" FROM wechat_notice_queue",String.class);}
    void manual(String id){senders.choose(new WechatNotificationSender.Choice("MANUAL",id));}

    @Test void managedBindingCannotFallBackToLegacyCredentialsForTheSameAccount() throws Exception {
        account("a", A, "OPEN_PLATFORM");
        manual("a");
        when(configs.getConfigValue("wechat.official.app_id","")).thenReturn(A);
        when(configs.getConfigValue("wechat.official.app_secret","")).thenReturn("fixture");
        when(configs.getConfigValue("wechat.official.redirect_url","")).thenReturn("https://shop.test/");
        var denied = new BusinessException(403,"未授予网页授权权限");
        when(gateway.bindingComponent(A,"https://shop.test/"))
                .thenThrow(denied).thenReturn(new WechatOpenPlatformClient.BindingComponent(B,"https://shop.test/",null));
        assertThatThrownBy(() -> official.startBinding("USER",7L,"shop.test")).isSameAs(denied);
        verifyNoInteractions(redis);

        @SuppressWarnings("unchecked") ValueOperations<String,String> ops=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        Map<String,String> pending = new HashMap<>();
        doAnswer(i->{pending.put(i.getArgument(0),i.getArgument(1));return null;})
                .when(ops).set(anyString(),anyString(),any(Duration.class));
        when(ops.getAndDelete(anyString())).thenAnswer(i->pending.remove((String)i.getArgument(0)));
        String state=official.startBinding("USER",7L,"shop.test").split("state=")[1].split("#")[0];
        when(gateway.bindingOpenid(A,"code")).thenThrow(denied);
        assertThatThrownBy(() -> official.finishBinding("USER",7L,"code",state,"shop.test")).isSameAs(denied);
        assertThat(pending).isEmpty();
        verify(configs,never()).getConfigValue("wechat.official.app_secret","");
        verify(accounts,never()).apiGet(anyString(),anyString());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM wechat_role_notice_recipient",Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM wechat_official_binding",Integer.class)).isZero();
    }

    @Test void independentLegacyBindingStillRequiresItsOwnConfigurationAndNeverCallsTheComponent() {
        when(configs.getConfigValue("wechat.official.enabled","auto")).thenReturn("true");
        when(configs.getConfigValue("wechat.official.app_id","")).thenReturn(A);
        when(configs.getConfigValue("wechat.official.app_secret","")).thenReturn("fixture");
        assertThatThrownBy(() -> official.startBinding("USER",7L,"shop.test")).hasMessageContaining("回调页");
        when(configs.getConfigValue("wechat.official.redirect_url","")).thenReturn("https://shop.test/");
        @SuppressWarnings("unchecked") ValueOperations<String,String> ops=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        assertThat(official.startBinding("USER",7L,"shop.test"))
                .contains("appid="+A+"&","scope=snsapi_base","redirect_uri=https%3A%2F%2Fshop.test%2F")
                .containsPattern("&state=[a-f0-9]{32}#wechat_redirect$").doesNotContain("component_appid");
        verifyNoInteractions(gateway);
    }

    @Test void singleManagedActuallySendsWithItsOwnTokenTemplateAndVerifiedRecipientOnce() {
        account("a",A,"OPEN_PLATFORM");bind(A,OPENID);bind(B,"other-app-recipient");
        db.update("INSERT INTO wechat_official_binding VALUES('USER',7,'login-recipient')");
        enqueue();enqueue();
        official.deliver();official.deliver();
        assertThat(field("status")).isEqualTo("SENT");
        assertThat(urls).containsExactly("https://api.weixin.qq.com/cgi-bin/message/template/send?access_token=token-A");
        assertThat(payloads.get(0).get("touser")).isEqualTo(OPENID);
        assertThat(payloads.get(0).get("template_id")).isEqualTo("tpl-a");
        verify(gateway).accessToken(A);
        verifyNoMoreInteractions(gateway);
    }
    @Test void approvedTemplateUsesEventSnapshotForThreeRolesAndCannotSendForOtherReviewEvents() {
        account("a",A,"OPEN_PLATFORM");
        db.update("INSERT INTO wechat_mp_template_catalog VALUES('a','approval','审批人：{{thing1.DATA}}\n审批时间：{{time2.DATA}}','人员录入审批通过提醒')");
        var approval = new com.delta.common.event.BusinessEvent.Approval("当时的审批员",java.time.Instant.parse("2026-11-25T09:12:34Z"));
        for(String role:List.of("ADMIN","CS","PLAYER")){
            db.update("INSERT INTO wechat_role_notice_recipient VALUES(?,?,7,?)",A,role,"bound-"+role);
            for(String group:List.of("staff_approved","staff_review"))
                db.update("INSERT INTO wechat_mp_template(account_id,role,scenario,template_id,fields_json,enabled) VALUES('a',?,?,'approval','{\"thing1\":\"approvalOperator\",\"time2\":\"approvalTime\"}',1)",role,group);
            official.enqueueApproval(role,7L,"已通过","approve-"+role,approval);
            for(String event:List.of("PLAYER_APPLICATION_SUBMITTED","PLAYER_REJECTED","PLAYER_FROZEN","PLAYER_UNFROZEN","MATERIAL_REVIEWED"))
                official.enqueue(event,role,7L,null,event,event+"-"+role);
        }
        official.enqueueApproval("USER",7L,"不适用","approval-user",approval);
        db.update("INSERT INTO wechat_notice_queue(id,dedupe_key,event_type,user_type,user_id,message,status) VALUES('historic','historic','PLAYER_APPROVED','PLAYER',7,'旧事件','PENDING')");
        official.deliver();
        assertThat(urls).hasSize(3).allMatch(url->url.contains("message/template/send"));
        assertThat(payloads).allSatisfy(payload->{
            assertThat(payload.get("template_id")).isEqualTo("approval");
            assertThat(payload.get("data")).isEqualTo(Map.of("thing1",Map.of("value","当时的审批员"),"time2",Map.of("value","2026-11-25 17:12:34")));
        });
        assertThat(db.queryForObject("SELECT COUNT(*) FROM wechat_notice_queue WHERE status='SENT' AND event_type<>'PLAYER_APPROVED'",Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT last_error FROM wechat_notice_queue WHERE id='historic'",String.class)).isEqualTo("APPROVAL_SNAPSHOT_MISSING");
    }
    @Test void ambiguousManualDisabledAndReenabledQueue() {
        account("a",A,"OPEN_PLATFORM");account("b",B,"OPEN_PLATFORM");bind(B,"bound-on-B");
        enqueue();official.deliver();
        assertThat(senders.current().status()).isEqualTo("CHOICE_REQUIRED");
        assertThat(field("attempts")).isEqualTo("0");
        assertThatThrownBy(()->manual("unknown")).isInstanceOf(BusinessException.class);
        manual("b");
        db.update("UPDATE wechat_mp_account SET enabled=0 WHERE id='b'");
        official.deliver();assertThat(senders.current().status()).isEqualTo("UNAVAILABLE");
        db.update("UPDATE wechat_mp_account SET enabled=1 WHERE id='b'");
        senders.choose(new WechatNotificationSender.Choice("DISABLED",null));
        official.deliver();assertThat(urls).isEmpty();
        manual("b");
        when(configs.getConfigValue("wechat.official.enabled","auto")).thenReturn("false","true");
        // Managed accounts follow account/sender enablement, never silently blocked by legacy sys_config toggle.
        official.deliver();assertThat(field("status")).isEqualTo("SENT");
        assertThat(urls.get(0)).endsWith("token-B");
        assertThat(payloads.get(0).get("template_id")).isEqualTo("tpl-b");
    }
    @Test void orphanLegacyOpenidAndOtherAppOrRoleNeverQualify() {
        account("a",A,"OPEN_PLATFORM");
        when(configs.getConfigValue("wechat.official.app_id","")).thenReturn("stale-id"); // no matching secret
        bind(B,"other-app");db.update("INSERT INTO wechat_role_notice_recipient VALUES(?,'PLAYER',7,'player-only')",A);
        db.update("INSERT INTO wechat_official_binding VALUES('USER',7,'orphan')");
        enqueue();official.deliver();
        assertThat(field("last_error")).isEqualTo("RECIPIENT_NOT_BOUND");
        assertThat(official.binding("USER",7L)).containsEntry("bound",false);
        assertThat(urls).isEmpty();verifyNoInteractions(gateway);
    }
    @Test void disabledTemplateOrOtherAccountTemplateDoesNotTriggerAnyRequest(){
        account("a",A,"OPEN_PLATFORM");account("b",B,"OPEN_PLATFORM");manual("a");bind(A,OPENID);
        db.update("UPDATE wechat_mp_template SET enabled=0 WHERE account_id='a'");
        enqueue();official.deliver();assertThat(field("last_error")).isEqualTo("TEMPLATE_NOT_CONFIGURED");
        assertThat(urls).isEmpty();verifyNoInteractions(gateway);
    }
    @Test void orphanDirectDoesNotBlockManagedAndDisabledAccountCannotSendViaLegacyAlias(){
        account("d","orphan-app","DIRECT");account("a",A,"OPEN_PLATFORM");
        db.update("UPDATE wechat_mp_account SET is_default=1,app_secret_encrypted=NULL WHERE id='d'");
        assertThat(senders.current().status()).isEqualTo("MANAGED");
        when(configs.getConfigValue("wechat.official.app_id","")).thenReturn("orphan-app");
        when(configs.getConfigValue("wechat.official.app_secret","")).thenReturn("configured");
        // Active OPEN_PLATFORM account must remain selected over legacy sys_config entries (used by web login).
        assertThat(senders.current().status()).isEqualTo("MANAGED");
        db.update("UPDATE wechat_mp_account SET enabled=0 WHERE id='d'");
        assertThat(senders.current().status()).isEqualTo("MANAGED");
        db.update("UPDATE wechat_mp_account SET enabled=0 WHERE id='a'");
        assertThat(senders.current().status()).isEqualTo("UNAVAILABLE");
        assertThatThrownBy(()->manual("d")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->senders.choose(new WechatNotificationSender.Choice("AUTO","a"))).isInstanceOf(BusinessException.class);
    }

    @Test void staleCatalogOrUnlicensedFeatureDoesNotSend(){
        account("a",A,"OPEN_PLATFORM");bind(A,OPENID);
        when(configs.currentWebUrls()).thenReturn(new InstanceWebUrls(List.of("shop.test","staff.test","h5.kk520yy.com")));
        when(platform.featureEnabled(OfficialWechatService.FEATURE_ID)).thenReturn(false,true);
        enqueue();official.deliver();assertThat(field("attempts")).isEqualTo("0");
        db.update("DELETE FROM wechat_mp_template_catalog");
        db.update("INSERT INTO wechat_mp_template_catalog(account_id,template_id,content) VALUES('wrong-account','tpl-a','内容：{{thing1.DATA}}')");
        official.deliver();assertThat(field("last_error")).isEqualTo("TEMPLATE_NOT_CONFIGURED");
        assertThat(urls).isEmpty();verifyNoInteractions(gateway);
    }

    @Test void directThenLegacyRetainPrecedenceAndLegacyIdentity() throws Exception {
        account("d","direct-app","DIRECT");
        when(configs.getConfigValue("wechat.official.enabled","auto")).thenReturn("true");
        when(configs.getConfigValue("wechat.official.app_id","")).thenReturn("legacy-app");
        when(configs.getConfigValue("wechat.official.app_secret","")).thenReturn("legacy-fixture");
        when(configs.getConfigValue("wechat.official.templates.user","{}")).thenReturn("{\"new_order\":{\"templateId\":\"old-template\",\"fields\":{\"thing1\":\"message\"}}}");
        doReturn("direct-token").when(accounts).notificationToken(argThat(s->s!=null && s.status().equals("DIRECT")));
        bind("direct-app","old-openid");
        bind("legacy-app","old-openid");
        assertThat(senders.current().status()).isEqualTo("DIRECT");
        assertThat(senders.current().candidates()).extracting(WechatNotificationSender.Candidate::id).containsExactly("d");
        enqueue();official.deliver();assertThat(urls.get(0)).endsWith("direct-token");
        assertThat(payloads.get(0).get("touser")).isEqualTo("old-openid");
        assertThat(payloads.get(0).get("template_id")).isEqualTo("tpl-d");
        // MANUAL mode also supports selecting a configured DIRECT account.
        manual("d");
        assertThat(senders.current().status()).isEqualTo("DIRECT");
        senders.choose(new WechatNotificationSender.Choice("AUTO",null));
        db.update("DELETE FROM wechat_mp_account WHERE id='d'");
        assertThat(senders.current().status()).isEqualTo("LEGACY");
        official.enqueue("ORDER_PAID","USER",7L,null,"fixture","two");official.deliver();
        assertThat(urls).hasSize(3);assertThat(urls.get(2)).endsWith("legacy-token");
        assertThat(payloads.get(2).get("template_id")).isEqualTo("old-template");
        verifyNoInteractions(gateway);
    }
    @Test void h5DeepLinksRecipientsRetryFailedAndBindingMetadataWorkSafely() throws Exception {
        db.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,nickname VARCHAR(64))");
        db.execute("CREATE TABLE player(id BIGINT PRIMARY KEY,nickname VARCHAR(64))");
        db.execute("CREATE TABLE admin(id BIGINT PRIMARY KEY,username VARCHAR(64),nickname VARCHAR(64))");
        db.update("INSERT INTO `user` VALUES(7,'客户小张')");
        account("a",A,"OPEN_PLATFORM");bind(A,OPENID);
        when(configs.getConfigValue("site.customer_web_url","")).thenReturn("https://h5.kk520yy.com/");
        official.enqueue("ORDER_PAID","USER",7L,42L,"fixture","url-test");
        official.deliver();
        assertThat(payloads.get(0).get("url")).isEqualTo("https://h5.kk520yy.com/orders/42");
        var meta=official.binding("USER",7L);
        assertThat(meta).containsEntry("accountName","a").containsEntry("appId",A).containsEntry("senderStatus","MANAGED");
        var rec=official.recipients();
        assertThat(rec).containsEntry("total",1);
        @SuppressWarnings("unchecked") var list=(List<Map<String,Object>>)rec.get("items");
        assertThat(list.get(0)).containsEntry("displayName","客户小张").doesNotContainKey("openid");
        db.update("UPDATE wechat_notice_queue SET status='FAILED',last_error='WECHAT_500'");
        db.update("INSERT INTO wechat_notice_queue(id,dedupe_key,event_type,user_type,user_id,status,last_error) VALUES('unk','unk','ORDER_PAID','USER',7,'DELIVERY_UNKNOWN','WECHAT_HTTP_ERROR')");
        assertThat(official.retryFailedNotifications()).isEqualTo(1);
        assertThat(db.queryForObject("SELECT status FROM wechat_notice_queue WHERE id='unk'",String.class)).isEqualTo("DELIVERY_UNKNOWN");
    }
    @Test void lostSubscriptionAndPreSendTokenFailureAreDistinguished(){
        account("a",A,"OPEN_PLATFORM");bind(A,OPENID);bind(B,OPENID);
        when(gateway.accessToken(A)).thenThrow(new BusinessException(503,"unavailable")).thenReturn("token-A");
        enqueue();official.deliver();
        assertThat(field("status")).isEqualTo("RETRY");assertThat(urls).isEmpty();
        official.retryNotification(field("id"));responseCode=43004;official.deliver();
        assertThat(field("status")).isEqualTo("FAILED");assertThat(field("last_error")).isEqualTo("RECIPIENT_NOT_SUBSCRIBED");
        assertThat(db.queryForList("SELECT app_id FROM wechat_role_notice_recipient",String.class)).containsExactly(B);
    }
    @Test void cleanTenantBindingChecksStateAppIdFollowAndDoesNotTouchLogin() throws Exception {
        account("a",A,"OPEN_PLATFORM");enqueue();official.deliver();
        db.update("INSERT INTO wechat_official_binding VALUES('USER',7,'login-identity')");
        @SuppressWarnings("unchecked") ValueOperations<String,String> values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        Map<String,String> pending=new HashMap<>();
        doAnswer(i->{pending.put(i.getArgument(0),i.getArgument(1));return null;}).when(values).set(anyString(),anyString(),any(Duration.class));
        when(values.getAndDelete(anyString())).thenAnswer(i->pending.remove((String)i.getArgument(0)));
        when(gateway.bindingComponent(A,"https://shop.test/"))
                .thenReturn(new WechatOpenPlatformClient.BindingComponent("wx3333333333333333","https://shop.test/",null));
        when(gateway.bindingOpenid(A,"user-code")).thenReturn(OPENID);
        when(configs.currentWebUrls()).thenReturn(new InstanceWebUrls(List.of("shop.test")));
        assertThatThrownBy(()->official.startBinding("USER",7L,"unlisted.test")).isInstanceOf(BusinessException.class);
        String auth=official.startBinding("USER",7L,"shop.test");
        assertThat(auth).contains("appid="+A+"&","component_appid=wx3333333333333333","redirect_uri=https%3A%2F%2Fshop.test%2F");
        String state=auth.split("state=")[1].split("#")[0];
        doReturn(JSONObject.of("subscribe",0)).when(accounts).apiGet(eq("a"),contains("openid="+OPENID));
        assertThatThrownBy(()->official.finishBinding("USER",7L,"user-code",state,"shop.test")).hasMessageContaining("关注");
        assertThat(official.binding("USER",7L)).containsEntry("bound",false);
        doReturn(JSONObject.of("openid",OPENID,"subscribe",1)).when(accounts).apiGet(eq("a"),contains("openid="+OPENID));
        String beforeSwitch=official.startBinding("USER",7L,"shop.test").split("state=")[1].split("#")[0];
        account("b",B,"OPEN_PLATFORM");manual("b");
        assertThatThrownBy(()->official.finishBinding("USER",7L,"user-code",beforeSwitch,"shop.test")).hasMessageContaining("变更");
        verify(gateway,never()).bindingOpenid(eq(B),anyString());
        manual("a");
        String wrongRole=official.startBinding("USER",7L,"shop.test").split("state=")[1].split("#")[0];
        assertThatThrownBy(()->official.finishBinding("PLAYER",7L,"user-code",wrongRole,"shop.test")).hasMessageContaining("身份");
        String fresh=official.startBinding("USER",7L,"shop.test").split("state=")[1].split("#")[0];
        official.finishBinding("USER",7L,"user-code",fresh,"shop.test");
        assertThatThrownBy(()->official.finishBinding("USER",7L,"user-code",fresh,"shop.test")).hasMessageContaining("过期");
        assertThat(official.binding("USER",7L)).containsEntry("bound",true);
        official.deliver();assertThat(field("status")).isEqualTo("SENT");
        official.removeNotificationBinding("USER",7L);
        assertThat(official.binding("USER",7L)).containsEntry("bound",false);
        assertThat(db.queryForObject("SELECT openid FROM wechat_official_binding",String.class)).isEqualTo("login-identity");
    }

    @Test void managedRelayFinishChecksTheUserAndExpiryBeforeExchangingTheCodeOnce() throws Exception {
        account("a",A,"OPEN_PLATFORM");
        String returnUrl="https://staff.test/h5/wechat-binding";
        when(configs.getConfigValue("wechat.official.staff_redirect_url","")).thenReturn(returnUrl);
        String callback="https://authority.example/api/wechat/open-platform/binding-callback";
        when(gateway.bindingComponent(A,returnUrl)).thenAnswer(i->new WechatOpenPlatformClient.BindingComponent(
                B,callback,UUID.randomUUID().toString().replace("-","")));
        @SuppressWarnings("unchecked") ValueOperations<String,String> ops=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        record Entry(String value,long expires) {}
        var claims=new HashMap<String,Entry>();
        var now=new AtomicLong();
        doAnswer(i->{
            claims.put(i.getArgument(0),new Entry(i.getArgument(1),now.get()+i.<Duration>getArgument(2).toMillis()));
            return null;
        }).when(ops).set(anyString(),anyString(),any(Duration.class));
        when(ops.getAndDelete(anyString())).thenAnswer(i->{
            var entry=claims.remove((String)i.getArgument(0));
            return entry!=null && entry.expires()>now.get()?entry.value():null;
        });
        java.util.function.Supplier<String> start=()->official.startBinding("ADMIN",7L,"staff.test").split("state=")[1].split("#")[0];
        String wrongUser=start.get();
        assertThatThrownBy(()->official.finishBinding("ADMIN",8L,"one-code",wrongUser,"staff.test")).hasMessageContaining("身份不匹配");
        String expired=start.get();
        verify(ops).set(eq("wechat:binding:"+expired),anyString(),eq(Duration.ofMinutes(5)));
        now.addAndGet(Duration.ofMinutes(5).toMillis());
        assertThatThrownBy(()->official.finishBinding("ADMIN",7L,"one-code",expired,"staff.test")).hasMessageContaining("过期");
        verify(gateway,never()).bindingOpenid(anyString(),anyString());
        String relay=start.get();
        when(gateway.bindingOpenid(A,"one-code")).thenReturn(OPENID);
        doReturn(JSONObject.of("openid",OPENID,"subscribe",1)).when(accounts).apiGet(eq("a"),contains("openid="+OPENID));
        official.finishBinding("ADMIN",7L,"one-code",relay,"staff.test");
        assertThat(official.binding("ADMIN",7L)).containsEntry("bound",true);
        assertThatThrownBy(()->official.finishBinding("ADMIN",7L,"one-code",relay,"staff.test")).hasMessageContaining("过期");
        verify(gateway).bindingOpenid(A,"one-code");
    }

    @Test void directStartBindingUsesConfiguredWebOriginsAndRecipientsExposeOrigins() {
        db.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,nickname VARCHAR)");
        db.execute("CREATE TABLE player(id BIGINT PRIMARY KEY,nickname VARCHAR)");
        db.execute("CREATE TABLE admin(id BIGINT PRIMARY KEY,nickname VARCHAR,username VARCHAR)");
        db.update("INSERT INTO `user`(id,nickname) VALUES(7,'测试用户')");
        db.update("INSERT INTO wechat_role_notice_recipient(app_id,user_type,user_id,openid) VALUES(?,?,?,?)", A, "USER", 7L, "secret-openid-never-expose");
        account("d", A, "DIRECT");
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(configs.currentWebUrls()).thenReturn(new InstanceWebUrls(List.of("kk.idcgov.cn", "kkapi.idcgov.cn")));
        when(configs.getConfigValue("wechat.official.redirect_url", "")).thenReturn("https://unregistered.test/old");
        when(configs.getConfigValue("wx.pay.official-return-origin", "")).thenReturn("https://kk.idcgov.cn");
        when(configs.getConfigValue("wechat.official.staff_redirect_url", "")).thenReturn("https://another-tenant.test/old");
        when(configs.getConfigValue("site.customer_web_url", "")).thenReturn("https://kk.idcgov.cn/catalog");
        when(configs.getConfigValue("site.staff_web_url", "")).thenReturn("https://kkapi.idcgov.cn");

        String userAuth = official.startBinding("USER", 7L, "another-tenant.test");
        assertThat(userAuth).contains("appid=" + A)
                .contains("redirect_uri=https%3A%2F%2Fkk.idcgov.cn%2F")
                .doesNotContain("component_appid=");

        String adminAuth = official.startBinding("ADMIN", 1L, "other.invalid.example");
        assertThat(adminAuth).contains("redirect_uri=https%3A%2F%2Fkkapi.idcgov.cn%2Fh5%2Fwechat-binding");
        verifyNoInteractions(gateway);

        var recipients = official.recipients();
        assertThat(recipients).containsEntry("customerOrigin", "https://kk.idcgov.cn")
                .containsEntry("staffOrigin", "https://kkapi.idcgov.cn")
                .containsEntry("total", 1);
        assertThat(recipients.toString()).doesNotContain("secret-openid-never-expose");

        assertThat(official.resolveTargetUrl(Map.of("user_type", "USER", "event_type", "ORDER_PAID", "order_id", 42L), null, Map.of()))
                .isEqualTo("https://kk.idcgov.cn/orders/42");
        assertThat(official.resolveTargetUrl(Map.of("user_type", "PLAYER", "event_type", "ORDER_PAID", "order_id", 42L), null, Map.of()))
                .isEqualTo("https://kk.idcgov.cn/work/player/hall");
        assertThat(official.resolveTargetUrl(Map.of("user_type", "ADMIN", "event_type", "REFUND_REQUESTED", "order_id", 42L), null, Map.of()))
                .isEqualTo("https://kkapi.idcgov.cn/h5/refund");
    }
}
