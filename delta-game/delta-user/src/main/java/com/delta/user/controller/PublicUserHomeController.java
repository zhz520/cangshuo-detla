package com.delta.user.controller;

import com.delta.common.domain.PageQuery;
import com.delta.common.domain.PageResult;
import com.delta.common.domain.R;
import com.delta.user.dto.PublicPlayerCard;
import com.delta.user.dto.PublicUserHome;
import com.delta.user.dto.PublicUserReview;
import com.delta.user.service.PublicUserHomeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;
import java.util.function.LongFunction;

@RestController
@RequiredArgsConstructor
@RequestMapping("/app/users")
public class PublicUserHomeController {
    private final PublicUserHomeService users;

    @GetMapping("/{id}/home")
    public ResponseEntity<R<PublicUserHome>> home(@PathVariable String id) {
        return read(id, users::find);
    }

    @GetMapping("/{id}/reviews")
    public ResponseEntity<R<PageResult<PublicUserReview>>> reviews(@PathVariable String id, PageQuery query) {
        return read(id, key -> users.reviews(key, query));
    }

    @GetMapping("/{id}/follows")
    public ResponseEntity<R<PageResult<PublicPlayerCard>>> follows(@PathVariable String id, PageQuery query) {
        return read(id, key -> users.follows(key, query));
    }

    private static <T> ResponseEntity<R<T>> read(String id, LongFunction<Optional<T>> lookup) {
        long key = 0;
        if (id.matches("[1-9][0-9]{0,18}")) {
            try { key = Long.parseLong(id); } catch (NumberFormatException ignored) { /* unavailable */ }
        }
        var result = key == 0 ? Optional.<T>empty() : lookup.apply(key);
        if (result.isEmpty()) {
            return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).body(R.fail(404, "用户主页不存在"));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(result.get()));
    }
}
