package com.delta.admin;

import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.chat.service.ChatMembershipViews;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.exception.BusinessException;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomerMembershipReadTest {
    @Test
    void oneBatchUsesOnlyTheActiveTenantsConfigurationAndPayments() {
        var first = tenant(750, true);
        var second = tenant(120, true);
        var disabled = tenant(750, false);
        try (var ds = new TenantRoutingDataSource(Map.of("one", first, "two", second, "disabled", disabled))) {
            var query = new CustomerMembershipQuery(new JdbcTemplate(ds));
            assertThatThrownBy(() -> query.find(List.of(7L))).isInstanceOf(BusinessException.class);
            int firstBefore = first.opens.get(), secondBefore = second.opens.get();
            TenantContext.runAs("one", () -> {
                var tiers = query.find(Arrays.asList(7L, null, 8L, 8L, 9L, 10L, 999L));
                assertThat(tiers).containsOnlyKeys(7L, 8L);
                assertThat(tiers.get(7L).name()).isEqualTo("白银会员");
                assertThat(tiers.get(7L).rank()).isEqualTo(2);
                assertThat(tiers.get(8L).rank()).isEqualTo(1);
                assertThat(tiers.get(7L).minSpend()).isEqualByComparingTo("500");
            });
            assertThat(first.opens.get() - firstBefore).isEqualTo(2); // config + grouped arithmetic (not per customer)
            assertThat(second.opens.get()).isEqualTo(secondBefore);
            TenantContext.runAs("two", () -> assertThat(query.find(List.of(7L)).get(7L).rank()).isEqualTo(1));
            int disabledBefore = disabled.opens.get();
            TenantContext.runAs("disabled", () -> assertThat(query.find(List.of(7L)).isEmpty()).isTrue());
            assertThat(disabled.opens.get() - disabledBefore).isEqualTo(1);
        }
    }

    @Test
    void onlyInvalidDisplayRulesAreOptional() {
        var jdbc = new JdbcTemplate(tenant(750, true));
        var read = new CustomerMembershipQuery(jdbc);
        jdbc.update("INSERT INTO sys_config VALUES('membership.tiers','not-json')");
        assertThat(read.find(List.of(7L))).isEmpty();
        jdbc.execute("DROP TABLE sys_config");
        assertThatThrownBy(() -> read.find(List.of(7L)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void overridesFollowCodesNotPositionsAndFallBackOnDisabledOrRemovedRules() {
        var jdbc = new JdbcTemplate(tenant(0, true));
        var query = new CustomerMembershipQuery(jdbc);
        jdbc.update("UPDATE `user` SET manual_membership_level_id=? WHERE id=7",
                com.delta.common.membership.MembershipTierRules.levelId("GOLD"));
        assertThat(query.find(List.of(7L)).get(7L).code()).isEqualTo("GOLD");
        var config = "[{\"code\":\"NORMAL\",\"name\":\"基础\",\"minSpend\":0,\"discountRate\":1},"
                + "{\"code\":\"GOLD\",\"name\":\"新名字\",\"minSpend\":2,\"discountRate\":0.8,\"enabled\":true}]";
        jdbc.update("INSERT INTO sys_config VALUES('membership.tiers',?)",config);
        assertThat(query.find(List.of(7L)).get(7L).rank()).isEqualTo(2);
        jdbc.update("UPDATE sys_config SET config_value=? WHERE config_key='membership.tiers'",config.replace("true","false"));
        assertThat(query.find(List.of(7L)).get(7L).code()).isEqualTo("NORMAL");
        jdbc.update("UPDATE sys_config SET config_value=? WHERE config_key='membership.tiers'",config.replace("GOLD","SILVER"));
        assertThat(query.find(List.of(7L)).get(7L).code()).isEqualTo("NORMAL");
    }

    @Test
    void chatShowsOnlyTheAuthorizedBuyerAndIgnoresTierInCardPayload() throws Exception {
        var ds = tenant(750, true);
        var jdbc = new JdbcTemplate(ds);
        jdbc.update("UPDATE `user` SET manual_membership_level_id=? WHERE id=7",
                com.delta.common.membership.MembershipTierRules.levelId("GOLD"));
        var views = new ChatMembershipViews(new CustomerMembershipQuery(jdbc), jdbc);
        var viewer = ChatParticipantId.encodePlayer(3);
        var room = room(ChatParticipantId.encodeUser(7), viewer);
        var otherRoom = room(ChatParticipantId.encodeUser(7), ChatParticipantId.encodePlayer(4));
        var userRoom = room(ChatParticipantId.encodeUser(7), ChatParticipantId.encodeUser(8));
        var unrelatedBuyer = room(ChatParticipantId.encodeUser(8), ChatParticipantId.encodePlayer(88));
        int sessionBefore = ds.opens.get();
        views.enrichSessions(List.of(room, otherRoom, userRoom, unrelatedBuyer), viewer);
        assertThat(ds.opens.get() - sessionBefore).isEqualTo(4);
        assertThat(room.getCustomerMembership()).isNotNull();
        assertThat(room.getTargetUserId()).isEqualTo("7");
        views.enrichSessions(List.of(unrelatedBuyer), ChatParticipantId.encodePlayer(88));
        assertThat(unrelatedBuyer.getCustomerMembership()).isNull();
        assertThat(unrelatedBuyer.getTargetUserId()).isNull();
        assertThat(otherRoom.getCustomerMembership()).isNull();
        assertThat(userRoom.getCustomerMembership()).isNull();
        views.enrichSessions(List.of(userRoom), ChatParticipantId.encodeUser(7), false);
        assertThat(userRoom.getTargetUserId()).isNull();
        views.enrichSessions(List.of(userRoom), ChatParticipantId.encodeUser(7), true);
        assertThat(userRoom.getTargetUserId()).isEqualTo("8");
        var guestRoom = room(ChatParticipantId.encodeUser(9), ChatParticipantId.encodeCs(5));
        views.enrichSessions(List.of(guestRoom), ChatParticipantId.encodeCs(5));
        assertThat(guestRoom.getTargetUserId()).isNull();
        assertThat(guestRoom.getCustomerMembership()).isNull();

        var primary = card("21");
        var teammate = card("22");
        var foreignPlayer = card("23");
        var foreignBuyer = card("24");
        var archived = card("25");
        var invalid = card("not-an-id");
        int before = ds.opens.get();
        views.enrichCards(List.of(primary, teammate, foreignPlayer, foreignBuyer, archived, invalid), room, viewer, false);
        assertThat(ds.opens.get() - before).isEqualTo(3); // config + buyer spend + one scoped card batch
        assertThat(primary.getCustomerMembership()).isEqualTo(room.getCustomerMembership());
        assertThat(teammate.getCustomerMembership()).isEqualTo(room.getCustomerMembership());
        assertThat(List.of(foreignPlayer, foreignBuyer, archived, invalid))
                .allSatisfy(message -> assertThat(message.getCustomerMembership()).isNull());

        var mapper = new ObjectMapper();
        var projection = mapper.valueToTree(primary).get("customerMembership");
        assertThat(projection.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "name", "rank", "iconKey", "iconUrl", "iconSize");
        assertThat(projection.get("rank").asInt()).isEqualTo(3);
        assertThat(mapper.readValue("""
                {"type":"ORDER","customerMembership":{"name":"forged","rank":99}}
                """, ChatMessage.class).getCustomerMembership()).isNull();

        var staff = ChatParticipantId.encodeCs(5);
        var support = room(ChatParticipantId.encodeUser(7), staff);
        views.enrichSessions(List.of(support), staff);
        var staffView = mapper.valueToTree(support).get("customerMembership");
        assertThat(staffView.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "code", "name", "minSpend", "discountRate", "rank", "iconKey", "iconUrl", "iconSize");
        var owned = card("21");
        var differentCs = card("22");
        views.enrichCards(List.of(owned, differentCs), support, staff, false);
        assertThat(owned.getCustomerMembership()).isEqualTo(support.getCustomerMembership());
        assertThat(differentCs.getCustomerMembership()).isNull();
        var customerReading = card("21");
        views.enrichCards(List.of(customerReading), support, ChatParticipantId.encodeUser(7), false);
        assertThat(customerReading.getCustomerMembership()).isNull();
    }

    private static ChatSession room(long a, long b) {
        var room = new ChatSession();
        room.setId1(a);
        room.setId2(b);
        return room;
    }

    private static ChatMessage card(String id) {
        var card = new ChatMessage();
        card.setType("ORDER");
        card.setContent("{\"id\":\"" + id + "\",\"customerMembership\":{\"name\":\"forged\"}}");
        return card;
    }

    private static CountingDataSource tenant(int payment, boolean enabled) {
        var ds = new CountingDataSource();
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE sys_config(config_key VARCHAR(32), config_value VARCHAR(255))");
        jdbc.update("INSERT INTO sys_config VALUES('membership.enabled', ?)", String.valueOf(enabled));
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,manual_membership_level_id BIGINT, deleted INT, is_guest INT, status INT DEFAULT 1)");
        jdbc.execute("INSERT INTO `user`(id,deleted,is_guest) VALUES(7,0,0),(8,0,0),(9,0,1),(10,1,0)");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY, user_id BIGINT, player_id BIGINT, cs_id BIGINT, deleted INT, status VARCHAR(20) DEFAULT 'ACCEPTED')");
        jdbc.execute("INSERT INTO `order`(id,user_id,player_id,cs_id,deleted) VALUES(21,7,3,5,0),(22,7,4,6,0),(23,7,4,NULL,0),(24,8,3,NULL,0),(25,7,3,NULL,1)");
        jdbc.execute("CREATE TABLE order_player(order_id BIGINT, player_id BIGINT, role VARCHAR(16), status VARCHAR(16))");
        jdbc.execute("INSERT INTO order_player VALUES(22,3,'TEAMMATE','ACCEPTED'),(23,3,'TEAMMATE','INVITED')");
        jdbc.execute("CREATE TABLE payment(order_id BIGINT, biz_type VARCHAR(20), amount DECIMAL(16,2), refund_amount DECIMAL(16,2), status VARCHAR(16))");
        jdbc.update("INSERT INTO payment VALUES(21,'ORDER',?,100,'REFUNDED'),(21,'ORDER',5000,0,'PENDING'),(21,'PLAYER_REWARD',5000,0,'PAID')", payment);
        return ds;
    }

    private static class CountingDataSource extends DriverManagerDataSource {
        private final AtomicInteger opens = new AtomicInteger();
        CountingDataSource() {
            super("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        }
        @Override public Connection getConnection() throws SQLException {
            opens.incrementAndGet();
            return super.getConnection();
        }
    }
}
