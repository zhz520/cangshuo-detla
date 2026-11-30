package com.delta.platform;

import com.delta.common.exception.BusinessException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class PlatformUpdateComponents {
    private record Component(String id, String name, String description) {}
    private static final List<Component> COMPONENTS = List.of(
            new Component("core_platform", "基础业务与安全", "后端、数据库迁移和基础安全修复"),
            new Component("admin_console", "管理后台", "管理员页面与运营配置界面"),
            new Component("mobile_client", "移动端/H5", "用户端、接单员端和客服端页面"),
            new Component("image_rendering", "多比例图片显示", "商品、分类、轮播和聊天图片完整显示"),
            new Component("advanced_income_reports", "收益对比分析", "付费扩展模块与每日汇总导出"));
    private static final Set<String> IDS = COMPONENTS.stream().map(Component::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private PlatformUpdateComponents() {}

    static List<PlatformService.UpdateOption> options(Set<String> selected) {
        return COMPONENTS.stream().map(c -> new PlatformService.UpdateOption(c.id(), c.name(), c.description(),
                selected == null || selected.contains(c.id()))).toList();
    }

    static void validate(List<String> requested) {
        if (requested == null || requested.size() > 20) throw new BusinessException(400, "更新内容选择不正确");
        if (!IDS.containsAll(requested) || new HashSet<>(requested).size() != requested.size())
            throw new BusinessException(400, "更新内容包含未知项目");
    }
}
