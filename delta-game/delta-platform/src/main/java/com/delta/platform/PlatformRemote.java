package com.delta.platform;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ConcurrentHashMap;

/** 按实例同步授权中心快照，并为独立实例提交经过验签的更新计划。 */
@Service @Slf4j
public class PlatformRemote {
    private final PlatformProperties properties;
    private final PlatformService platform;
    private final ObjectMapper json;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private TenantProperties tenantProperties;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private TenantRegistry tenantRegistry;
    private final Map<String,JsonNode> cachedByScope = new ConcurrentHashMap<>();
    private final Map<String,Long> lastAttempts = new ConcurrentHashMap<>();
    private final Map<String,Long> lastManualAttempts = new ConcurrentHashMap<>();
    private final Map<String,CompletableFuture<Void>> syncInFlight = new ConcurrentHashMap<>();
    private final Map<String,java.util.concurrent.atomic.AtomicBoolean> planningByScope = new ConcurrentHashMap<>();
    @org.springframework.beans.factory.annotation.Autowired
    public PlatformRemote(PlatformProperties properties, PlatformService platform, ObjectMapper json) {
        this(properties,platform,json,Clock.systemUTC());
    }
    PlatformRemote(PlatformProperties properties, PlatformService platform, ObjectMapper json, Clock clock) {
        this.properties=properties;this.platform=platform;this.json=json.copy().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);this.clock=clock;
    }
    private Path path(String name) { return baseDir().resolve(name); }
    private Path baseDir() {
        Path parent=Path.of(properties.getStatePath()).toAbsolutePath().normalize().getParent();
        return sharedMode()?parent.resolve("tenants").resolve(TenantContext.requireId()):parent;
    }
    private boolean sharedMode(){return tenantProperties!=null&&tenantProperties.isEnabled();}
    private String scope(){return sharedMode()?TenantContext.requireId():"default";}
    private JsonNode cached(){return cachedByScope.get(scope());}
    private java.util.concurrent.atomic.AtomicBoolean planning(){return planningByScope.computeIfAbsent(scope(),key->new java.util.concurrent.atomic.AtomicBoolean());}
    private void loadSnapshot() {
        String scope=scope();
        if (cachedByScope.containsKey(scope)) return;
        try {
            var file = path("authority.json");
            if (Files.isRegularFile(file) && Files.size(file) < 2_000_000)
                cachedByScope.put(scope,json.readTree(Files.readString(file)));
        } catch (Exception ignored) { /* No usable cached snapshot. */ }
    }

    public boolean authorityConfigured() {
        return properties.getReportUrl() != null && !properties.getReportUrl().isBlank();
    }

    public synchronized String lastSuccessfulSync() {
        loadSnapshot();
        var cached=cached();
        return cached == null ? null : cached.path("receivedAt").asText(null);
    }

    public synchronized JsonNode status() {
        loadSnapshot();
        var cached=cached();
        String currentVersion=effectiveVersion();
        var result=json.createObjectNode();result.put("currentVersion",currentVersion);result.put("backendVersion",platform.overview().version());result.put("connected",cached!=null);
        result.set("componentVersions",componentVersions());
        var installed=json.createArrayNode();
        try(var files=Files.list(path("installed-plans"))) {for(var file:files.limit(500).toList())if(Files.isRegularFile(file)&&Files.size(file)<500000)for(var item:json.readTree(Files.readString(file)).path("items"))installed.add(item.path("key").asText());}catch(Exception ignored){}
        result.set("installedItems",installed);
        if(cached!=null) { result.set("updates",currentUpdates(cached.path("updates"),currentVersion));result.set("project",project());result.set("lastSync",cached.path("receivedAt")); }
        var job = readUpdateResult();
        if (!job.isMissingNode()) result.set("job", job);
        var installerReady=path("installer-ready");
        boolean installerAvailable=false;
        try { installerAvailable=Files.isRegularFile(installerReady)&&Files.getLastModifiedTime(installerReady).toInstant().isAfter(clock.instant().minusSeconds(45)); }
        catch(Exception ignored) {}
        result.put("installerAvailable",installerAvailable);
        return result;
    }
    /** Read the locally synchronized release catalog without contacting the authority. */
    public synchronized String pendingReleaseVersion() {
        loadSnapshot();
        var cached=cached();
        if (cached == null) return null;
        String latest = null;
        for (var item : currentUpdates(cached.path("updates"), effectiveVersion()).path("releases")) {
            String version = item.path("version").asText();
            if (latest == null || compare(version, latest) > 0) latest = version;
        }
        return latest;
    }
    public synchronized Map<String, JsonNode> commercialModules() {
        loadSnapshot();
        var cached=cached();
        if (cached == null) return Map.of();
        var result = new LinkedHashMap<String, JsonNode>();
        for (var module : cached.path("modules")) {
            String id = module.path("id").asText();
            if (!id.isBlank()) result.put(id, module);
        }
        return result;
    }
    JsonNode verify(JsonNode envelope,String format) throws Exception {
        if(!format.equals(envelope.path("format").asText()))throw new IllegalArgumentException();
        String payload=envelope.path("payload").asText(),sig=envelope.path("signature").asText();
        if(payload.length()>1_500_000||sig.length()>128||!payload.matches("[A-Za-z0-9_-]+")||!sig.matches("[A-Za-z0-9_-]+"))throw new IllegalArgumentException();
        var keyPath=Path.of(properties.getPublicKeyPath());if(Files.size(keyPath)>4096)throw new IllegalArgumentException();
        String pem=Files.readString(keyPath).replace("-----BEGIN PUBLIC KEY-----","").replace("-----END PUBLIC KEY-----","").replaceAll("\\s","");
        var key=KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
        var signature=Signature.getInstance("Ed25519");signature.initVerify(key);signature.update((format+"."+payload).getBytes(StandardCharsets.UTF_8));
        if(!signature.verify(Base64.getUrlDecoder().decode(sig)))throw new IllegalArgumentException();
        var claims=json.readTree(Base64.getUrlDecoder().decode(payload));
        if(!platform.currentCustomerId().equals(claims.path("customerId").asText())
                ||!platform.currentInstanceId().equals(claims.path("instanceId").asText()))throw new IllegalArgumentException();
        if(Instant.parse(claims.path("issuedAt").asText()).isAfter(clock.instant().plusSeconds(300)))throw new IllegalArgumentException();
        return claims;
    }
    private JsonNode componentVersions() {
        try {var file=path("component-versions.json");if(Files.exists(file)&&Files.size(file)<4096)return json.readTree(Files.readString(file));}catch(Exception ignored){}
        String version=platform.overview().version();return json.valueToTree(Map.of("backend",version,"admin",version,"h5",version));
    }
    private String effectiveVersion() {
        var versions=componentVersions();String minimum=null;
        String release=versions.path("release").asText();
        for(String component:List.of("backend","admin","h5")){
            String value=versions.path(component).asText();
            if(value.matches("\\d+\\.\\d+\\.\\d+")&&(minimum==null||compare(value,minimum)<0))minimum=value;
        }
        if(minimum!=null)return minimum;
        if(release.matches("\\d+\\.\\d+\\.\\d+"))return release;
        return platform.overview().version();
    }
    static String latestInstalledRelease(Path directory,ObjectMapper json) {
        String latest=null;
        if(!Files.isDirectory(directory))return null;
        try(var files=Files.list(directory)) {
            for(var file:files.limit(500).toList()) {
                if(!Files.isRegularFile(file)||Files.size(file)>=500000)continue;
                try {String value=json.readTree(Files.readString(file)).path("targetVersion").asText();
                    if(value.matches("\\d+\\.\\d+\\.\\d+")&&(latest==null||compare(value,latest)>0))latest=value;
                }catch(Exception ignored) {}
            }
        }catch(Exception ignored) {}
        return latest;
    }
    /** 更新按制品分别比对已安装版本，避免部分组件已升级时隐藏剩余更新。 */
    JsonNode currentUpdates(JsonNode cached,String currentVersion) {
        if(!cached.isObject())return json.createObjectNode();
        var updates=((com.fasterxml.jackson.databind.node.ObjectNode)cached).deepCopy();
        var applicable=json.createArrayNode();
        JsonNode versions;
        try { versions=componentVersions(); }
        catch(Exception ignored) { versions=json.createObjectNode(); }
        for(var release:cached.path("releases")) {
            String version=release.path("version").asText();
            boolean valid=version.matches("\\d+\\.\\d+\\.\\d+");
            if(!valid)continue;
            boolean pending=false;
            for(var item:release.path("items")) {
                String component=item.path("component").asText();
                String installed=versions.path(component).asText();
                if(component.matches("backend|admin|h5")&&compare(version,installed.matches("\\d+\\.\\d+\\.[0-9]+")?installed:currentVersion)>0){pending=true;break;}
            }
            // Older catalogs without component items still use the overall marker.
            if(!release.path("items").isArray()||release.path("items").isEmpty())pending=compare(version,currentVersion)>0;
            if(pending)applicable.add(release);
        }
        updates.put("currentVersion",currentVersion);updates.set("releases",applicable);updates.put("updateAvailable",!applicable.isEmpty());
        return updates;
    }
    private static int compare(String left,String right){String[] a=left.split("\\."),b=right.split("\\.");try{for(int i=0;i<3;i++){int value=Integer.compare(Integer.parseInt(a[i]),Integer.parseInt(b[i]));if(value!=0)return value;}}catch(Exception ignored){}return 0;}
    public synchronized JsonNode project() {
        if(platform!=null){var stored=platform.remoteProject();if(stored!=null&&!stored.isEmpty())return stored;}
        var cached=cached();
        if(cached==null)status();
        cached=cached();
        if(cached==null)return json.createObjectNode();
        try{return verify(cached.path("project"),"cangshuo-project-v1");}catch(Exception error){return json.createObjectNode();}
    }
    public boolean updating() { return Files.exists(path("updating")); }
    public boolean domainAllowed(String domain) {
        if(properties.getReportUrl()==null||properties.getReportUrl().isBlank())return true;
        var claims=project();if(claims.isEmpty())return false;
        String host=String.valueOf(domain).toLowerCase(Locale.ROOT).replaceFirst(":\\d+$","").replaceFirst("\\.$","");
        for(var allowed:claims.path("allowedDomains")){String name=allowed.asText();if(name.equals(host)||(name.startsWith("*.")&&host.endsWith(name.substring(1))&&host.length()>name.length()-1))return true;}
        return false;
    }
    /** 未接入授权中心时不触发远端停用；已接入时按项目状态、暂停策略和维护截止时间判定。 */
    public boolean suspended() {
        if(properties.getReportUrl()==null||properties.getReportUrl().isBlank())return false;
        var claims=project();
        if(claims.isEmpty()) return true;
        if(!"ACTIVE".equals(claims.path("status").asText()))return true;
        if("PENDING".equals(claims.path("pausePolicy").asText()))return false;
        try{return !"ACTIVE".equals(claims.path("status").asText())||!clock.instant().isBefore(Instant.parse(claims.path("maintenanceUntil").asText()));}catch(Exception error){return true;}
    }
    private JsonNode readUpdateResult() {
        try {
            var file = path("update-result.json");
            if (Files.isRegularFile(file) && Files.size(file) < 65536) {
                var value = json.readTree(Files.readString(file));
                if (value != null) return value;
            }
        } catch (Exception ignored) { /* The updater may be replacing the file. */ }
        return json.missingNode();
    }

    public JsonNode refresh() {
        synchronize(false);
        return status();
    }

    public void syncFeatureMarket() {
        synchronize(true);
    }

    /** 同一租户复用进行中的同步请求；自动与手动触发分别受各自的频率条件约束。 */
    private void synchronize(boolean manual) {
        var payload = authorityConfigured() ? platform.reportPayload() : null;
        if (payload == null) {
            if (manual) throw new BusinessException(409, "当前实例尚未接入授权中心");
            return;
        }

        String scope=scope();
        CompletableFuture<Void> operation;
        boolean start;
        synchronized (this) {
            if (syncInFlight.get(scope) != null) {
                operation = syncInFlight.get(scope);
                start = false;
            } else {
                long now = clock.millis();
                Long lastAttempt=lastAttempts.get(scope);
                Long lastManualAttempt=lastManualAttempts.get(scope);
                if (!manual && lastAttempt != null && now - lastAttempt < 10000) return;
                if (manual && lastManualAttempt != null && now - lastManualAttempt < 3000)
                    throw new BusinessException(429, "同步过于频繁，请稍后再试");
                if (manual) lastManualAttempts.put(scope,now);
                lastAttempts.put(scope,now);
                operation = new CompletableFuture<>();
                syncInFlight.put(scope,operation);
                start = true;
            }
        }
        if (!start) {
            try {
                operation.get();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new BusinessException(503, "授权中心连接已中断");
            } catch (ExecutionException error) {
                if (error.getCause() instanceof BusinessException failure) throw failure;
                throw new BusinessException(503, "授权中心暂时无法连接，保留上次同步结果");
            }
            return;
        }
        try {
            requestSnapshot(payload);
            operation.complete(null);
        } catch (RuntimeException | Error error) {
            operation.completeExceptionally(error);
            throw error;
        } finally {
            synchronized (this) { syncInFlight.remove(scope); }
        }
    }

    /** 先验证并应用项目及授权，再更新商城缓存；缓存写盘失败不撤销已应用的授权。 */
    private void requestSnapshot(PlatformService.ReportPayload payload) {
        try {
            var request=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(payload);
            request.put("version",effectiveVersion());
            request.set("updateResult",readUpdateResult());
            var response=send(properties.getReportUrl(),request);
            var project=verify(response.path("project"),"cangshuo-project-v1");
            var featureEnabled=remoteFeatureEnabled(project);
            var featureStartsAt=remoteFeatureTimes(project,"featureStartsAt");
            var featureExpiresAt=remoteFeatureTimes(project,"featureExpiresAt");
            if ((featureEnabled==null)!=(featureStartsAt==null)||(featureStartsAt==null)!=(featureExpiresAt==null)
                    || featureStartsAt!=null&&(!featureStartsAt.keySet().equals(featureExpiresAt.keySet())
                    || !featureEnabled.keySet().containsAll(featureStartsAt.keySet())))throw new IllegalArgumentException();
            var license=response.hasNonNull("license")
                    ? json.treeToValue(response.path("license"),PlatformLicense.Envelope.class) : null;
            if(license==null&&featureEnabled!=null&&featureEnabled.containsValue(true))
                throw new IllegalArgumentException("feature state requires a valid license");
            platform.applyVerifiedAuthoritySnapshot(license,project,featureEnabled,featureStartsAt,featureExpiresAt);
            ((com.fasterxml.jackson.databind.node.ObjectNode)response).put("receivedAt",clock.instant().toString());
            cachedByScope.put(scope(),response);
            try{atomic(path("authority.json"),json.writeValueAsBytes(response));}
            catch(Exception cacheError){log.warn("授权中心缓存更新失败：{}",cacheError.getClass().getSimpleName());}
        } catch(InterruptedException error){Thread.currentThread().interrupt();throw new BusinessException(503,"授权中心连接已中断");}
        catch(Exception error){log.warn("授权中心同步失败：{}",error.getClass().getSimpleName());throw new BusinessException(503,"授权中心暂时无法连接，保留上次检查结果");}
    }
    static Map<String,Boolean> remoteFeatureEnabled(JsonNode project)throws IllegalArgumentException {
        var values=project.get("featureEnabled");
        if(values==null)return null;
        if(!values.isObject()||values.size()>100)throw new IllegalArgumentException();
        var result=new LinkedHashMap<String,Boolean>();
        var fields=values.fields();
        while(fields.hasNext()) {
            var entry=fields.next();
            if(entry.getKey().length()>100||!entry.getValue().isBoolean())throw new IllegalArgumentException();
            result.put(entry.getKey(),entry.getValue().booleanValue());
        }
        return Map.copyOf(result);
    }
    static Map<String,Instant> remoteFeatureTimes(JsonNode project,String field)throws IllegalArgumentException {
        var values=project.get(field);
        if(values==null)return null;
        if(!values.isObject()||values.size()>100)throw new IllegalArgumentException();
        var result=new LinkedHashMap<String,Instant>();
        var fields=values.fields();
        while(fields.hasNext()) {
            var entry=fields.next();
            if(entry.getKey().length()>100||!entry.getValue().isTextual()||entry.getValue().asText().length()>64)
                throw new IllegalArgumentException();
            try { result.put(entry.getKey(),Instant.parse(entry.getValue().asText())); }
            catch(java.time.format.DateTimeParseException error) { throw new IllegalArgumentException("invalid feature time",error); }
        }
        return Map.copyOf(result);
    }
    private JsonNode send(String target,JsonNode body)throws Exception {
        if(target==null||target.isBlank())throw new IllegalArgumentException();
        var uri=URI.create(target);if(!Set.of("http","https").contains(uri.getScheme()))throw new IllegalArgumentException();
        if("http".equalsIgnoreCase(uri.getScheme())&&!Set.of("127.0.0.1","localhost","::1").contains(uri.getHost()))
            throw new IllegalArgumentException("授权中心必须使用 HTTPS");
        var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(45)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        var response=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build().send(request,HttpResponse.BodyHandlers.ofString());
        if(response.body().length()>2_000_000)throw new IllegalArgumentException();
        var result=json.readTree(response.body());if(response.statusCode()/100!=2)throw new BusinessException(response.statusCode(),result.path("message").asText("授权中心请求失败"));return result;
    }
    /** 共享组禁止实例侧安装；独立实例校验更新计划后只写入执行队列，不在请求内安装。 */
    public JsonNode install(JsonNode selection) {
        if(sharedMode())throw new BusinessException(409,"共享服务组版本由平台统一发布，租户后台不能独立安装后端容器");
        if(!Files.exists(path("installer-ready")))throw new BusinessException(409,"本实例尚未接入更新执行器");
        if(suspended())throw new BusinessException(403,"项目维护期已到期，请先续期");
        var planning=planning();
        if(!planning.compareAndSet(false,true))throw new BusinessException(409,"已有更新计划正在生成");
        try {
            var payload=json.createObjectNode();payload.set("license",json.valueToTree(platform.reportPayload().license()));payload.put("version",effectiveVersion());payload.set("componentVersions",componentVersions());payload.set("selection",selection);
            String target=properties.getReportUrl().replaceFirst("/report$","/update-plan");
            var envelope=send(target,payload);var plan=verify(envelope,"cangshuo-update-v1");
            var pending=path("update-job.json");
            if(Files.exists(pending))throw new BusinessException(409,"已有更新任务正在执行");
            atomic(pending,json.writeValueAsBytes(envelope));
            var result=json.createObjectNode();result.put("id",plan.path("id").asText());result.put("status","QUEUED");atomic(path("update-result.json"),json.writeValueAsBytes(result));return result;
        }catch(BusinessException error){throw error;}catch(InterruptedException error){Thread.currentThread().interrupt();throw new BusinessException(503,"更新请求已中断");}catch(Exception error){throw new BusinessException(503,"更新计划暂不可用，请稍后重试");}finally{planning.set(false);}
    }
    /** 购买由授权中心创建；返回链接前核对签名、当前实例、模块、有效期和跳转目标。 */
    public String checkout(String moduleId) {
        if(moduleId==null||!moduleId.matches("[A-Za-z0-9_-]{1,64}"))throw new BusinessException(400,"功能编号不正确");
        var payload=platform.reportPayload();if(payload==null)throw new BusinessException(403,"维护授权无效，暂时不能购买功能");
        if(properties.getReportUrl()==null||properties.getReportUrl().isBlank())throw new BusinessException(503,"尚未连接授权中心");
        try {
            var request=json.createObjectNode();request.set("license",json.valueToTree(payload.license()));request.put("moduleId",moduleId);request.put("version",effectiveVersion());
            String target=properties.getReportUrl().replaceFirst("/report$","/checkout");
            var response=send(target,request);var claims=verify(response.path("checkout"),"cangshuo-checkout-v1");
            if(!Instant.parse(claims.path("expiresAt").asText()).isAfter(clock.instant()))throw new IllegalArgumentException();
            if(!moduleId.equals(claims.path("moduleId").asText())||!claims.path("amountCents").canConvertToInt()
                    ||claims.path("amountCents").asInt()<1)throw new IllegalArgumentException();
            String checkoutUrl=claims.path("checkoutUrl").asText();
            if(checkoutUrl.isBlank()||checkoutUrl.length()>2048)throw new IllegalArgumentException();
            var checkoutUri=URI.create(checkoutUrl);var authorityUri=URI.create(properties.getReportUrl());
            if(!"https".equalsIgnoreCase(checkoutUri.getScheme())||checkoutUri.getHost()==null
                    ||!checkoutUri.getHost().equalsIgnoreCase(authorityUri.getHost())
                    ||checkoutUri.getPath()==null||!checkoutUri.getPath().matches("/pay/[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException();
            return checkoutUrl;
        } catch(BusinessException error){throw error;}
        catch(InterruptedException error){Thread.currentThread().interrupt();throw new BusinessException(503,"购买请求已中断");}
        catch(Exception error){throw new BusinessException(503,"暂时无法创建功能购买订单，请稍后重试");}
    }
    static void atomic(Path file,byte[] data)throws Exception {Files.createDirectories(file.getParent());var temp=Files.createTempFile(file.getParent(),".authority-",".tmp");try{Files.write(temp,data);Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temp);}}
}
