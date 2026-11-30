package com.delta.player.controller;

import org.springframework.context.annotation.Import;
import com.delta.player.service.PlayerEnrollmentCommands;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.utils.ImageListUtils;
import com.delta.player.dto.PlayerProfileVO;
import com.delta.player.dto.PlayerHomepageRequest;
import com.delta.player.dto.PublicPlayerVO;
import com.delta.player.service.PlayerLevelService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import com.delta.player.entity.Player;
import com.delta.player.entity.PlayerWallet;
import com.delta.player.service.PlayerService;
import com.delta.player.service.PlayerWalletService;
import com.delta.pay.service.PaymentService;
import com.delta.user.entity.User;
import com.delta.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@Import(PlayerEnrollmentCommands.class)
@RequestMapping("/player")
@RequiredArgsConstructor
public class PlayerController {
    private final PlayerEnrollmentCommands commands;

    private final PlayerService playerService;
    private final com.delta.player.service.PlayerGovernanceService governance;
    private final PlayerLevelService levelService;
    private final PlayerWalletService playerWalletService;
    private final UserService userService;
    private final PaymentService paymentService;

    @GetMapping("/profile")
    public R<PlayerProfileVO> profile() {
        Long playerId = SecurityUtils.getUserId();
        Player player = playerService.getById(playerId);
        if (player == null) return R.fail(1002, "打手记录不存在");
        PlayerWallet wallet = playerWalletService.getByPlayerId(playerId);
        PlayerProfileVO vo = new PlayerProfileVO();
        vo.setId(player.getId());
        vo.setNickname(player.getNickname());
        vo.setAvatar(player.getAvatar());
        vo.setRealName(player.getRealName());
        vo.setPhone(player.getPhone());
        vo.setStatus(player.getStatus());
        vo.setGameLevel(player.getGameLevel());
        vo.setLevel(player.getLevel());
        vo.setIntroduction(player.getIntroduction());
        vo.setLevelName(levelService.name(player.getLevel()));
        vo.setCoverImage(player.getCoverImage());
        vo.setAlbumImages(PublicPlayerVO.from(player).getAlbumImages());
        vo.setStory(player.getStory());
        vo.setVoiceUrl(player.getVoiceUrl());
        vo.setVoiceDuration(player.getVoiceDuration());
        vo.setAvgRating(player.getAvgRating());
        vo.setOrderCount(player.getOrderCount());
        vo.setCompleteRate(player.getCompleteRate());
        vo.setIsOnline(player.getIsOnline());
        if (wallet != null) {
            vo.setBalance(wallet.getBalance());
            vo.setTotalIncome(wallet.getTotalIncome());
        }
        return R.ok(vo);
    }

    @PutMapping("/profile")
    public R<Void> updateProfile(@RequestBody Player player) {
        if (player.getIntroduction() != null && player.getIntroduction().length() > 1000) return R.fail("个人简介不能超过1000字");
        Player update = new Player();
        update.setId(SecurityUtils.getUserId());
        // Public avatar changes go through the reviewed homepage endpoint.
        // Real identity is maintained by staff and privacy requests, not the public editor.
        update.setSkillTags(player.getSkillTags());
        update.setGameLevel(player.getGameLevel());
        if (player.getProofImages() != null) update.setProofImages(ImageListUtils.normalizeLocal(player.getProofImages(), 4));
        update.setServiceTypes(player.getServiceTypes());
        // Public introduction changes go through the reviewed homepage endpoint.
        playerService.updateById(update);
        return R.ok();
    }

    @PutMapping("/homepage")
    @PreAuthorize("hasRole('PLAYER')")
    public R<Void> updateHomepage(@Valid @RequestBody PlayerHomepageRequest body) {
        Long id=SecurityUtils.getUserId();
        if(playerService.getById(id)==null) return R.fail(404,"打手不存在");
        governance.submit(id,body);return R.ok();
    }

    @PostMapping("/apply")
    public R<Void> apply(@RequestBody Player player) {
        return commands.apply(player);
    }

    /** Read-only application lookup for a normal user before switching to a player token. */
    @GetMapping("/apply/status")
    public R<Map<String, Object>> applicationStatus() {
        User applicant = userService.getById(SecurityUtils.getUserId());
        if (applicant == null) return R.fail(404, "用户不存在");
        Player existing = applicant.getOpenid() == null || applicant.getOpenid().isBlank()
                ? null : playerService.getByOpenid(applicant.getOpenid());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("registered", existing != null);
        if (commands.enrollmentRequiresDeposit()) {
            BigDecimal required = paymentService.playerDepositRequiredAmount(applicant.getId());
            result.put("depositSatisfied", required.signum() <= 0
                    || paymentService.playerDepositPaidAmount(applicant.getId()).compareTo(required) >= 0);
        }
        if (existing != null) {
            result.put("status", existing.getStatus());
            result.put("rejectReason", existing.getRejectReason());
        }
        return R.ok(result);
    }

    @com.delta.common.annotation.OpLog(module="shift",operation="打手自主上下班")
    @PostMapping("/online-status")
    public R<Void> toggleOnlineStatus(@RequestParam("online") Boolean online) {
        return commands.toggleOnlineStatus(online);
    }
}
