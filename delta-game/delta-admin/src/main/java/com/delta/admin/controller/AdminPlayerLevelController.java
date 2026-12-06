package com.delta.admin.controller;

import org.springframework.context.annotation.Import;
import com.delta.admin.service.PlayerLevelMaintenance;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.player.entity.*;
import com.delta.player.service.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@Import(PlayerLevelMaintenance.class)
@RequestMapping("/admin/player-level")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminPlayerLevelController {
    private final PlayerLevelMaintenance commands;

    private final PlayerLevelService levels;
    private final PlayerService players;
    public record LevelRequest(@NotBlank @Size(max=30) String name,
            @NotNull @Min(0) @Max(99999) Integer sortOrder, @NotNull @Min(0) @Max(1) Integer status,
            @Min(0) @Max(1) Integer grabCaptchaRequired,
            @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) java.math.BigDecimal priceIncreaseRate,
            @DecimalMin("0") @DecimalMax("1000000") @Digits(integer=7,fraction=2) java.math.BigDecimal withdrawDepositAmount,
            @Size(max=32) String iconPreset,
            @Size(max=512) String iconUrl) {}
    @GetMapping("/list")
    public R<List<PlayerLevel>> list() { return R.ok(levels.ordered(false)); }
    @PostMapping
    @OpLog(module="player-level",operation="新增打手等级分类")
    public R<PlayerLevel> create(@Valid @RequestBody LevelRequest body) {
        return commands.save(null, body.name(), body.sortOrder(), body.status(), body.grabCaptchaRequired(),
                body.priceIncreaseRate(), body.withdrawDepositAmount(), body.iconPreset(), body.iconUrl());
    }
    @PutMapping("/{id}")
    @OpLog(module="player-level",operation="更新打手等级分类")
    public R<PlayerLevel> update(@PathVariable Integer id,@Valid @RequestBody LevelRequest body) {
        return commands.save(id, body.name(), body.sortOrder(), body.status(), body.grabCaptchaRequired(),
                body.priceIncreaseRate(), body.withdrawDepositAmount(), body.iconPreset(), body.iconUrl());
    }
    @DeleteMapping("/{id}")
    @OpLog(module="player-level",operation="删除打手等级分类")
    public R<Void> delete(@PathVariable Integer id) {
        if(id==1) return R.fail(400,"默认分类可改名或停用，不能删除");
        if(players.count(new LambdaQueryWrapper<Player>().eq(Player::getLevel,id))>0) return R.fail(400,"分类下仍有打手，请先调整其分类或停用分类");
        boolean removed = levels.removeById(id);
        if (removed) levels.removeIcon(id);
        return removed?R.ok():R.fail(404,"分类不存在");
    }
}
