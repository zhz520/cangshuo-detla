package com.delta.notification.service;

import com.delta.common.file.service.FileService;
import com.delta.user.entity.User;
import com.delta.user.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 微信用户资料（昵称 + 头像转存本站）同步器。
 * 仅允许从微信官方 qlogo.cn 域名安全拉取头像，校验图片魔数后通过 FileService 原子转存至当前租户目录；
 * 且只在账号未自定义昵称/头像时填充，绝不覆盖用户主动修改过的资料。
 */
@Slf4j
@Service
public class WechatProfileSyncService {
    public record WechatProfile(String openid, String unionid, String nickname, String headimgurl) {}

    private static final int MAX_AVATAR_BYTES = 2 * 1024 * 1024;
    private static final Pattern ALLOWED_HOST = Pattern.compile("^(?:thirdwx|wx|[a-z0-9-]+)\\.qlogo\\.cn$");
    private static final Pattern DEFAULT_NICKNAME = Pattern.compile("^(?:用户\\d{4,}|微信用户|游客[\\w-]*)$");

    private final JdbcTemplate jdbc;
    private final UserService users;
    private final FileService files;
    private final HttpClient http;

    @Autowired
    public WechatProfileSyncService(JdbcTemplate jdbc, UserService users,
                                    @Autowired(required = false) FileService files) {
        this(jdbc, users, files, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    WechatProfileSyncService(JdbcTemplate jdbc, UserService users, FileService files, HttpClient http) {
        this.jdbc = jdbc;
        this.users = users;
        this.files = files;
        this.http = http;
    }

    /** 非破坏性同步：仅当昵称为默认占位或头像为空/默认占位时填充，任何外部失败均静默降级不阻断登录。 */
    public void applyIfEligible(Long userId, String nickname, String headimgurl) {
        if (userId == null) return;
        String cleanNick = sanitizeNickname(nickname);
        String cleanUrl = sanitizeAvatarUrl(headimgurl);
        if (cleanNick.isEmpty() && cleanUrl.isEmpty()) return;

        User current = users.getById(userId);
        if (current == null || Integer.valueOf(1).equals(current.getIsGuest())) return;

        String nextNick = shouldFillNickname(current.getNickname()) ? cleanNick : "";
        String nextAvatar = "";
        if (!cleanUrl.isEmpty() && shouldFillAvatar(current.getAvatar())) {
            nextAvatar = downloadAndStoreAvatar(cleanUrl);
        }
        if (nextNick.isEmpty() && nextAvatar.isEmpty()) return;

        if (!nextNick.isEmpty() && !nextAvatar.isEmpty()) {
            jdbc.update("UPDATE `user` SET nickname=?, avatar=? WHERE id=? AND deleted=0", nextNick, nextAvatar, userId);
        } else if (!nextNick.isEmpty()) {
            jdbc.update("UPDATE `user` SET nickname=? WHERE id=? AND deleted=0", nextNick, userId);
        } else {
            jdbc.update("UPDATE `user` SET avatar=? WHERE id=? AND deleted=0", nextAvatar, userId);
        }
    }

    String downloadAndStoreAvatar(String httpsUrl) {
        if (files == null || httpsUrl == null || httpsUrl.isBlank()) return "";
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(httpsUrl))
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() != 200) return "";
            byte[] body = resp.body();
            if (body == null || body.length < 16 || body.length > MAX_AVATAR_BYTES) return "";
            String ext = sniffImageExtension(body);
            if (ext == null) return "";
            String stored = files.uploadImageBytes(body, "wx-avatar." + ext);
            if (stored == null || stored.isBlank()) return "";
            int idx = stored.indexOf("/file/");
            return idx >= 0 ? stored.substring(idx) : (stored.startsWith("/upload/") ? stored : "");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "";
        } catch (Exception ex) {
            log.debug("微信头像本地转存跳过: reason={}", ex.getClass().getSimpleName());
            return "";
        }
    }

    static boolean shouldFillNickname(String existing) {
        if (existing == null || existing.isBlank()) return true;
        return DEFAULT_NICKNAME.matcher(existing.trim()).matches();
    }

    static boolean shouldFillAvatar(String existing) {
        if (existing == null || existing.isBlank()) return true;
        String trimmed = existing.trim();
        return trimmed.startsWith("/static/default-avatar") || trimmed.equals("default-avatar.png");
    }

    public static String sanitizeNickname(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\p{Cntrl}]+", "").trim();
        if (cleaned.isEmpty()) return "";
        if (cleaned.length() > 32) cleaned = cleaned.substring(0, 32);
        return cleaned;
    }

    public static String sanitizeAvatarUrl(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("http://")) {
            trimmed = "https://" + trimmed.substring(7);
        }
        try {
            URI uri = URI.create(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return "";
            if (uri.getPort() != -1 || uri.getUserInfo() != null || uri.getFragment() != null) return "";
            String host = uri.getHost();
            if (host == null || !ALLOWED_HOST.matcher(host.toLowerCase(Locale.ROOT)).matches()) return "";
            return uri.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    static String sniffImageExtension(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "png";
        }
        if (bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8') {
            return "gif";
        }
        return null;
    }
}
