package com.delta.reporting.ops;

import com.delta.common.exception.BusinessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

record OpsPeriod(LocalDate start, LocalDate end, int page, int pageSize) {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    static OpsPeriod of(LocalDate start, LocalDate end, int page, int pageSize) {
        if (end == null) end = LocalDate.now(ZONE);
        if (end.getYear() < 1000 || end.getYear() > 9998)
            throw new BusinessException(400, "无效的结束日期");
        if (start == null) start = end.minusDays(29);
        if (start.getYear() < 1000 || start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= 366)
            throw new BusinessException(400, "日期区间须为1至366天");
        if (page < 1 || pageSize < 1 || pageSize > 100)
            throw new BusinessException(400, "页码须为正数，每页最多100条");
        return new OpsPeriod(start, end, page, pageSize);
    }

    MapSqlParameterSource args() {
        // DATETIME is the business wall clock. TIMESTAMP columns use epoch bounds so their
        // interval is independent of MySQL's session time_zone (FROM_UNIXTIME renders locally).
        var stop = end.plusDays(1);
        return new MapSqlParameterSource().addValue("start", start.atStartOfDay())
                .addValue("end", stop.atStartOfDay())
                .addValue("sEpoch", start.atStartOfDay(ZONE).toEpochSecond())
                .addValue("eEpoch", stop.atStartOfDay(ZONE).toEpochSecond())
                .addValue("offset", (long) (page - 1) * pageSize).addValue("size", pageSize);
    }
}
