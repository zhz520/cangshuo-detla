package com.delta.platform;
import com.delta.common.domain.R;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController @RequiredArgsConstructor
public class ProjectStatusController {
    private final PlatformRemote remote;
    private final com.delta.common.maintenance.MaintenanceState maintenance;
    /** 合并本地维护开关与授权中心停用状态，安装进行中用独立标志返回。 */
    @GetMapping("/system/maintenance/status")
    public R<Map<String,Boolean>> status(){return R.ok(Map.of("suspended",!maintenance.isEnabled() || remote.suspended(),"updating",remote.updating()));}
}
