package com.delta.notification.service;

import com.delta.system.service.config.InstanceWebUrls;
import com.delta.common.exception.BusinessException;
import com.delta.common.sms.service.SmsGatewayClient;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantKeyEncoder;
import com.delta.common.tenant.TenantRegistry;
import com.delta.platform.PlatformLicense;
import com.delta.platform.PlatformService;
import com.delta.system.service.SysConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatBindingGatewayContractTest {
    private static final String APP="wx1111111111111111", COMPONENT="wx2222222222222222";
    private static final String AUTHORITY="https://authority.example", CALLBACK=AUTHORITY+"/api/wechat/open-platform/binding-callback";
    private static final String RETURN="https://shop.test/", RELAY="0123456789abcdef".repeat(2);
    private final ObjectMapper json=new ObjectMapper();
    private final AtomicReference<JsonNode> reply=new AtomicReference<>(), body=new AtomicReference<>();
    private final AtomicInteger status=new AtomicInteger(200), requests=new AtomicInteger();
    private final AtomicReference<String> path=new AtomicReference<>();
    private HttpServer server;
    private WechatOpenPlatformClient client;

    @BeforeEach void setup() throws Exception {
        var platform=mock(PlatformService.class);
        var gateway=mock(SmsGatewayClient.class);
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/client/wechat-open/",exchange->{
            try(exchange){
                if(!"POST".equals(exchange.getRequestMethod()) || !"fixture".equals(exchange.getRequestHeaders().getFirst("X-Test-Signature"))){
                    exchange.sendResponseHeaders(403,-1);return;
                }
                requests.incrementAndGet();
                path.set(exchange.getRequestURI().getPath());
                body.set(json.readTree(exchange.getRequestBody()));
                byte[] bytes=json.writeValueAsBytes(reply.get());
                exchange.sendResponseHeaders(status.get(),bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        when(platform.authorityOrigin()).thenReturn(AUTHORITY);
        when(platform.reportPayload()).thenReturn(new PlatformService.ReportPayload("test","test","test",
                new PlatformLicense.Envelope("format","payload","fixture-signature")));
        // Separate the configured HTTPS origin under test from the fixture's loopback transport.
        when(gateway.signedJsonRequest(any(URI.class),anyString())).thenAnswer(inv->{
            URI uri=inv.getArgument(0);
            assertThat(uri.toString()).startsWith(AUTHORITY+"/api/client/wechat-open/");
            URI local=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+uri.getRawPath());
            return HttpRequest.newBuilder(local).header("X-Test-Signature","fixture")
                    .POST(HttpRequest.BodyPublishers.ofString(inv.getArgument(1),StandardCharsets.UTF_8));
        });
        client=new WechatOpenPlatformClient(platform,gateway,null,json);
    }

    @AfterEach void stop(){server.stop(0);}
    private ObjectNode granted(){
        return json.createObjectNode().put("appId",APP).put("webOAuthAuthorized",true);
    }
    private ObjectNode component(){return granted().put("componentAppId",COMPONENT);}
    private WechatOpenPlatformClient.BindingComponent start(){return client.bindingComponent(APP,RETURN);}

    @Test void signedStartUsesRelayOrGrantCheckedLegacyResponse() {
        reply.set(component().put("redirectUri",CALLBACK).put("relayState",RELAY));
        assertThat(start()).isEqualTo(new WechatOpenPlatformClient.BindingComponent(COMPONENT,CALLBACK,RELAY));
        assertThat(path.get()).endsWith("/binding-component");
        var start=body.get();
        assertThat(start.size()).isEqualTo(3);
        assertThat(start.path("appId").asText()).isEqualTo(APP);
        assertThat(start.has("clientState")).isFalse();
        assertThat(start.path("returnUrl").asText()).isEqualTo(RETURN);
        assertThat(start.path("license").path("payload").asText()).isEqualTo("payload");

        reply.set(component());
        assertThat(start()).isEqualTo(new WechatOpenPlatformClient.BindingComponent(COMPONENT,RETURN,null));
        reply.set(granted().put("openid","verified-follower-1"));
        assertThat(client.bindingOpenid(APP,"one-code")).isEqualTo("verified-follower-1");
        assertThat(path.get()).endsWith("/binding-openid");
        assertThat(body.get().size()).isEqualTo(3);
        assertThat(body.get().path("code").asText()).isEqualTo("one-code");
        assertThat(body.get().path("appId").asText()).isEqualTo(APP);
    }

    @Test void authorizeAndRelayLocationMatchTheH5AttemptAndConsumeOnlyTheOwningTenantClaim() throws Exception {
        reply.set(component().put("redirectUri",CALLBACK).put("relayState",RELAY));
        // Model the authority's old/new return-state rule on loopback, independently of the OAuth URL.
        server.createContext(URI.create(CALLBACK).getPath(), exchange -> {
            try(exchange){
                var start=body.get();
                if(!"GET".equals(exchange.getRequestMethod()) || !RELAY.equals(param(exchange.getRequestURI(),"state"))){
                    exchange.sendResponseHeaders(400,-1); return;
                }
                String returnState=start.path("clientState").asText(RELAY);
                String location=UriComponentsBuilder.fromUriString(start.path("returnUrl").asText())
                        .queryParam("code",param(exchange.getRequestURI(),"code")).queryParam("state",returnState)
                        .build().encode().toUriString();
                exchange.getResponseHeaders().set("Location",location);
                exchange.sendResponseHeaders(302,-1);
            }
        });
        var configs=mock(SysConfigService.class);
        when(configs.currentWebUrls()).thenReturn(new InstanceWebUrls(List.of("shop.test")));
        when(configs.getConfigValue("wechat.official.redirect_url","")).thenReturn(RETURN);
        var redis=mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked") ValueOperations<String,String> values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var claims=new HashMap<String,String>();
        doAnswer(i->{claims.put(i.getArgument(0),i.getArgument(1));return null;})
                .when(values).set(anyString(),anyString(),eq(Duration.ofMinutes(5)));
        when(values.getAndDelete(anyString())).thenAnswer(i->claims.remove((String)i.getArgument(0)));
        var registry=mock(TenantRegistry.class);
        when(registry.isSharedEnabled()).thenReturn(true);
        var http=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        var oauth=new OfficialWechatBindingOAuth(configs,client,redis,http,new TenantKeyEncoder(registry)::key);
        var sender=new WechatNotificationSender.Selection("AUTO","MANAGED","account-a",APP,List.of());
        URI authorize=URI.create(TenantContext.callAs("shop-a",()->oauth.start("USER",7L,"shop.test",sender)));
        String attempt=param(authorize,"state"); // saveNoticeAttempt reads URL.searchParams.get('state').
        assertThat(attempt).matches("[a-f0-9]{32}").isEqualTo(RELAY);
        assertThat(claims).containsOnlyKeys("delta:shop-a:wechat:binding:"+attempt);
        assertThat(param(authorize,"redirect_uri")).isEqualTo(CALLBACK);
        URI wechatReturn=URI.create("http://127.0.0.1:"+server.getAddress().getPort()
                +URI.create(param(authorize,"redirect_uri")).getPath()+"?code=test-code&state="+attempt);
        var request=HttpRequest.newBuilder(wechatReturn).GET().build();
        var preview=http.send(request,HttpResponse.BodyHandlers.discarding());
        var retry=http.send(request,HttpResponse.BodyHandlers.discarding());
        assertThat(preview.statusCode()).isEqualTo(302);
        assertThat(retry.statusCode()).isEqualTo(302);
        var location=retry.headers().firstValue("Location").orElseThrow();
        assertThat(preview.headers().firstValue("Location")).contains(location);
        URI tenantReturn=URI.create(location);
        assertThat(location).startsWith(RETURN+"?");
        String state=param(tenantReturn,"state"), code=param(tenantReturn,"code");
        assertThat(state).isEqualTo(attempt); // WechatNoticeView's callback guard.
        assertThat(code).isEqualTo("test-code");
        try(var ignored=TenantContext.open("shop-b")){
            assertThatThrownBy(()->oauth.consumeClaim("USER",7L,state,code)).hasMessageContaining("已过期");
        }
        try(var ignored=TenantContext.open("shop-a")){
            assertThat(oauth.consumeClaim("USER",7L,state,code)).containsEntry("appId",APP).containsEntry("accountId","account-a");
            assertThatThrownBy(()->oauth.consumeClaim("USER",7L,state,code)).hasMessageContaining("已过期");
        }
    }

    private static String param(URI uri,String name){
        var value=UriComponentsBuilder.fromUri(uri).build().getQueryParams().getFirst(name);
        return value==null?null:URLDecoder.decode(value,StandardCharsets.UTF_8);
    }

    @Test void checksAppAndExplicitBooleanGrantEvenWithoutRelayFields() {
        reply.set(component().put("appId","wx3333333333333333"));
        assertThatThrownBy(this::start).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->client.bindingOpenid(APP,"another-code")).isInstanceOf(BusinessException.class);
        for(JsonNode invalid:new JsonNode[]{null,json.getNodeFactory().booleanNode(false),json.getNodeFactory().textNode("true"),json.getNodeFactory().numberNode(1)}){
            var response=component();
            if(invalid==null) response.remove("webOAuthAuthorized"); else response.set("webOAuthAuthorized",invalid);
            reply.set(response);
            assertThatThrownBy(this::start).hasMessageContaining("网页授权权限");
            assertThatThrownBy(()->client.bindingOpenid(APP,"another-code")).hasMessageContaining("网页授权权限");
        }
        reply.set(component().put("componentAppId",""));
        assertThatThrownBy(this::start).hasMessageContaining("AppID");
    }

    @Test void invalidRelayOrAuthorityRefusalNeverRetriesTheOldProtocol() {
        for(var response:List.of(component().put("redirectUri",CALLBACK),component().put("relayState",RELAY),
                component().putNull("redirectUri").putNull("relayState"),
                component().put("redirectUri",CALLBACK).put("relayState",""),
                component().put("redirectUri",CALLBACK).put("relayState",123),
                component().put("redirectUri",CALLBACK).put("relayState","invalid&state"),
                component().put("redirectUri",CALLBACK).put("relayState","a".repeat(31)),
                component().put("redirectUri",CALLBACK).put("relayState","a".repeat(33)),
                component().put("redirectUri",CALLBACK).put("relayState","g".repeat(32)),
                component().put("redirectUri",CALLBACK).put("relayState",RELAY.toUpperCase(java.util.Locale.ROOT)),
                component().put("redirectUri",CALLBACK.replace("https:", "http:")).put("relayState",RELAY),
                component().put("redirectUri",CALLBACK.replace("authority.example","other.test")).put("relayState",RELAY),
                component().put("redirectUri",CALLBACK+"/other").put("relayState",RELAY),
                component().put("redirectUri",CALLBACK+"#other").put("relayState",RELAY),
                component().put("redirectUri",CALLBACK+"?unexpected=1").put("relayState",RELAY))){
            int before=requests.get();
            reply.set(response);
            assertThatThrownBy(this::start).hasMessageContaining("中转");
            assertThat(requests.get()).isEqualTo(before+1);
        }
        int before=requests.get();
        status.set(403);
        reply.set(component().put("message","回调域名未登记"));
        assertThatThrownBy(this::start).hasMessageContaining("回调域名未登记");
        assertThat(requests.get()).isEqualTo(before+1);
    }
}
