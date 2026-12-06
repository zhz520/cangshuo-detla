package com.delta.product.controller;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.product.service.ProductAddonService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class ProductAddonController {
    private final ProductAddonService addons;

    @GetMapping("/app/product/{id}/addons")
    public R<List<ProductAddonService.PublishedAddon>> published(@PathVariable long id,
                                                                 jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(addons.published(id));
    }

    @GetMapping("/product/{id}/addons")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('product.manage')")
    public R<List<ProductAddonService.Addon>> list(@PathVariable long id) {
        return R.ok(addons.manage(id));
    }

    @PutMapping("/product/{id}/addons")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('product.manage')")
    @OpLog(module = "product", operation = "保存商品附加服务")
    public R<Void> save(@PathVariable long id, @RequestBody @Valid ProductAddonService.SaveAddon input) {
        addons.save(id, input);
        return R.ok();
    }

    @DeleteMapping("/product/{id}/addons/{addonId}")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('product.manage')")
    @OpLog(module = "product", operation = "删除商品附加服务")
    public R<Void> delete(@PathVariable long id, @PathVariable long addonId, @RequestParam @Positive long revision) {
        addons.delete(id, addonId, revision);
        return R.ok();
    }
}
