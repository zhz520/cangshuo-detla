package com.delta.notification.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.SecretCipher;
import com.delta.platform.PlatformService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatTemplateSetupJobsTest {
    final String state="z".repeat(43),domain="test.invalid", id=UUID.randomUUID().toString();
    final WechatOpenPlatformClient client=mock(WechatOpenPlatformClient.class);
    final WechatAccountService accounts=mock(WechatAccountService.class);
    final WechatTemplateProvisioner provisioner=mock(WechatTemplateProvisioner.class);
    final PlatformService platform=mock(PlatformService.class);
    final com.delta.common.tenant.LeasedTenantJobs leases=mock(com.delta.common.tenant.LeasedTenantJobs.class);
    JdbcTemplate jdbc; WechatTemplateSetupJobs jobs;
    @BeforeEach void prepare() throws Exception {
        var ds=new JdbcDataSource(); ds.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(ds);jdbc.execute(Files.readString(Path.of("../../deploy/baota/migrations/20261123-wechat-template-setup.sql")));
        jobs=new WechatTemplateSetupJobs(jdbc,new TransactionTemplate(new DataSourceTransactionManager(ds)),new SecretCipher("test-only"),client,accounts,provisioner,platform,leases);
        when(client.start()).thenReturn(new WechatOpenPlatformClient.Authorization(state,"https://example.invalid/scan",Instant.now().plusSeconds(300).toString()));
    }
    @Test void acquiresNamedLeasesOnTheActualIndependentWorkersNotOnTheTickThread() throws Exception {
        var threads = new java.util.concurrent.ConcurrentHashMap<String,String>();
        var all = new java.util.concurrent.CountDownLatch(3);
        doAnswer(call -> {
            threads.put(call.getArgument(0, String.class), Thread.currentThread().getName());
            all.countDown();
            return null;
        }).when(leases).run(anyString(),any());
        jobs.tick();
        jobs.checkSchemeUpdates();
        assertThat(all.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(threads).containsExactlyInAnyOrderEntriesOf(Map.of(
                "wechat-template-scan", "wechat-auth-scan", "wechat-template-setup", "wechat-template-setup",
                "wechat-template-compare", "wechat-template-setup"));
        verifyNoInteractions(accounts,provisioner);
    }

    @AfterEach void close(){jobs.stop();}
    void due(){jdbc.update("UPDATE wechat_template_setup_job SET next_run=DATEADD(SECOND,-2,CURRENT_TIMESTAMP) WHERE status IN ('PENDING','PROCESSING')");}
    @Test void scanCompletesAndProvisionsWithoutBrowserAndPollingDoesNotRepeatWork() throws Exception {
        var account=Map.<String,Object>of("id",id,"mode","OPEN_PLATFORM","enabled",true);
        when(accounts.accounts()).thenReturn(List.of(account));
        when(client.reconcileAttempt(state,accounts)).thenReturn(new WechatOpenPlatformClient.Progress("AUTHORIZED",account,true));
        when(provisioner.provisionAutomatic(id,null,null)).thenReturn(Map.of("configured",2,"preserved",0,"issues",List.of()));
        jobs.start(domain);
        assertThat(jdbc.queryForObject("SELECT state_cipher FROM wechat_template_setup_job",String.class)).doesNotContain(state);
        due();jobs.drain("SCAN");due();jobs.drain("SETUP");
        assertThat(jobs.report(id)).containsEntry("status","DONE").containsEntry("configured",2);
        assertThat(jobs.progress(state).account()).isEqualTo(account); jobs.progress(state);jobs.drain("SETUP");
        verify(provisioner).provisionAutomatic(id,null,null);verify(client,times(2)).verifyAttemptOwner(state);
        assertThat(jdbc.queryForObject("SELECT state_cipher FROM wechat_template_setup_job WHERE kind='SCAN'",String.class)).isNull();
    }
    @Test void delayedSnapshotRequeuesChangedScopeOnceAndDoesNotResetLiveLeases() throws Exception {
        var account=Map.<String,Object>of("id",id,"mode","OPEN_PLATFORM","enabled",true);when(accounts.accounts()).thenReturn(List.of(account));
        jobs.retry(id,domain); jdbc.update("UPDATE wechat_template_setup_job SET status='ATTENTION',report_json='{}'");
        var node=new com.fasterxml.jackson.databind.ObjectMapper().readTree("[{\"mappingMode\":\"SEMANTIC\",\"role\":\"ADMIN\",\"scenario\":\"new_order\",\"id\":\"plan\",\"version\":2}]");
        when(accounts.provisioningSchemes()).thenReturn(node);
        when(provisioner.provisionAutomatic(id,node,Set.of("ADMIN:new_order"))).thenReturn(Map.of("issues",List.of()));
        jobs.queueChanges();jobs.queueChanges();due();jobs.drain("SETUP");jobs.queueChanges();
        assertThat(jobs.report(id)).containsEntry("status","DONE");
        verify(provisioner,times(1)).provisionAutomatic(id,node,Set.of("ADMIN:new_order"));
    }
    @Test void overlappingRetriesAreCoalescedAndFeatureOrModeFailuresNeverProvision() throws Exception {
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","DIRECT","enabled",true,"secretConfigured",false)));
        assertThatThrownBy(()->jobs.retry(id,domain)).isInstanceOf(BusinessException.class);
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","DIRECT","enabled",true,"secretConfigured",true)));
        assertThat(jobs.retry(id,domain)).containsEntry("status","PENDING");
        jdbc.update("DELETE FROM wechat_template_setup_job");
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","OPEN_PLATFORM","enabled",true)));
        jobs.retry(id,domain);jobs.retry(id,domain);
        doThrow(new BusinessException(403,"test")).when(platform).requireFeature(OfficialWechatService.FEATURE_ID,domain);
        due();jobs.drain("SETUP");assertThat(jobs.report(id)).containsEntry("status","ATTENTION");verifyNoInteractions(provisioner);
        doNothing().when(platform).requireFeature(OfficialWechatService.FEATURE_ID,domain);
        when(provisioner.provisionAutomatic(id,null,null)).thenReturn(Map.of("configured",0,"preserved",1,"issues",List.of(Map.of("reason","缺模板"))));
        jobs.retry(id,domain);due();jobs.drain("SETUP");verify(provisioner).provisionAutomatic(id,null,null);
        assertThat(jobs.report(id)).containsEntry("status","ATTENTION");
    }
    @Test void oldAttentionReportAutomaticallyQueuesStaleSelectionsWithoutRevisionChange() throws Exception {
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","OPEN_PLATFORM","enabled",true)));
        jobs.retry(id,domain);
        var specs=new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
            [{"id":"scheme","version":4,"role":"ADMIN","scenario":"new_order","mappingMode":"SEMANTIC"},
             {"id":"scheme2","version":1,"role":"CS","scenario":"refund_status","mappingMode":"SEMANTIC"}]
            """);
        when(accounts.provisioningSchemes()).thenReturn(specs);
        var blocked=Map.of("role","CS","scenario","refund_status","code","LIBRARY_PARAMETERS_MISSING");
        var old=com.alibaba.fastjson2.JSON.toJSONString(Map.of("revisions",WechatTemplateSetupJobs.revisions(specs),
            "issues",List.of(Map.of("role","ADMIN","scenario","new_order","code","RECEIPT_NOT_IN_CATALOG"),blocked)));
        jdbc.update("UPDATE wechat_template_setup_job SET status='ATTENTION',report_json=?",old);
        when(provisioner.provisionAutomatic(id,specs,Set.of("ADMIN:new_order")))
                .thenReturn(Map.of("issues",List.of(),"configured",1));
        jobs.queueChanges(); due(); jobs.drain("SETUP"); jobs.queueChanges();
        assertThat(jobs.report(id)).containsEntry("status","ATTENTION").containsEntry("issues",List.of(blocked));
        verify(provisioner,times(1)).provisionAutomatic(id,specs,Set.of("ADMIN:new_order"));
    }
    @Test void delayedCatalogueIsCheckedInBackgroundWithBoundedAttempts() throws Exception {
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","OPEN_PLATFORM","enabled",true)));
        var specs=new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
            [{"id":"scheme","version":4,"role":"ADMIN","scenario":"new_order","mappingMode":"SEMANTIC"}]
            """);
        when(accounts.provisioningSchemes()).thenReturn(specs);
        var issue=Map.of("role","ADMIN","scenario","new_order","code","REPAIR_UNVERIFIED");
        var notYet=Map.<String,Object>of("issues",List.of(issue));
        when(provisioner.provisionAutomatic(id,specs,null)).thenReturn(notYet);
        when(provisioner.provisionAutomatic(id,specs,Set.of("ADMIN:new_order"))).thenReturn(notYet);
        jobs.retry(id,domain); due(); jobs.drain("SETUP");
        assertThat(jobs.report(id)).containsEntry("status","PENDING").containsEntry("verificationAttempt",1);
        jobs.drain("SETUP");
        verify(provisioner,never()).provisionAutomatic(id,specs,Set.of("ADMIN:new_order"));
        for(int i=0;i<3;i++){due();jobs.drain("SETUP");}
        jobs.queueChanges();due();jobs.drain("SETUP");
        assertThat(jobs.report(id)).containsEntry("status","ATTENTION").containsEntry("issues",List.of(issue));
        verify(provisioner,times(3)).provisionAutomatic(id,specs,Set.of("ADMIN:new_order"));
    }
    @Test void liveLeaseSurvivesRetryAndExpiredLeaseIsReclaimed() throws Exception {
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","OPEN_PLATFORM","enabled",true)));
        when(provisioner.provisionAutomatic(id,null,null)).thenReturn(Map.of("issues",List.of(),"configured",1,"preserved",0));
        jobs.retry(id,domain);
        jdbc.update("UPDATE wechat_template_setup_job SET status='PROCESSING',lease_id='old',next_run=DATEADD(MINUTE,1,CURRENT_TIMESTAMP)");
        jobs.retry(id,domain);jobs.drain("SETUP");
        verifyNoInteractions(provisioner);
        due();jobs.drain("SETUP");jobs.drain("SETUP");
        verify(provisioner).provisionAutomatic(id,null,null); assertThat(jobs.report(id)).containsEntry("status","DONE");
    }
    @Test void repairRequiresMatchingStoredIssueAndSignedRevisionAndOnlyClaimsOnce() throws Exception {
        when(accounts.accounts()).thenReturn(List.of(Map.of("id",id,"mode","OPEN_PLATFORM","enabled",true)));
        var specs=new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
          [{"id":"scheme","version":2,"role":"USER","scenario":"new_order","mappingMode":"SEMANTIC","templateIdShort":"47123","keywordNames":["商品名称"]}]
          """);
        when(accounts.provisioningSchemes()).thenReturn(specs);
        jobs.retry(id,domain);
        var raw=com.alibaba.fastjson2.JSON.toJSONString(Map.of("revisions",Map.of("USER:new_order","scheme:2"),
            "issues",List.of(Map.of("role","USER","scenario","new_order","code","RECEIPT_NOT_IN_CATALOG"))));
        jdbc.update("UPDATE wechat_template_setup_job SET status='ATTENTION',report_json=?",raw);
        assertThatThrownBy(()->jobs.repair(id,domain,"USER","new_order","scheme:1")).isInstanceOf(BusinessException.class);
        assertThat(jobs.repair(id,domain,"USER","new_order","scheme:2")).containsEntry("status","PENDING");
        assertThatThrownBy(()->jobs.repair(id,domain,"USER","new_order","scheme:2")).isInstanceOf(BusinessException.class);
        when(provisioner.provision(id,specs,Set.of("USER:new_order"),"USER:new_order")).thenReturn(Map.of("issues",List.of()));
        due();jobs.drain("SETUP");verify(provisioner).provision(id,specs,Set.of("USER:new_order"),"USER:new_order");
        assertThat(jobs.report(id)).containsEntry("status","DONE");
    }
    @Test void expiredScanCannotImportOrQueue() {
        jobs.start(domain);jdbc.update("UPDATE wechat_template_setup_job SET expires_at=DATEADD(SECOND,-1,CURRENT_TIMESTAMP)");due();jobs.drain("SCAN");
        assertThat(jobs.progress(state).status()).isEqualTo("EXPIRED");verifyNoInteractions(provisioner,accounts);
        doThrow(new BusinessException(404,"授权会话不存在")).when(client).verifyAttemptOwner(state);
        assertThatThrownBy(()->jobs.progress(state)).isInstanceOf(BusinessException.class);
    }
}
