package com.infralio.platform.common;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "infralio")
public record InfralioProperties(Jwt jwt, Crypto crypto, Cors cors, RateLimit rateLimit, Mail mail, String deploymentMode,
                               String publicUrl, String consoleUrl, Gateway gateway, Storage storage, Backup backup,
                               Redis redis, Sms sms, Push push, Pricing pricing, OAuth oauth) {
    public record Jwt(String secret, int accessTtlMinutes, int refreshTtlDays) {}
    public record Crypto(String key) {}
    public record Cors(List<String> allowedOrigins) {}
    public record RateLimit(int authPerMinute) {}
    public record Mail(String mode, String from) {}
    public record Gateway(int perKeyPerMinute, boolean allowPrivateHosts) {}
    public record Storage(String type, String path, String s3Endpoint, String s3AccessKey, String s3SecretKey, String s3Bucket) {}
    public record Backup(String dir) {}
    public record Redis(String url) {}
    public record Sms(String url, String accountSid, String authToken, String from) {}
    public record Push(String webhookUrl) {}
    public record Pricing(double perMillionRequestsUsd, double perGbStorageUsd, double perMillionAiTokensUsd) {}
    public record OAuth(Map<String, Provider> providers) {
        public record Provider(String clientId, String clientSecret, String authorizeUrl, String tokenUrl, String userInfoUrl, String scope) {
            public boolean configured() { return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank(); }
        }
    }

    public boolean selfHosted() { return "self-hosted".equalsIgnoreCase(deploymentMode); }
}
