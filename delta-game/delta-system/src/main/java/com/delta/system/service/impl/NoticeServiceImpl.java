package com.delta.system.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.system.entity.Notice;
import com.delta.system.mapper.NoticeMapper;
import com.delta.system.service.NoticeService;
import org.springframework.stereotype.Service;

@Service
@lombok.RequiredArgsConstructor
public class NoticeServiceImpl extends ServiceImpl<NoticeMapper, Notice> implements NoticeService {
    private final ApplicationEventPublisher mediaEvents;

    @Override
    @Transactional
    public void updateWithMedia(Notice notice) {
        var before = image(getById(notice.getId()));
        if (updateById(notice) && !before.isEmpty())
            PublicImageEvents.detached(mediaEvents, before, image(getById(notice.getId())));
    }

    @Override
    @Transactional
    public void deleteWithMedia(Long id) {
        var before = image(getById(id));
        if (removeById(id)) PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
    }

    private static java.util.List<String> image(Notice row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getContent());
    }
}
