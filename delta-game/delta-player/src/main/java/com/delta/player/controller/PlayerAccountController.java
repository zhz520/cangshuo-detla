package com.delta.player.controller;

import org.springframework.context.annotation.Import;
import com.delta.player.service.PlayerPayoutAccounts;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.player.entity.PlayerAccount;
import com.delta.player.service.PlayerAccountService;
import com.delta.player.service.PlayerIdentityNameService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@Import(PlayerPayoutAccounts.class)
@RequestMapping("/player/account")
@RequiredArgsConstructor
public class PlayerAccountController {
    private final PlayerPayoutAccounts commands;

    private final PlayerAccountService playerAccountService;
    private final PlayerIdentityNameService identityNames;

    @GetMapping({"" , "/list"})
    public R<List<PlayerAccount>> list() {
        Long playerId=SecurityUtils.getUserId();
        String realName="";
        try { realName=identityNames.resolve(playerId).name(); } catch (com.delta.common.exception.BusinessException ignored) {}
        List<PlayerAccount> accounts=playerAccountService.list(
                new LambdaQueryWrapper<PlayerAccount>().eq(PlayerAccount::getPlayerId, playerId));
        for(PlayerAccount account:accounts)account.setIdentityMatched(PlayerIdentityNameService.matches(realName,account.getAccountName()));
        return R.ok(accounts);
    }

    @PostMapping
    public R<Void> add(@RequestBody PlayerAccount account) {
        return commands.add(account);
    }

    @PutMapping
    public R<Void> update(@RequestBody PlayerAccount account) {
        return commands.update(account);
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        return commands.delete(id);
    }

}
