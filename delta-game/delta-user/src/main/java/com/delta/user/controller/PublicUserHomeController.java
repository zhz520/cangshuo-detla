package com.delta.user.controller;

import com.delta.common.domain.R;
import com.delta.user.dto.PublicUserHome;
import com.delta.user.service.PublicUserHomeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

@RestController
@RequiredArgsConstructor
@RequestMapping("/app/users")
public class PublicUserHomeController {
    private final PublicUserHomeService users;

    @GetMapping("/{id}/home")
    public ResponseEntity<R<PublicUserHome>> home(@PathVariable String id) {
        Optional<PublicUserHome> result = Optional.empty();
        if (id.matches("[1-9][0-9]{0,18}")) {
            try {
                result = users.find(Long.parseLong(id));
            } catch (NumberFormatException invalidId) {
                // Invalid and unavailable profiles deliberately have the same response.
            }
        }
        if (result.isEmpty()) {
            return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
                    .body(R.fail(404, "用户主页不存在"));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(result.get()));
    }
}
