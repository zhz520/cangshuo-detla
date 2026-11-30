package com.delta.product.controller;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.product.service.ProductSkuService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class ProductSkuController {
    private final ProductSkuService skus;

    @GetMapping("/app/product/{id}/skus")
    public R<ProductSkuService.Catalog> published(@PathVariable long id,
                                                   jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return R.ok(skus.catalog(id));
    }

    @GetMapping("/product/{id}/skus")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('product.manage')")
    public R<List<ProductSkuService.Sku>> list(@PathVariable long id) {
        return R.ok(skus.manage(id));
    }

    @PutMapping("/product/{id}/skus")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('product.manage')")
    @OpLog(module="product",operation="保存商品规格")
    public R<Void> save(@PathVariable long id,@RequestBody @Valid ProductSkuService.SaveSku input) {
        skus.save(id,input);
        return R.ok();
    }
}
