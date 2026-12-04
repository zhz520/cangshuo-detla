package com.delta.platform;

import com.delta.common.exception.BusinessException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.*;

/** 用部署公钥验证授权归属；授权是否已生效由调用方另按时间判定。 */
final class LicenseVerifier {
    private final PlatformProperties properties;
    private final ObjectMapper json;
    private final Set<String> featureIds;

    LicenseVerifier(PlatformProperties properties, ObjectMapper json, PlatformCatalog catalog) {
        this.properties = properties;
        this.json = json.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.featureIds = new HashSet<>(catalog.features().stream().map(PlatformCatalog.Feature::id).toList());
    }

    boolean configured() { return properties.getPublicKeyPath() != null && !properties.getPublicKeyPath().isBlank(); }

    PlatformLicense.Claims verify(PlatformLicense.Envelope envelope, String instanceId, Instant now) {
        return verify(envelope,instanceId,now,properties.getCustomerId());
    }

    PlatformLicense.Claims verify(PlatformLicense.Envelope envelope, String instanceId, Instant now, String expectedCustomerId) {
        if (!configured()) throw new BusinessException(503, "尚未配置授权验证公钥，请联系系统维护人员");
        try {
            if (envelope == null || !PlatformLicense.FORMAT.equals(envelope.format())
                    || envelope.payload() == null || envelope.payload().length() > 24000
                    || !envelope.payload().matches("[A-Za-z0-9_-]+")
                    || envelope.signature() == null || envelope.signature().length() > 128
                    || !envelope.signature().matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException();
            Path keyPath = Path.of(properties.getPublicKeyPath());
            if (Files.size(keyPath) > 4096) throw new IllegalArgumentException();
            String pem = Files.readString(keyPath).replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "").replaceAll("\\s", "");
            var key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
            var signature = Signature.getInstance("Ed25519");
            signature.initVerify(key);
            signature.update((PlatformLicense.FORMAT + "." + envelope.payload()).getBytes(StandardCharsets.UTF_8));
            byte[] signed = Base64.getUrlDecoder().decode(envelope.signature());
            if (signed.length != 64 || !signature.verify(signed)) throw new IllegalArgumentException();
            var claims = json.readValue(Base64.getUrlDecoder().decode(envelope.payload()), PlatformLicense.Claims.class);
            UUID.fromString(claims.licenseId());
            if (!Objects.equals(expectedCustomerId, claims.customerId())
                    || !Objects.equals(instanceId, claims.instanceId()) || claims.issuedAt() == null
                    || claims.notBefore() == null || claims.issuedAt().isAfter(now.plusSeconds(300))
                    || (claims.expiresAt() != null && !claims.expiresAt().isAfter(claims.notBefore()))
                    || claims.features() == null || claims.features().size() > 50
                    || !featureIds.containsAll(claims.features())
                    || new HashSet<>(claims.features()).size() != claims.features().size()) throw new IllegalArgumentException();
            if (claims.featureExpiresAt() != null) {
                if (!claims.featureExpiresAt().keySet().equals(new HashSet<>(claims.features()))) throw new IllegalArgumentException();
                for (Instant expiry : claims.featureExpiresAt().values()) {
                    if (expiry != null && (!expiry.isAfter(claims.notBefore())
                            || (claims.expiresAt() != null && expiry.isAfter(claims.expiresAt())))) throw new IllegalArgumentException();
                }
            }
            if (claims.allowedDomains() != null) {
                if (claims.allowedDomains().isEmpty() || claims.allowedDomains().size() > 20
                        || new HashSet<>(claims.allowedDomains()).size() != claims.allowedDomains().size()
                        || claims.allowedDomains().stream().anyMatch(domain -> domain == null || domain.length() > 253
                        || (!domain.matches("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
                        && !domain.matches("\\*\\.(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))))
                    throw new IllegalArgumentException();
            }
            return claims;
        } catch (Exception error) {
            throw new BusinessException(400, "授权签名、客户编号或实例信息不匹配，请使用本实例的有效授权文件");
        }
    }

}
