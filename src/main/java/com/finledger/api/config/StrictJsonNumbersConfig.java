package com.finledger.api.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;

/**
 * Money is carried as integer minor units (SRS §6.1). Jackson enables
 * {@code ACCEPT_FLOAT_AS_INT} by default, which would silently truncate a JSON amount such as
 * {@code 10.5} to {@code 10}. Disabling it makes such a request fail deserialization, which
 * {@code GlobalExceptionHandler} maps to {@code 400 VALIDATION_ERROR} before any service runs.
 */
@Configuration
public class StrictJsonNumbersConfig {

    @Bean
    public JsonMapperBuilderCustomizer rejectFractionalIntegers() {
        return builder -> builder.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }
}
