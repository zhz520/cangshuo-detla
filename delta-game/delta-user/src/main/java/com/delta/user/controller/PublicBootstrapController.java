package com.delta.user.controller;

import com.delta.common.domain.R;
import com.delta.user.dto.PublicBootstrap;
import com.delta.user.service.PublicBootstrapService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/public")
@RequiredArgsConstructor
public class PublicBootstrapController {
    private final PublicBootstrapService bootstrap;

    @GetMapping("/bootstrap")
    public ResponseEntity<R<PublicBootstrap>> bootstrap() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(bootstrap.read()));
    }
}
