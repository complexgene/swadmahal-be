package com.swadmahal.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.filter.RiderJwtFilter;
import com.swadmahal.service.RiderJwtService;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the RiderJwtFilter as a servlet filter for /rider/api/* paths.
 *
 * Using FilterRegistrationBean instead of Spring Security gives us full
 * control without pulling in the security autoconfiguration machinery.
 */
@Configuration
public class RiderFilterConfig {

    @Bean
    public FilterRegistrationBean<RiderJwtFilter> riderJwtFilterRegistration(
            RiderJwtService jwtService) {

        FilterRegistrationBean<RiderJwtFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RiderJwtFilter(jwtService, new ObjectMapper()));

        // Match the context-path-relative pattern: /rider/api/*
        // Spring prefixes context-path (/v1) automatically, so this covers /v1/rider/api/*
        registration.addUrlPatterns("/rider/api/*");
        registration.setName("riderJwtFilter");
        registration.setOrder(10);
        return registration;
    }
}
