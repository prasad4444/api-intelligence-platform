package com.apiintel.policy;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers {@link PolicyModeInterceptor} for API calls. */
@Configuration
public class PolicyWebConfig implements WebMvcConfigurer {

  private final PolicyModeInterceptor interceptor;

  public PolicyWebConfig(PolicyModeInterceptor interceptor) {
    this.interceptor = interceptor;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(interceptor).addPathPatterns("/api/**");
  }
}
