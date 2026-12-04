package com.delta.reporting.ops;

import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** One tenant-routed, consistent read snapshot for totals, ranking and page, even during refunds. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
public class OpsAnalyticsService {
    private final NamedParameterJdbcTemplate db;
    private static final Pattern DOCUMENT = Pattern.compile("(?<![0-9])[0-9]{17}[0-9Xx](?![0-9])|(?<![0-9])[0-9]{15}(?![0-9])");

    public OpsAnalyticsService(JdbcTemplate jdbc) {
        db = new NamedParameterJdbcTemplate(jdbc);
    }

    /** 在同一只读快照中按筛选日期汇总客户交易，并返回分页数据。 */
    public Map<String,Object> customers(LocalDate start, LocalDate end, int page, int pageSize, String granularity) {
        var period = OpsPeriod.of(start,end,page,pageSize);
        if (!"day".equalsIgnoreCase(granularity) && !"week".equalsIgnoreCase(granularity))
            throw new BusinessException(400,"趋势粒度须为 day 或 week");
        return CustomerReport.read(db,period,"week".equalsIgnoreCase(granularity));
    }

    public Map<String,Object> coupons(LocalDate start, LocalDate end, int page, int pageSize, Long templateId) {
        var period = OpsPeriod.of(start,end,page,pageSize);
        if (templateId!=null && templateId<=0) throw new BusinessException(400,"无效的券模板");
        return CouponReport.read(db,period,templateId);
    }

    /** 在同一只读快照中读取售后汇总和明细排序，避免数据在同次响应中错位。 */
    public Map<String,Object> refunds(LocalDate start, LocalDate end, int page, int pageSize, String sort) {
        var period = OpsPeriod.of(start,end,page,pageSize);
        if (!"rate".equalsIgnoreCase(sort) && !"count".equalsIgnoreCase(sort))
            throw new BusinessException(400,"退款商品排序须为 count 或 rate");
        return RefundReport.read(db,period,"rate".equalsIgnoreCase(sort));
    }

    static Map<String,Object> header(OpsPeriod period,Map<String,Object> summary,Object total) {
        var result = new LinkedHashMap<String,Object>();
        result.put("timezone",OpsPeriod.ZONE.getId());
        result.put("startDate",period.start()); result.put("endDate",period.end());
        result.put("page",period.page()); result.put("pageSize",period.pageSize());
        result.put("summary",summary); result.put("total",total);
        return result;
    }

    static void rate(Map<String,Object> row,String key,String numerator,String denominator) {
        row.put(key,percent(row.get(numerator),row.get(denominator)));
    }

    static BigDecimal percent(Object n,Object d) {
        var denominator = new BigDecimal(d.toString());
        return denominator.signum()==0 ? null : new BigDecimal(n.toString()).movePointRight(2)
                .divide(denominator,2,RoundingMode.HALF_UP);
    }

    static void sanitize(List<Map<String,Object>> rows,String key) {
        for (var row : rows) {
            var raw=(String)row.get(key);
            if(raw!=null) row.put(key,BuyerPrivacy.maskPhone(DOCUMENT.matcher(raw).replaceAll("****")));
        }
    }
}
