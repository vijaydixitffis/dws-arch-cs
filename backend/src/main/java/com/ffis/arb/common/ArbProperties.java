package com.ffis.arb.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "arb")
public record ArbProperties(
        String kbPath,
        String rulesPath,
        String uploadPath,
        String jwtSecret,
        int jwtTtlMinutes,
        String demoPassword,
        double confidenceThreshold,
        Ai ai) {

    public record Ai(String provider, String geminiApiKey, String geminiModel, String geminiBaseUrl,
                     int timeoutSeconds, String promptVersion) {}
}
