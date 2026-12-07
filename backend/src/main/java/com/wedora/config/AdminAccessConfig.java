package com.wedora.config;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.security.AdminAccessInterceptor;
import com.wedora.common.security.AdminAuthorizer;
import com.wedora.common.security.DenyAllAdminAuthorizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Guards every path under {@link ApiPaths#ADMIN}. Uses the registered {@link AdminAuthorizer} or, if there is
 * none, denies everything. Replace with Spring Security's authorization rules when authentication arrives.
 */
@Configuration
public class AdminAccessConfig implements WebMvcConfigurer {

    private final AdminAuthorizer authorizer;

    public AdminAccessConfig(ObjectProvider<AdminAuthorizer> authorizerProvider) {
        this.authorizer = authorizerProvider.getIfAvailable(DenyAllAdminAuthorizer::new);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AdminAccessInterceptor(authorizer)).addPathPatterns(ApiPaths.ADMIN + "/**");
    }
}
