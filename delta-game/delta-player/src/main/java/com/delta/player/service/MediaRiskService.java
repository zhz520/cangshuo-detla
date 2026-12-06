package com.delta.player.service;

import com.delta.common.net.PublicNetworkAddress;

import com.alibaba.fastjson2.JSON;
import com.delta.player.dto.PlayerHomepageRequest;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import java.util.*;
import java.util.regex.Pattern;

/** The media gateway must OCR images and transcribe audio before returning SAFE or BLOCK. */
@Service
@RequiredArgsConstructor
public class MediaRiskService {
    private static final MediaType JSON_TYPE = MediaType.get("application/json");
    private static final int MAX_RESPONSE_BYTES = 10_000;
    private static final OkHttpClient GATEWAY = new OkHttpClient.Builder()
            .dns(PublicNetworkAddress::resolvePublic)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build();

    private final SysConfigService configs;
    private final JdbcTemplate jdbc;
    public record Result(String status,String reason) {}
    public Result check(PlayerHomepageRequest body) {
        String text=Objects.toString(body.getNickname(),"")+" "+Objects.toString(body.getIntroduction(),"")+" "+Objects.toString(body.getStory(),"");
        if(Pattern.compile("外挂|代练|私下交易|加[微vVＶ]|微信[号:]|QQ[群号:]|https?://|[0-9]{8,}",Pattern.CASE_INSENSITIVE).matcher(text).find())return new Result("REJECTED","命中导流或违规服务规则，请修改内容");
        for(var row:jdbc.queryForList("SELECT word FROM sensitive_word WHERE status=1"))if(text.toLowerCase(Locale.ROOT).contains(String.valueOf(row.get("word")).toLowerCase(Locale.ROOT)))return new Result("REJECTED","命中平台敏感词规则，请修改内容");
        boolean media=nonempty(body.getAvatar())||nonempty(body.getCoverImage())||nonempty(body.getVoiceUrl())||body.getAlbumImages()!=null&&!body.getAlbumImages().isEmpty();
        if(!media)return new Result("PENDING_REVIEW","文本系统检测通过，等待人工审核");
        boolean manual="MANUAL".equalsIgnoreCase(configs.getConfigValue("risk.media.review_mode","AUTO"));
        if(manual)return new Result("PENDING_REVIEW","已启用人工审核，请人工核验图片和语音内容");
        String endpoint=configs.getConfigValue("risk.media.endpoint",""),token=configs.getConfigValue("risk.media.token","");
        if(endpoint.isBlank())return new Result("PENDING_REVIEW","自动检测服务未配置，已转人工审核，请人工核验图片和语音内容");
        try {
            var url = HttpUrl.get(endpoint);
            if (!url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty() || url.fragment() != null)
                throw new IllegalArgumentException();
            PublicNetworkAddress.checkLiteral(url.host());
            // OkHttp's DNS hook supplies the validated addresses to the same TLS connection.
            var request = new Request.Builder().url(url).header("Authorization", "Bearer " + token)
                    .post(RequestBody.create(JSON.toJSONString(Map.of("text",text,"profile",body)), JSON_TYPE))
                    .build();
            try (var response = GATEWAY.newCall(request).execute()) {
                if (response.code() != 200 || response.body() == null) throw new IllegalStateException();
                var bytes = response.body().byteStream().readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw new IllegalStateException();
                String result = JSON.parseObject(new String(bytes, StandardCharsets.UTF_8)).getString("verdict");
                if ("SAFE".equals(result)) return new Result("PENDING_REVIEW","图片/语音及文本系统检测通过，等待人工审核");
                if ("BLOCK".equals(result)) return new Result("REJECTED","图片或语音检测未通过，请修改内容");
            }
        } catch (Exception ignored) {}
        return new Result("PENDING_REVIEW","自动检测暂不可用，已转人工审核，请人工核验图片和语音内容");
    }
    private boolean nonempty(String value){return value!=null&&!value.isBlank();}
}
