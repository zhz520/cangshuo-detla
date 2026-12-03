package com.delta.system.controller;

import com.delta.common.file.service.PublicImageEvents;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.system.entity.Notice;
import com.delta.system.service.NoticeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/system/notice")
@RequiredArgsConstructor
public class NoticeController {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final NoticeService noticeService;

    @GetMapping("/list")
    public R<Page<Notice>> list(PageQuery query, @RequestParam(value = "type", required = false) String type) {
        LambdaQueryWrapper<Notice> wrapper = new LambdaQueryWrapper<Notice>()
                .eq(type != null, Notice::getType, type)
                .orderByAsc(Notice::getSortOrder);
        return R.ok(noticeService.page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper));
    }

    @GetMapping("/active")
    public R<List<Notice>> active() {
        return R.ok(noticeService.list(new LambdaQueryWrapper<Notice>()
                .eq(Notice::getStatus, 1).orderByAsc(Notice::getSortOrder)));
    }

    @OpLog(module = "system", operation = "新增公告")
    @PostMapping
    public R<Void> add(@RequestBody Notice notice) { noticeService.save(notice); return R.ok(); }

    @OpLog(module = "system", operation = "编辑公告")
    @org.springframework.transaction.annotation.Transactional
    @PutMapping
    public R<Void> update(@RequestBody Notice notice) {
        var before = image(noticeService.getById(notice.getId()));
        if (noticeService.updateById(notice) && !before.isEmpty())
            PublicImageEvents.detached(mediaEvents, before, image(noticeService.getById(notice.getId())));
        return R.ok();
    }

    @OpLog(module = "system", operation = "删除公告")
    @org.springframework.transaction.annotation.Transactional
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        var before = image(noticeService.getById(id));
        if (noticeService.removeById(id)) PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
        return R.ok();
    }

    private static java.util.List<String> image(Notice row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getContent());
    }

}
