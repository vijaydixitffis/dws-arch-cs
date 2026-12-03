package com.ffis.arb.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ffis.arb.common.ArbProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ReviewModelFactory {
    private static final Logger log = LoggerFactory.getLogger(ReviewModelFactory.class);

    @Bean
    ReviewModel reviewModel(ArbProperties props, ObjectMapper json) {
        ArbProperties.Ai ai = props.ai();
        String p = ai.provider() == null ? "auto" : ai.provider().toLowerCase();
        boolean hasKey = ai.geminiApiKey() != null && !ai.geminiApiKey().isBlank();
        if (p.equals("gemini") || (p.equals("auto") && hasKey)) {
            if (!hasKey) throw new IllegalStateException("AI_PROVIDER=gemini but GEMINI_API_KEY is not set");
            log.info("AI review provider: Gemini, model {}", ai.geminiModel());
            return new GeminiReviewModel(ai, json);
        }
        log.warn("AI review provider: MOCK (no GEMINI_API_KEY). Reviews use deterministic heuristics.");
        return new MockReviewModel(json);
    }
}
