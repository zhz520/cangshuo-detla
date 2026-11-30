package com.delta.notification.service;

import com.delta.common.exception.BusinessException;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** A per-tenant notification preference, deliberately independent of OAuth login/payment defaults. */
@Service
@RequiredArgsConstructor
public class WechatNotificationSender {
    private final JdbcTemplate jdbc;
    private final SysConfigService configs;

    public record Candidate(String id, String name, String appId) {}
    public record Selection(String mode, String status, String accountId, String appId, List<Candidate> candidates) {
        boolean managed() { return "MANAGED".equals(status); }
        boolean ready() { return managed() || "DIRECT".equals(status) || "LEGACY".equals(status); }
    }
    public record Choice(String mode, String accountId) {}

    public Selection current() {
        var preferences = jdbc.query("SELECT mode,account_id FROM wechat_notice_sender WHERE id=1",
                (rs,n) -> new Choice(rs.getString(1),rs.getString(2)));
        var choice = preferences.isEmpty() ? new Choice("AUTO", "") : preferences.get(0);
        var openCandidates = candidates("OPEN_PLATFORM");
        var directCandidates = candidates("DIRECT");
        var allCandidates = new java.util.ArrayList<Candidate>(openCandidates.size() + directCandidates.size());
        allCandidates.addAll(openCandidates);
        allCandidates.addAll(directCandidates);
        var candidates = List.copyOf(allCandidates);
        if ("DISABLED".equals(choice.mode())) return idle(choice, "DISABLED", candidates);
        if ("MANUAL".equals(choice.mode())) {
            var openMatch = openCandidates.stream().filter(c -> c.id().equals(choice.accountId())).findFirst();
            if (openMatch.isPresent()) return selected(choice, "MANAGED", openMatch.get(), candidates);
            var directMatch = directCandidates.stream().filter(c -> c.id().equals(choice.accountId())).findFirst();
            if (directMatch.isPresent()) return selected(choice, "DIRECT", directMatch.get(), candidates);
            return idle(choice, "UNAVAILABLE", candidates);
        }
        if (!"AUTO".equals(choice.mode())) return idle(choice,"UNAVAILABLE",candidates);
        // Prefer active configured official accounts (single OPEN_PLATFORM > DIRECT) before legacy sys_config fallback.
        if (openCandidates.size() == 1) return selected(choice, "MANAGED", openCandidates.get(0), candidates);
        if (openCandidates.size() > 1) {
            return !directCandidates.isEmpty()
                    ? selected(choice, "DIRECT", directCandidates.get(0), candidates)
                    : idle(choice, "CHOICE_REQUIRED", candidates);
        }
        if (!directCandidates.isEmpty()) return selected(choice, "DIRECT", directCandidates.get(0), candidates);
        String legacy = configs.getConfigValue("wechat.official.app_id","");
        if (legacy != null && !legacy.isBlank() && !java.util.Objects.toString(
                configs.getConfigValue("wechat.official.app_secret",""),"").isBlank() &&
                jdbc.queryForList("SELECT id FROM wechat_mp_account WHERE app_id=? AND enabled=0",String.class,legacy.trim()).isEmpty())
            return new Selection("AUTO","LEGACY","",legacy.trim(),candidates);
        return idle(choice, "UNAVAILABLE", candidates);
    }

    @Transactional
    public Selection choose(Choice choice) {
        if (choice == null || choice.mode() == null || !List.of("AUTO","DISABLED","MANUAL").contains(choice.mode()))
            throw new BusinessException(400,"请选择有效的通知发送模式");
        boolean manual = "MANUAL".equals(choice.mode());
        if (manual && candidates("OPEN_PLATFORM").stream().noneMatch(c -> c.id().equals(choice.accountId()))
                && candidates("DIRECT").stream().noneMatch(c -> c.id().equals(choice.accountId())))
            throw new BusinessException(400,"请选择当前租户已启用的通知公众号");
        if (!manual && choice.accountId() != null && !choice.accountId().isBlank())
            throw new BusinessException(400,"仅指定模式可以设置发送公众号");
        jdbc.update("INSERT INTO wechat_notice_sender(id,mode,account_id) VALUES(1,?,?) " +
                "ON DUPLICATE KEY UPDATE mode=VALUES(mode),account_id=VALUES(account_id)",
                choice.mode(),manual ? choice.accountId() : "");
        return current();
    }
    private List<Candidate> candidates(String mode) {
        return jdbc.query("SELECT id,name,app_id FROM wechat_mp_account WHERE enabled=1 AND account_mode=? " +
                "AND (account_mode<>'DIRECT' OR COALESCE(app_secret_encrypted,'')<>'') ORDER BY is_default DESC,created_at,id",
                (rs,n) -> new Candidate(rs.getString(1),rs.getString(2),rs.getString(3)),mode);
    }
    private static Selection selected(Choice choice,String status,Candidate account,List<Candidate> candidates) {
        return new Selection(choice.mode(),status,account.id(),account.appId(),candidates);
    }
    private static Selection idle(Choice choice,String status,List<Candidate> candidates) {
        return new Selection(choice.mode(),status,choice.accountId(),"",candidates);
    }
}
