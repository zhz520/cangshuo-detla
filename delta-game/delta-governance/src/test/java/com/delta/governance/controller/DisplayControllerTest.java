package com.delta.governance.controller;

import com.delta.governance.controller.DisplayController;
import com.delta.governance.service.DisplayService;
import com.delta.system.service.SysConfigService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DisplayControllerTest {
    JdbcTemplate jdbc;
    SysConfigService configs;
    DisplayController controller;

    @BeforeEach
    void setup() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:display-" + UUID.randomUUID() + ";MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,manual_membership_level_id BIGINT,nickname VARCHAR(64),avatar VARCHAR(512),is_guest INT,deleted INT DEFAULT 0,status INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT,product_name VARCHAR(128),status VARCHAR(32),created_at TIMESTAMP,product_id BIGINT DEFAULT 9,deleted INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE product(id BIGINT PRIMARY KEY,status INT,deleted INT DEFAULT 0)");
        jdbc.update("INSERT INTO product(id,status) VALUES (9,1)");
        jdbc.execute("CREATE TABLE payment(id BIGINT PRIMARY KEY,order_id BIGINT,status VARCHAR(32),amount DECIMAL(12,2),refund_amount DECIMAL(12,2),paid_at TIMESTAMP,user_id BIGINT,biz_type VARCHAR(20) DEFAULT 'ORDER')");
        jdbc.execute("CREATE TABLE display_privacy(user_id BIGINT PRIMARY KEY,spend_rank_visible INT,purchase_feed_consent INT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE sys_config(config_key VARCHAR(64), config_value VARCHAR(255))");
        configs = mock(SysConfigService.class);
        controller = new DisplayController(new DisplayService(jdbc, configs, new com.delta.common.membership.CustomerMembershipQuery(jdbc)));
    }

    @Test
    void rankingDefaultsToPublicProfileAndMasksWhenUserDowngrades() {
        jdbc.update("INSERT INTO `user`(id,nickname,avatar,is_guest) VALUES(1,'小明','',0),(2,'小红','',0)");
        jdbc.update("INSERT INTO `order`(id,user_id,product_name,status,created_at) VALUES(10,1,'陪玩','PAID',CURRENT_TIMESTAMP),(11,2,'陪玩','PAID',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO payment(id,order_id,status,amount,refund_amount,paid_at) VALUES(1,10,'PAID',100,20,CURRENT_TIMESTAMP),(2,11,'PAID',50,0,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO payment(id,order_id,status,amount,refund_amount,paid_at,biz_type) VALUES(3,11,'PAID',500,0,CURRENT_TIMESTAMP,'PLAYER_REWARD')");
        jdbc.update("INSERT INTO display_privacy VALUES(2,1,1,CURRENT_TIMESTAMP)");
        when(configs.getConfigValue("display.spend_rank.enabled", "false")).thenReturn("true");

        var result = controller.spending(20).getData();

        assertThat(result.get("enabled")).isEqualTo(true);
        var items = (java.util.List<?>) result.get("items");
        assertThat(items).hasSize(2);
        var first = (java.util.Map<?, ?>) items.get(0);
        assertThat(first.get("nickname")).isEqualTo("小明");
        assertThat(first.get("anonymous")).isEqualTo(false);
        assertThat(first.get("userId")).isEqualTo("1");
        assertThat(first.get("spend")).isEqualTo(new java.math.BigDecimal("80.00"));
        var second = (java.util.Map<?, ?>) items.get(1);
        assertThat(second.get("nickname")).isEqualTo("小**");
        assertThat(second.keySet().stream().map(String::valueOf))
                .containsExactlyInAnyOrder("nickname", "spend", "anonymous");

        var privacy = new com.delta.governance.service.DisplayPrivacyService(jdbc);
        privacy.update(1L, java.util.Map.of("spendRankPublicProfile", false));
        var downgraded = (java.util.Map<?, ?>) ((java.util.List<?>) controller.spending(20).getData().get("items")).get(0);
        assertThat(downgraded.keySet().stream().map(String::valueOf))
                .containsExactlyInAnyOrder("nickname", "spend", "anonymous");
        privacy.update(1L, java.util.Map.of("spendRankVisible", false));
        assertThat((java.util.List<?>) controller.spending(20).getData().get("items")).hasSize(1);
    }

    @Test
    void onlyExplicitProfileConsentLinksAnActiveAccount() {
        jdbc.update("INSERT INTO sys_config VALUES('membership.enabled','true')");
        jdbc.update("INSERT INTO `user`(id,nickname,avatar,is_guest) VALUES(9007199254740993,'小明','/file/.private/a.png',0)");
        jdbc.update("INSERT INTO `order`(id,user_id,product_name,status,created_at) VALUES(10,9007199254740993,'陪玩','PAID',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO payment(id,order_id,status,amount,refund_amount,paid_at) VALUES(1,10,'PAID',100,20,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO display_privacy VALUES(9007199254740993,2,0,CURRENT_TIMESTAMP)");
        when(configs.getConfigValue("display.spend_rank.enabled", "false")).thenReturn("true");
        var row = (java.util.Map<?,?>) ((java.util.List<?>) controller.spending(20).getData().get("items")).get(0);
        assertThat(row.get("userId")).isEqualTo("9007199254740993");
        assertThat(row.get("anonymous")).isEqualTo(false);
        assertThat(row.get("nickname")).isEqualTo("小明");
        assertThat(row.get("avatar")).isNull();
        assertThat(row.get("customerMembership")).isInstanceOf(com.delta.common.membership.CustomerMembership.PublicBadge.class);
        jdbc.update("UPDATE `user` SET status=0");
        assertThat((java.util.List<?>) controller.spending(20).getData().get("items")).isEmpty();
    }

    @Test
    void disabledFeedReturnsNoData() {
        when(configs.getConfigValue("display.purchase_feed.enabled", "false")).thenReturn("false");
        var result = controller.feed(20).getData();
        assertThat(result.enabled()).isFalse();
        assertThat(result.items()).isEmpty();
    }

    @Test
    void rankingHonorsTheUsersOptOut() {
        jdbc.update("INSERT INTO `user`(id,nickname,avatar,is_guest) VALUES(1,'小明','',0),(2,'小红','',0)");
        jdbc.update("INSERT INTO `order`(id,user_id,product_name,status,created_at) VALUES(10,1,'陪玩','PAID',CURRENT_TIMESTAMP),(11,2,'陪玩','PAID',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO payment(id,order_id,status,amount,refund_amount,paid_at) VALUES(1,10,'PAID',100,0,CURRENT_TIMESTAMP),(2,11,'PAID',50,0,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO display_privacy VALUES(1,0,0,CURRENT_TIMESTAMP)");
        when(configs.getConfigValue("display.spend_rank.enabled", "false")).thenReturn("true");

        var items = (java.util.List<?>) controller.spending(20).getData().get("items");

        assertThat(items).hasSize(1);
        assertThat(((java.util.Map<?,?>) items.get(0)).get("nickname")).isEqualTo("小红");
    }

    @Test
    void purchaseFeedUsesPaidOrdersAndHonorsPrivacyAndAvailableProducts() {
        var time = java.time.LocalDateTime.now().minusMinutes(3).withSecond(48).withNano(0);
        String image = "/file/2026/10/24/ab2defab2defab2defab2defab2defab.png";
        jdbc.update("INSERT INTO `user`(id,nickname,avatar,is_guest) VALUES (2,'小红',?,0)", image);
        jdbc.update("INSERT INTO `order`(id,user_id,product_name,status,created_at) VALUES(11,2,'陪玩','PAID',?)", time.minusDays(2));
        // Use a product ID larger than Number.MAX_SAFE_INTEGER; do not round the link in JavaScript.
        jdbc.update("UPDATE product SET id=9007199254740993");
        jdbc.update("UPDATE `order` SET product_id=9007199254740993");
        jdbc.update("INSERT INTO payment(id,order_id,user_id,status,amount,paid_at) VALUES(1,11,2,'PAID',27,?)", time);
        when(configs.getConfigValue("display.purchase_feed.enabled", "false")).thenReturn("true");
        // No privacy row: show masked text only.

        var items = controller.feed(20).getData().items();
        assertThat(items).hasSize(1);
        var json = new com.fasterxml.jackson.databind.ObjectMapper().<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(items.get(0));
        assertThat(json.properties()).extracting(java.util.Map.Entry::getKey)
                .containsExactlyInAnyOrder("productId", "product_name", "nickname", "purchasedAtMs");
        assertThat(json.path("nickname").textValue()).isEqualTo("小**");
        assertThat(json.path("productId").textValue()).isEqualTo("9007199254740993");
        assertThat(json.path("product_name").textValue()).isEqualTo("陪玩");
        assertThat(json.path("purchasedAtMs").longValue()).isEqualTo(time.withSecond(0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
        jdbc.update("UPDATE `user` SET nickname=?,avatar='/file/.private/private.png'", "1" + "38" + "0000" + "0000");
        assertThat(controller.feed(20).getData().items().get(0).nickname()).isEqualTo("匿名玩家");

        jdbc.update("INSERT INTO display_privacy VALUES(2,2,0,CURRENT_TIMESTAMP)");
        assertThat(controller.feed(20).getData().items()).isEmpty();
        jdbc.update("UPDATE display_privacy SET purchase_feed_consent=1");
        jdbc.update("DELETE FROM payment");
        jdbc.update("UPDATE `user` SET is_guest=1,nickname='不应展示'");
        assertThat(controller.feed(20).getData().items()).singleElement().satisfies(row ->
                assertThat(row.nickname()).isEqualTo("匿名玩家"));
        for (String[] condition : new String[][]{
                {"`user`", "status=0", "status=1"}, {"`user`", "deleted=1", "deleted=0"},
                {"product", "status=0", "status=1"}, {"product", "deleted=1", "deleted=0"},
                {"`order`", "deleted=1", "deleted=0"}, {"`order`", "status='CANCELLED'", "status='PAID'"}}) {
            jdbc.update("UPDATE " + condition[0] + " SET " + condition[1]);
            assertThat(controller.feed(20).getData().items()).as(condition[1]).isEmpty();
            jdbc.update("UPDATE " + condition[0] + " SET " + condition[2]);
        }
        jdbc.update("UPDATE `order` SET created_at=?", time.minusDays(31));
        assertThat(controller.feed(20).getData().items()).isEmpty();
        for(int id=20;id<42;id++)
            jdbc.update("INSERT INTO `order`(id,user_id,product_id,product_name,status,created_at) VALUES(?,2,9007199254740993,?,'CONFIRMED',?)",id,"商品"+id,time.minusDays(29));
        assertThat(controller.feed(100).getData().items()).hasSize(20);
        assertThat(controller.feed(1).getData().items().get(0).productName()).isEqualTo("商品41");
    }
}
