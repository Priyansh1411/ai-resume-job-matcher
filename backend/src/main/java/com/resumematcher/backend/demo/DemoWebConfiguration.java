package com.resumematcher.backend.demo;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Registers {@link DemoUploadFilter} for the upload endpoint only, after
 * Spring Security's chain (so authentication is checked first) and before the
 * request reaches the dispatcher, which is what would parse the multipart
 * body. It passes every request through unless the public demo is on.
 */
@Configuration(proxyBeanMethods = false)
public class DemoWebConfiguration {

	@Bean
	public FilterRegistrationBean<DemoUploadFilter> demoUploadFilter(PublicDemoSettings settings) {
		FilterRegistrationBean<DemoUploadFilter> registration = new FilterRegistrationBean<>(new DemoUploadFilter(settings));
		registration.addUrlPatterns("/api/resumes/upload");
		registration.setOrder(Ordered.LOWEST_PRECEDENCE);
		return registration;
	}

}
