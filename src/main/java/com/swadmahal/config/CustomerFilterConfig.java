package com.swadmahal.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swadmahal.filter.CustomerJwtFilter;
import com.swadmahal.service.CustomerJwtService;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the CustomerJwtFilter as a servlet filter for /customer/* paths.
 *
 * Mirrors RiderFilterConfig — uses FilterRegistrationBean for full control
 * without pulling in Spring Security machinery.
 */
@Configuration
public class CustomerFilterConfig {

    @Bean
    public FilterRegistrationBean<CustomerJwtFilter> customerJwtFilterRegistration(
            CustomerJwtService jwtService) {

        FilterRegistrationBean<CustomerJwtFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new CustomerJwtFilter(jwtService, new ObjectMapper()));

        // Match the context-path-relative pattern: /customer/*
        // Spring prefixes context-path (/v1) automatically, so this covers /v1/customer/*
        registration.addUrlPatterns("/customer/*");
        registration.setName("customerJwtFilter");
        registration.setOrder(11);
        return registration;
    }
}
