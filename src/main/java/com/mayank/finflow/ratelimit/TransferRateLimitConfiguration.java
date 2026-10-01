package com.mayank.finflow.ratelimit;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class TransferRateLimitConfiguration implements WebMvcConfigurer {
    private final TransferRateLimitInterceptor interceptor;

    public TransferRateLimitConfiguration(TransferRateLimitInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns("/api/transfers");
    }
}