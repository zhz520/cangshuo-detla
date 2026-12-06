package com.delta.admin;

import com.delta.admin.controller.*;
import com.delta.admin.service.PrivacyRequestService;
import com.delta.finance.controller.RefundController;
import com.delta.governance.controller.GovernanceController;
import com.delta.governance.service.GovernanceAdminService;
import com.delta.workforce.controller.StaffRoleController;
import com.delta.workforce.controller.StaffShiftController;
import com.delta.workforce.service.StaffRoleService;
import com.delta.workforce.service.StaffShiftService;
import com.delta.common.config.SecurityConfig;
import com.delta.common.domain.R;
import com.delta.common.exception.*;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.*;
import com.delta.common.security.service.*;
import com.delta.player.controller.PlayerController;
import com.delta.player.dto.PlayerHomepageRequest;
import com.delta.player.service.*;
import com.delta.player.service.impl.PlayerServiceImpl;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.pay.refund.RefundRequest;
import com.delta.system.service.SysConfigService;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=GovernanceIntegrationTest.Config.class,properties={"spring.profiles.active=test","spring.datasource.url=jdbc:h2:mem:governance;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL","spring.datasource.driver-class-name=org.h2.Driver","spring.datasource.username=sa","spring.datasource.password=","spring.datasource.type=com.zaxxer.hikari.HikariDataSource"})
@AutoConfigureMockMvc
@Sql(scripts={"/directory-schema.sql","/db/governance-v1.sql","/governance-fixtures.sql"},config=@org.springframework.test.context.jdbc.SqlConfig(encoding="UTF-8"))
class GovernanceIntegrationTest {
 @Configuration @EnableAutoConfiguration(excludeName="com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
 @MapperScan({"com.delta.player.mapper","com.delta.common.mapper"})
 @Import({SecurityConfig.class,JwtAuthenticationFilter.class,AuthenticationEntryPointImpl.class,AccessDeniedHandlerImpl.class,GlobalExceptionHandler.class,com.delta.admin.config.StaffPermissionConfig.class,com.delta.cs.controller.CsPlayerController.class,com.delta.player.service.PlayerDepositService.class,StaffRoleController.class,StaffRoleService.class,GovernanceController.class,GovernanceAdminService.class,StaffShiftController.class,StaffShiftService.class,PrivacyController.class,PrivacyRequestService.class,PlayerController.class,PlayerServiceImpl.class,PlayerGovernanceService.class,MediaRiskService.class,StaffPermissions.class,com.delta.common.customer.CsRoutingService.class,RefundController.class,RefundProbe.class,com.delta.common.membership.CustomerMembershipQuery.class})
 static class Config{}
 @RestController static class RefundProbe {
  @PostMapping("/cs/order/{id}/refund") @PreAuthorize("@staffPermissions.allowed('order.refund')") public R<Void> refund(@PathVariable Long id){return R.ok();}
  @PostMapping("/admin/unmapped-probe") public R<Void> unmappedAdmin(){return R.ok();}
  @PostMapping("/admin/user/{id}/balance") public R<Void> balance(@PathVariable Long id){return R.ok();}
  @PostMapping("/cs/product/probe") public R<Void> csProduct(){return R.ok();}
  @PostMapping("/product/probe") public R<Void> product(){return R.ok();}
 }
 @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired PlayerGovernanceService governance;
 @MockBean TokenService tokens;@MockBean SysConfigService configs;
 @MockBean PlayerLevelService levels;@MockBean PlayerWalletService wallets;
 @MockBean com.delta.user.service.UserService users;@MockBean com.delta.pay.service.PaymentService payments;
 @MockBean OrderRefundWorkflowService refunds;
 @MockBean com.delta.admin.service.UserManagementService userManagement;
 @MockBean com.delta.message.service.SystemNotificationService notifications;
 @MockBean com.delta.pay.service.TransactionService transactions;
 @BeforeEach void defaults(){when(configs.getConfigValue(anyString(),anyString())).thenAnswer(a->a.getArgument(1));}
 RequestPostProcessor role(String role,long id){return authentication(new UsernamePasswordAuthenticationToken(Map.of("userId",id,"userType",role),null,List.of(new SimpleGrantedAuthority("ROLE_"+role))));}
 @Test void refundsAreExplicitlyGrantedAndRevokedByRole()throws Exception{
  mvc.perform(post("/cs/order/100/refund").with(role("CS",2))).andExpect(jsonPath("$.code").value(403));
  mvc.perform(post("/cs/order/100/refund").with(role("USER",7))).andExpect(jsonPath("$.code").value(403));
  mvc.perform(post("/cs/order/100/refund").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(200));
  mvc.perform(put("/system/roles").with(role("ADMIN",1)).contentType("application/json").content("{\"code\":\"CS\",\"name\":\"客服\",\"enabled\":true,\"permissions\":[\"order.refund\"]}")).andExpect(jsonPath("$.code").value(200));
  mvc.perform(post("/cs/order/100/refund").with(role("CS",2))).andExpect(jsonPath("$.code").value(200));
  jdbc.update("UPDATE staff_role SET permissions='[\"*\"]' WHERE code='CS'");
  mvc.perform(post("/cs/order/100/refund").with(role("CS",2))).andExpect(jsonPath("$.code").value(403));
 }
 @Test void customerServiceCanReviewButOnlyAdminCanFinalApproveRefund()throws Exception{
  jdbc.update("UPDATE staff_role SET permissions='[\"*\",\"order.refund\"]' WHERE code='CS'");
  when(refunds.approve(anyLong(),anyLong(),anyString(),any())).thenReturn(new RefundRequest());
  mvc.perform(post("/admin/refunds/10/approve").with(role("CS",2)).contentType("application/json").content("{}"))
    .andExpect(jsonPath("$.code").value(403));
  mvc.perform(post("/admin/refunds/10/approve").with(role("ADMIN",1)).contentType("application/json").content("{}"))
    .andExpect(jsonPath("$.code").value(200));
  verify(refunds,times(1)).approve(eq(10L),eq(1L),eq("ADMIN"),any());
 }
 @Test void guestShadowAccountCanRequestAndReadItsOwnRefund()throws Exception{
  when(refunds.requestByCustomer(anyLong(),anyLong(),anyString(),any())).thenReturn(new RefundRequest());
  when(refunds.historyForCustomer(anyLong(),anyLong(),anyString())).thenReturn(List.of());
  mvc.perform(post("/order/100/refunds").with(role("GUEST",7)).contentType("application/json")
      .content("{\"amount\":1.00,\"reason\":\"申请退款\"}"))
    .andExpect(jsonPath("$.code").value(200));
  mvc.perform(get("/order/100/refunds").with(role("GUEST",7)))
    .andExpect(jsonPath("$.code").value(200));
 }
 @Test void refundCancellationOnlyPassesAuthenticatedCustomerRolesToWorkflow() throws Exception {
  String url="/refund/12/cancel";
  mvc.perform(post(url)).andExpect(status().isUnauthorized());
  for(String staff:List.of("ADMIN","CS","PLAYER"))
   mvc.perform(post(url).with(role(staff,7))).andExpect(status().isForbidden());
  mvc.perform(get(url).with(role("GUEST",7))).andExpect(status().isForbidden());
  verifyNoInteractions(refunds);
  for(String type:List.of("USER","GUEST")){
   var cancelled=new RefundRequest();cancelled.setStatus("CANCELLED");
   when(refunds.cancelByCustomer(12L,7L,type)).thenReturn(cancelled);
   mvc.perform(post(url).with(role(type,7))).andExpect(status().isOk())
     .andExpect(jsonPath("$.data.status").value("CANCELLED")).andExpect(jsonPath("$.data.canCancel").value(false));
   verify(refunds).cancelByCustomer(12L,7L,type);
  }
 }
 @Test void staffCannotEscalateOrRemoveBuiltInRoles()throws Exception{
  mvc.perform(put("/system/roles").with(role("CS",2)).contentType("application/json").content("{\"code\":\"evil\",\"name\":\"x\",\"enabled\":true,\"permissions\":[\"*\"]}")).andExpect(jsonPath("$.code").value(403));
  mvc.perform(put("/system/roles/members/2").with(role("ADMIN",1)).contentType("application/json").content("{\"roleCode\":\"ADMIN\"}")).andExpect(jsonPath("$.code").value(400));
  mvc.perform(delete("/system/roles/ADMIN").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(400));
 }
 @Test void limitedAdministratorCannotSlideIntoUnmappedPrivilegedRoutes()throws Exception{
  jdbc.update("INSERT INTO staff_role(code,name,permissions,enabled) VALUES ('LIMITED','受限管理员','[\"user.manage\"]',1)");
  jdbc.update("INSERT INTO staff_role_member(admin_id,role_code) VALUES (1,'LIMITED')");
  mvc.perform(get("/admin/privacy/requests").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(200));
  mvc.perform(post("/admin/unmapped-probe").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(403));
 }
 @Test void catalogWritesRequireExplicitProductPermission()throws Exception{
  jdbc.update("INSERT INTO staff_role(code,name,permissions,enabled) VALUES ('CATALOG','目录维护','[\"order.read\"]',1)");
  jdbc.update("INSERT INTO staff_role_member(admin_id,role_code) VALUES (1,'CATALOG')");
  mvc.perform(post("/cs/product/probe").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(403));
  mvc.perform(post("/product/probe").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(403));
  jdbc.update("UPDATE staff_role SET permissions='[\"product.manage\"]' WHERE code='CATALOG'");
  mvc.perform(post("/cs/product/probe").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(200));
  mvc.perform(post("/product/probe").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(200));
 }
 @Test void userManagersCannotCreditWalletsWithoutFinancePermission()throws Exception{
  jdbc.update("INSERT INTO staff_role(code,name,permissions,enabled) VALUES ('USEROP','用户运营','[\"user.manage\"]',1)");
  jdbc.update("INSERT INTO staff_role_member(admin_id,role_code) VALUES (1,'USEROP')");
  mvc.perform(post("/admin/user/7/balance").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(403));
  jdbc.update("UPDATE staff_role SET permissions='[\"finance.manage\"]' WHERE code='USEROP'");
  mvc.perform(post("/admin/user/7/balance").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(200));
 }
 @Test void disabledInvitesCannotRegisterAndDeviceAttributionIsImmutable(){
  jdbc.update("INSERT INTO player_invitation(token,name,referrer_id,one_device) VALUES ('valid','邀请',2,1)");
  assertThatThrownBy(()->governance.enroll(7L,1L,"valid","a-device-1234567890",false)).isInstanceOf(BusinessException.class);
  governance.enroll(7L,1L,"valid","a-device-1234567890",true);
  assertThatThrownBy(()->governance.enroll(8L,2L,"valid","a-device-1234567890",true)).isInstanceOf(BusinessException.class);
  governance.enroll(7L,1L,"different","different-device-12345",true);
  assertThat(jdbc.queryForObject("SELECT referrer_id FROM player_enrollment WHERE user_id=7",Long.class)).isEqualTo(2L);
  jdbc.update("UPDATE player_invitation SET enabled=0 WHERE token='valid'");
  assertThatThrownBy(()->governance.enroll(9L,3L,"valid","second-device-12345",true)).isInstanceOf(BusinessException.class);
 }
 @Test void publicHomepageStaysUnchangedUntilSystemAndHumanReview()throws Exception{
  var body=new PlayerHomepageRequest();body.setNickname("待审核昵称");body.setStory("个人游戏故事");
  String id=governance.submit(1L,body);
  assertThat(jdbc.queryForObject("SELECT nickname FROM player WHERE id=1",String.class)).isEqualTo("测试打手");
  mvc.perform(put("/cs/governance/revisions/"+id).with(role("USER",7)).contentType("application/json").content("{\"approved\":true}")).andExpect(jsonPath("$.code").value(403));
  mvc.perform(put("/cs/governance/revisions/"+id).with(role("CS",2)).contentType("application/json").content("{\"approved\":true}")).andExpect(jsonPath("$.code").value(200));
  assertThat(jdbc.queryForObject("SELECT nickname FROM player WHERE id=1",String.class)).isEqualTo("待审核昵称");
  mvc.perform(put("/cs/governance/revisions/"+id).with(role("ADMIN",1)).contentType("application/json").content("{\"approved\":true}")).andExpect(jsonPath("$.code").value(409));
 }
 @Test void unavailableMediaScannerFallsBackToHumanReview()throws Exception{
  var body=new PlayerHomepageRequest();body.setAvatar("/file/picture.jpg");String id=governance.submit(1L,body);
  assertThat(jdbc.queryForObject("SELECT status FROM player_homepage_revision WHERE id=?",String.class,id)).isEqualTo("PENDING_REVIEW");
  mvc.perform(put("/cs/governance/revisions/"+id).with(role("ADMIN",1)).contentType("application/json").content("{\"approved\":true}")).andExpect(jsonPath("$.code").value(200));
 }
 @Test void manualReviewModeSkipsExternalScanner()throws Exception{
  when(configs.getConfigValue(eq("risk.media.review_mode"),eq("AUTO"))).thenReturn("MANUAL");
  var body=new PlayerHomepageRequest();body.setVoiceUrl("/file/voice.mp3");String id=governance.submit(1L,body);
  assertThat(jdbc.queryForObject("SELECT status FROM player_homepage_revision WHERE id=?",String.class,id)).isEqualTo("PENDING_REVIEW");
  verify(configs,never()).getConfigValue(eq("risk.media.endpoint"),anyString());
  mvc.perform(put("/cs/governance/revisions/"+id).with(role("ADMIN",1)).contentType("application/json").content("{\"approved\":true}")).andExpect(jsonPath("$.code").value(200));
 }
 @Test void policyViolationsFreezePlayerAndHideFromOrderIntake(){
  for(int i=0;i<3;i++){var body=new PlayerHomepageRequest();body.setStory("提供外挂服务");governance.submit(1L,body);}
  assertThat(jdbc.queryForObject("SELECT status FROM player WHERE id=1",String.class)).isEqualTo("FROZEN");
  assertThat(jdbc.queryForObject("SELECT is_online FROM player WHERE id=1",Integer.class)).isEqualTo(0);
 }
 @Test void onlySelfCanChangeCustomerServiceShift()throws Exception{
  mvc.perform(put("/cs/governance/shifts/1").with(role("CS",2)).contentType("application/json").content("{\"online\":true}")).andExpect(jsonPath("$.code").value(403));
  mvc.perform(put("/cs/governance/shifts/2").with(role("CS",2)).contentType("application/json").content("{\"online\":true}")).andExpect(jsonPath("$.code").value(200));
 }
 @Test void dedicatedShiftApiLetsCsToggleAndPreventsAdminToggle()throws Exception{
  mvc.perform(get("/cs/shift/status").with(role("CS",2))).andExpect(jsonPath("$.data.role").value("CS")).andExpect(jsonPath("$.data.online").value(false));
  mvc.perform(post("/cs/shift/toggle").with(role("CS",2)).contentType("application/json").content("{\"online\":true}")).andExpect(jsonPath("$.data.online").value(true)).andExpect(jsonPath("$.data.onDutyCs").value(1));
  mvc.perform(post("/cs/shift/toggle").with(role("ADMIN",1)).contentType("application/json").content("{\"online\":true}")).andExpect(jsonPath("$.code").value(403));
 }
 @Test void registrationCannotSkipAgreementOrRequiredAvatar()throws Exception{
  mvc.perform(post("/player/apply").with(role("USER",7)).contentType("application/json").content("{}")).andExpect(jsonPath("$.code").value(400));
  mvc.perform(post("/player/apply").with(role("USER",7)).contentType("application/json").content("{\"privacyAccepted\":true,\"nickname\":\"x\",\"realName\":\"测试\"}")).andExpect(jsonPath("$.code").value(400));
 }
 @Test void customerServiceCanOnlyTakePlayersOffDuty()throws Exception{
  mvc.perform(put("/cs/player/1/online-status").with(role("CS",2)).contentType("application/json").content("{\"online\":true}")).andExpect(jsonPath("$.code").value(403));
  mvc.perform(put("/cs/player/1/online-status").with(role("CS",2)).contentType("application/json").content("{\"online\":false}")).andExpect(jsonPath("$.code").value(200));
  assertThat(jdbc.queryForObject("SELECT is_online FROM player WHERE id=1",Integer.class)).isZero();
 }
 @Test void privacyRequestsCannotBeReadOrApprovedByOtherUsersOrCustomerService()throws Exception{
  mvc.perform(post("/user/privacy/requests").with(role("USER",7)).contentType("application/json").content("{\"kind\":\"ERASE_IDENTITY\",\"note\":\"删除实名\"}")).andExpect(jsonPath("$.code").value(200));
  jdbc.update("INSERT INTO identity_verification(user_id,real_name,id_number_hash,id_number_masked,status) VALUES(7,'测试实名','aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','110***********002X','APPROVED')");
  mvc.perform(get("/user/privacy/requests").with(role("USER",8))).andExpect(jsonPath("$.data").isEmpty());
  String id=jdbc.queryForObject("SELECT id FROM privacy_request WHERE user_id=7",String.class);
  mvc.perform(post("/user/privacy/requests/"+id+"/cancel").with(role("USER",8))).andExpect(jsonPath("$.code").value(404));
  mvc.perform(put("/admin/privacy/requests/"+id).with(role("CS",2)).contentType("application/json").content("{\"approved\":true,\"note\":\"确认\"}")).andExpect(jsonPath("$.code").value(403));
  jdbc.update("UPDATE `user` SET openid='private-openid' WHERE id=7");
  mvc.perform(put("/admin/privacy/requests/"+id).with(role("ADMIN",1)).contentType("application/json").content("{\"approved\":true,\"note\":\"确认删除\"}")).andExpect(jsonPath("$.code").value(200));
  mvc.perform(get("/user/privacy/requests").with(role("USER",7)))
    .andExpect(jsonPath("$.data[0].note").value("删除实名"))
    .andExpect(jsonPath("$.data[0].review_note").value("确认删除"))
    .andExpect(jsonPath("$.data[0].status").value("APPROVED"));
  verify(notifications).send("USER", 7L, "隐私申请已处理", "请在隐私与注销页面查看审核结果。", "PRIVACY_REQUEST", null);
  assertThat(jdbc.queryForObject("SELECT real_name FROM player WHERE id=1",String.class)).isEmpty();
  assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM identity_verification WHERE user_id=7",Long.class)).isZero();
 }
 @Test void accountClosureDelegatesArchiveWithoutDuplicatingWrites()throws Exception{
  jdbc.update("UPDATE `user` SET openid='private-openid',phone='13900000000' WHERE id=7");
  mvc.perform(post("/user/privacy/requests").with(role("USER",7)).contentType("application/json").content("{\"kind\":\"CLOSE_ACCOUNT\"}")).andExpect(jsonPath("$.code").value(200));
  String id=jdbc.queryForObject("SELECT id FROM privacy_request WHERE user_id=7",String.class);
  mvc.perform(put("/admin/privacy/requests/"+id).with(role("ADMIN",1)).contentType("application/json").content("{\"approved\":true,\"note\":\"确认注销\"}")).andExpect(jsonPath("$.code").value(200));
  verify(userManagement).delete(7L);
  assertThat(jdbc.queryForObject("SELECT status FROM privacy_request WHERE id=?",String.class,id)).isEqualTo("APPROVED");
  assertThat(jdbc.queryForObject("SELECT phone FROM `user` WHERE id=7",String.class)).isEqualTo("13900000000");
 }
}
