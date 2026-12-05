package com.delta.notification.service;

import com.delta.common.chat.handler.ChatWebSocketHandler;
import com.delta.common.event.BusinessEvent;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.sms.service.SmsGatewayClient;
import com.delta.message.config.WxTemplateProperties;
import com.delta.message.service.SystemNotificationService;
import com.delta.message.service.WxSubscribeMessageService;
import com.delta.notification.listener.NotificationEventListener;
import com.delta.order.service.OrderService;
import com.delta.pay.refund.*;
import com.delta.pay.service.PaymentService;
import com.delta.platform.PlatformService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual refund transitions -> Spring AFTER_COMMIT routing -> both durable queues. No delivery transport is live. */
class RefundChannelWorkflowTest {
    @Configuration @EnableTransactionManagement static class Transactions {}
    private final List<BusinessEvent> events=new ArrayList<>();
    private final PaymentService payments=mock(PaymentService.class);
    private final SmsGatewayClient gateway=mock(SmsGatewayClient.class);
    private final WxSubscribeMessageService mini=mock(WxSubscribeMessageService.class);
    private final SystemNotificationService inbox=mock(SystemNotificationService.class);
    private AnnotationConfigApplicationContext app;
    private JdbcTemplate db;
    private OrderRefundWorkflowService refunds;
    private SmsNoticeService sms;
    private OfficialWechatService official;

    @BeforeEach void start() {
        String pipe=System.getenv("REFUND_CHANNEL_TEST_PIPE");
        boolean tcp="1".equals(System.getenv("REFUND_CHANNEL_TEST_MYSQL"));
        String url="jdbc:h2:mem:refund_notice_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        if(pipe!=null){
            if(!pipe.matches("RefundNotice_[0-9a-f]{32}")) throw new IllegalStateException("Invalid private test pipe");
            url="jdbc:mysql://localhost/refund_channel_qa?sslMode=DISABLED&socketFactory=com.mysql.cj.protocol.NamedPipeSocketFactory&PATH=%5C%5C.%5Cpipe%5C"+pipe;
        } else if(tcp){
            String port=System.getenv("TEST_MYSQL_PORT");
            if(port==null || !port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port)>65535)
                throw new IllegalStateException("Dedicated localhost MySQL fixture port required");
            url="jdbc:mysql://127.0.0.1:"+port+"/refund_channel_qa?sslMode=DISABLED&allowPublicKeyRetrieval=true";
        }
        boolean mysql=pipe!=null||tcp;
        var source=new DriverManagerDataSource(url,!mysql?"sa":pipe!=null?"root":System.getenv().getOrDefault("TEST_MYSQL_USER","root"),
                tcp&&pipe==null?System.getenv().getOrDefault("TEST_MYSQL_PASSWORD",""):"");
        db=new JdbcTemplate(source);
        if(mysql) assertThat(db.queryForObject("SELECT DATABASE()",String.class)).isEqualTo("refund_channel_qa");
        var fixture=new ResourceDatabasePopulator(new ClassPathResource("refund-channel-fixture.sql"));
        fixture.setSqlScriptEncoding("UTF-8");fixture.execute(source);

        var platform=mock(PlatformService.class);when(platform.featureEnabled(OfficialWechatService.FEATURE_ID)).thenReturn(true);
        when(gateway.enabled()).thenReturn(true);
        var grants=mock(StaffPermissions.class);when(grants.forStaff(anyLong(),anyString())).thenReturn(List.of("order.refund"));
        sms=new SmsNoticeService(db,gateway,mock(NotificationTemplateDataService.class));
        official=new OfficialWechatService(db,null,null,null,null,grants,platform,null);
        org.springframework.test.util.ReflectionTestUtils.setField(official,"smsGateway",gateway);
        app=new AnnotationConfigApplicationContext();app.register(Transactions.class);
        app.registerBean(DataSourceTransactionManager.class,()->new DataSourceTransactionManager(source));
        app.registerBean(OrderRefundWorkflowService.class,()->new OrderRefundWorkflowService(new RefundDecisionPolicy(db,grants),
                db,payments,app,mock(CrossModuleMapper.class)));
        app.registerBean(RefundResultListener.class);
        app.registerBean(NotificationCenterService.class,()->new NotificationCenterService(db,official,sms,grants,platform,gateway));
        var directSms=new BusinessSmsNotificationService(mock(CrossModuleMapper.class));
        org.springframework.test.util.ReflectionTestUtils.setField(directSms,"smsGateway",gateway);
        app.registerBean(NotificationEventListener.class,()->new NotificationEventListener(inbox,mock(OrderService.class),mini,
                mock(WxTemplateProperties.class),directSms,mock(ChatWebSocketHandler.class)));
        app.addApplicationListener(e->{if(e instanceof BusinessEvent event)events.add(event);});
        app.refresh();refunds=app.getBean(OrderRefundWorkflowService.class);
    }

    @AfterEach void stop(){if(app!=null)app.close();}
    long apply(String key){
        var input=new RefundCreateRequest();input.setReason("测试退款原因");input.setClientRequestId(key);
        return refunds.requestByCustomer(100L,7L,"USER",input).getId();
    }
    void approve(long id){
        assertThat(refunds.approve(id,1L,"ADMIN",new RefundDecisionRequest()).getStatus()).isEqualTo("PROCESSING");
        verify(payments).executeApprovedRefund(id);
    }
    void channelResult(String status,String event){
        db.update("UPDATE payment SET status=?,refund_amount=amount WHERE id=90",status);
        app.publishEvent(new BusinessEvent(this,event,"USER",7L,100L,"隔离支付渠道结果"));
    }
    void replay(){
        for(var e:List.copyOf(events))if(e.getRefundRequestId()!=null)
            app.publishEvent(BusinessEvent.refund(this,e.getEventType(),e.getUserType(),e.getUserId(),e.getOrderId(),
                    "重投使用不同时间与文案",e.getRefundRequestId()));
    }
    void queues(long id,String...expected){
        for(String table:List.of("wechat_notice_queue","sms_notice_queue")){
            var rows=db.queryForList("SELECT event_type,user_type,user_id,status FROM "+table+" WHERE refund_request_id=?",id)
                    .stream().map(r->r.get("event_type")+":"+r.get("user_type")+":"+r.get("user_id")+":"+r.get("status")).toList();
            assertThat(rows).as(table).containsExactlyInAnyOrder(Arrays.stream(expected).map(s->s+":PENDING").toArray(String[]::new));
            assertThat(db.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE refund_request_id IS NULL",Integer.class)).isZero();
        }
        verifyNoInteractions(mini);
        verify(gateway,never()).send(any(),any(),any(),any());
    }
    static final String CS="REFUND_REQUESTED:CS:2", ADMIN="REFUND_REQUESTED:ADMIN:1";

    @Test void applyApproveProcessSucceedAndReplay(){
        long id=apply("success");queues(id,CS,ADMIN);
        refunds.startReview(id,2L,"CS");
        var review=new RefundReviewRequest();review.setRecommendation("APPROVE");refunds.submitPreliminaryReview(id,2L,"CS",review);
        approve(id);queues(id,CS,ADMIN);
        channelResult("REFUNDED","ORDER_REFUNDED");
        assertThat(refunds.getRequired(id).getStatus()).isEqualTo("REFUNDED");
        for(String step:List.of("REFUND_REQUESTED","REFUND_CS_REVIEWING","REFUND_CS_REVIEWED","REFUND_ADMIN_APPROVED","REFUND_PROCESSING","REFUND_SUCCEEDED")){
            assertThat(events).filteredOn(e->step.equals(e.getEventType())).singleElement().extracting(BusinessEvent::getRefundRequestId).isEqualTo(id);
            verify(inbox).send(eq("USER"),eq(7L),anyString(),anyString(),eq(step),eq(100L));
        }
        replay();channelResult("REFUNDED","ORDER_REFUNDED");queues(id,CS,ADMIN,"REFUND_SUCCEEDED:USER:7","REFUND_SUCCEEDED:PLAYER:10");
    }

    @Test void rejectionAndNewFailedRequestOnSameOrderStaySeparate(){
        long first=apply("first");
        var rejection=new RefundDecisionRequest();rejection.setNote("测试驳回原因");refunds.reject(first,1L,"ADMIN",rejection);
        long second=apply("second");assertThat(second).isNotEqualTo(first);
        approve(second);channelResult("REFUND_FAILED","ORDER_REFUND_FAILED");replay();
        queues(first,CS,ADMIN,"REFUND_ADMIN_REJECTED:USER:7");
        queues(second,CS,ADMIN,"REFUND_FAILED:USER:7","REFUND_FAILED:CS:2","REFUND_FAILED:ADMIN:1");
    }

    @Test void oldPendingRetryAndAmbiguousRowsNeverReachTransport(){
        long first=apply("first");
        var reject=new RefundDecisionRequest();reject.setNote("测试驳回原因");refunds.reject(first,1L,"ADMIN",reject);
        apply("second");
        for(String table:List.of("wechat_notice_queue","sms_notice_queue")){
            // Remove this fixture's newly keyed rows so no legitimate deliveries are in this worker batch.
            db.update("DELETE FROM "+table+" WHERE refund_request_id IS NOT NULL");
            db.update("INSERT INTO "+table+"(id,dedupe_key,event_type,user_type,user_id,order_id,status) VALUES "
                    +"('old1','k1','REFUND_PROCESSING','USER',7,100,'PENDING'),('old2','k2','REFUND_SUCCEEDED','CS',2,100,'RETRY'),"
                    +"('old3','k3','REFUND_SUCCEEDED','USER',7,100,'RETRY'),('old4','k4','ORDER_REFUNDED','USER',7,100,'PENDING')");
        }
        var wechat=new OfficialWechatQueue(db,mock(WechatNotificationSender.class));
        for(int i=0;i<2;i++){
            wechat.deliver(()->true,s->true,(r,s)->fail("suppressed WeChat row reached transport"));
            sms.deliver();wechat.retryFailedNotifications();wechat.retryNotification("old1");
        }
        for(String t:List.of("wechat_notice_queue","sms_notice_queue")){
            assertThat(db.queryForList("SELECT last_error FROM "+t+" WHERE status='EXPIRED' AND attempts=0",String.class))
                    .containsExactlyInAnyOrder("REFUND_ROLE_SUPPRESSED","REFUND_ROLE_SUPPRESSED","REFUND_ROLE_SUPPRESSED","REFUND_REFERENCE_UNRESOLVED");
        }
        verify(gateway,never()).send(any(),any(),any(),any());
    }

    @Test void uniqueLegacyReferencesCoalesceBeforeEitherWorkerSends(){
        long ref=apply("one");
        for(String table:List.of("wechat_notice_queue","sms_notice_queue")){
            db.update("DELETE FROM "+table);
            db.update("INSERT INTO "+table+"(id,dedupe_key,event_type,user_type,user_id,order_id,status) VALUES "
                    +"('a','old-a','REFUND_REQUESTED','CS',2,100,'PENDING'),('b','old-b','REFUND_REQUESTED','CS',2,100,'RETRY')");
        }
        db.update("UPDATE sms_notice_queue SET event_group='refund_status',phone='fixture'");
        var transport=mock(OfficialWechatQueue.Delivery.class);
        var wechat=new OfficialWechatQueue(db,mock(WechatNotificationSender.class));
        for(int i=0;i<2;i++){wechat.deliver(()->true,s->true,transport);sms.deliver();}
        for(String table:List.of("wechat_notice_queue","sms_notice_queue")){
            assertThat(db.queryForList("SELECT refund_request_id FROM "+table+" WHERE status='SENT'",Long.class)).containsExactly(ref);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE status='EXPIRED' AND last_error='REFUND_DUPLICATE'",Integer.class)).isOne();
        }
        verify(gateway).send(eq("notice_cs_refund_status"),eq("fixture"),anyMap(),
                eq("notice:"+RefundChannelPolicy.key(false,ref,"REFUND_REQUESTED","CS",2)));
    }

    @Test void depositRefundIdentityNeverMasqueradesAsAnOrderRequest(){
        for(int i=0;i<2;i++)app.publishEvent(BusinessEvent.refund(this,"REFUND_SUCCEEDED","PLAYER",10L,null,"押金已退",91L));
        app.publishEvent(BusinessEvent.refund(this,"REFUND_SUCCEEDED","PLAYER",10L,null,"押金已退",92L));
        for(String t:List.of("wechat_notice_queue","sms_notice_queue"))
            assertThat(db.queryForList("SELECT dedupe_key FROM "+t+" WHERE user_type='PLAYER' AND user_id=10 AND order_id IS NULL AND refund_request_id IS NULL",String.class))
                    .containsExactlyInAnyOrder(RefundChannelPolicy.key(true,91,"REFUND_SUCCEEDED","PLAYER",10),RefundChannelPolicy.key(true,92,"REFUND_SUCCEEDED","PLAYER",10));
    }

    @Test void oldSentRefundKeepsReplayEvidenceNotPhoneOrContent(){
        long ref=apply("retention");
        db.update("UPDATE sms_notice_queue SET status='SENT',created_at=? WHERE refund_request_id=?",
                java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(40)),ref);
        sms.deliver(); replay(); sms.deliver();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sms_notice_queue WHERE refund_request_id=? AND status='SENT' AND phone='' AND message=''",Integer.class,ref)).isEqualTo(2);
        verify(gateway,never()).send(any(),any(),any(),any());
    }

    @Test void oldUnknownWithNoReliableReferenceBlocksReplayWithoutChangingHistory(){
        long ref=apply("historic");
        db.update("DELETE FROM sms_notice_queue");
        db.update("INSERT INTO sms_notice_queue(id,dedupe_key,event_type,user_type,user_id,order_id,status,last_error,attempts)"
                +" VALUES('historic','old-key','ORDER_REFUNDED','USER',7,100,'DELIVERY_UNKNOWN','SMS_SEND_FAILED',2)");
        sms.enqueueRefund("REFUND_SUCCEEDED","refund_status","USER",7L,100L,"fixture","fixture",ref);
        sms.deliver(); sms.deliver();
        assertThatThrownBy(()->sms.retrySms("historic")).isInstanceOf(com.delta.common.exception.BusinessException.class);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sms_notice_queue WHERE id='historic' AND status='DELIVERY_UNKNOWN'"
                +" AND last_error='SMS_SEND_FAILED' AND attempts=2 AND refund_request_id IS NULL",Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT last_error FROM sms_notice_queue WHERE refund_request_id=?",String.class,ref)).isEqualTo("REFUND_DUPLICATE");
        verify(gateway,never()).send(any(),any(),any(),any());
    }

    @Test void genericHistoricalErrorsAreNotProofOfRejectionEvenOnLegacyRetryRows(){
        db.update("INSERT INTO sms_notice_queue(id,dedupe_key,event_type,user_type,user_id,status,last_error,attempts)"
                +" VALUES('old','old','NEW_ORDER','ADMIN',1,'RETRY','SMS_SEND_FAILED',2)");
        assertThatThrownBy(()->sms.retrySms("old")).isInstanceOf(com.delta.common.exception.BusinessException.class);
        sms.deliver();
        verify(gateway,never()).send(any(),any(),any(),any());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sms_notice_queue WHERE id='old' AND status='RETRY' AND attempts=2 AND last_error='SMS_SEND_FAILED'",Integer.class)).isOne();
    }

    @Test void rejectedAndAmbiguousSendsHaveDifferentTerminalOutcomes(){
        apply("delivery");
        doThrow(new SmsGatewayClient.SmsGatewayRejectedException(409,"SMS_TEMPLATE_NOT_CONFIGURED","fixture"))
                .when(gateway).send(startsWith("notice_cs_"),any(),any(),any());
        doThrow(new SmsGatewayClient.SmsGatewayUnknownException("fixture"))
                .when(gateway).send(startsWith("notice_admin_"),any(),any(),any());
        sms.deliver(); sms.deliver(); replay();
        assertThat(db.queryForObject("SELECT last_error FROM sms_notice_queue WHERE user_type='CS' AND status='FAILED' AND attempts=1",String.class))
                .isEqualTo("SMS_TEMPLATE_NOT_CONFIGURED");
        String unknown=db.queryForObject("SELECT id FROM sms_notice_queue WHERE user_type='ADMIN' AND status='DELIVERY_UNKNOWN' AND attempts=1",String.class);
        assertThatThrownBy(()->sms.retrySms(unknown)).isInstanceOf(com.delta.common.exception.BusinessException.class);
        verify(gateway,times(2)).send(any(),any(),any(),any());
    }

    @Test void manualRetryCannotRearmSameSentSendingOrUnknownRefundRow(){
        long ref=apply("manual");
        var protectedStates=Map.of("sent","SENT","sending","SENDING","unknown","DELIVERY_UNKNOWN","legacy","DELIVERY_UNKNOWN");
        for(String table:List.of("wechat_notice_queue","sms_notice_queue")){
            db.update("DELETE FROM "+table);
            protectedStates.forEach((id,state)->db.update("INSERT INTO "+table
                    +"(id,dedupe_key,event_type,user_type,user_id,order_id,refund_request_id,status,attempts,last_error,next_at)"
                    +" VALUES(?,?,?,'USER',7,100,?,?,2,'prior',?)", id,id,"legacy".equals(id)?"ORDER_REFUNDED":"REFUND_SUCCEEDED",
                    ref,state,java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().plusHours(2))));
        }
        for(String id:protectedStates.keySet()){
            official.retryNotification(id);assertThatThrownBy(()->sms.retrySms(id)).isInstanceOf(com.delta.common.exception.BusinessException.class);
        }
        assertThat(official.retryFailedNotifications()).isZero();
        new OfficialWechatQueue(db,mock(WechatNotificationSender.class)).deliver(()->true,s->true,(r,s)->fail("unsafe resend"));
        sms.deliver();verify(gateway,never()).send(any(),any(),any(),any());
        for(String table:List.of("wechat_notice_queue","sms_notice_queue")){
            protectedStates.forEach((id,state)->assertThat(db.queryForObject("SELECT status FROM "+table
                    +" WHERE id=? AND attempts=2 AND last_error='prior'",String.class,id)).isEqualTo(state));
            db.update("INSERT INTO "+table+"(id,dedupe_key,event_type,user_type,user_id,order_id,refund_request_id,status,attempts,last_error)"
                    +" VALUES('config','config','REFUND_REQUESTED','CS',2,100,?,'FAILED',0,'TEMPLATE_NOT_CONFIGURED')",ref);
        }
        official.retryNotification("config");sms.retrySms("config");
        for(String table:List.of("wechat_notice_queue","sms_notice_queue"))
            assertThat(db.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE id='config' AND status='PENDING' AND attempts=0 AND last_error IS NULL",Integer.class)).isOne();
    }
}
