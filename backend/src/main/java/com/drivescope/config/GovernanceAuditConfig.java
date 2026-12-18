package com.drivescope.config;

import com.drivescope.domain.AppUser;
import com.drivescope.service.AuditService;
import jakarta.servlet.http.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
import java.util.Map;

@Configuration
@RequiredArgsConstructor
public class GovernanceAuditConfig implements WebMvcConfigurer {
    private final AuditService audit;

    private static String resourceId(HttpServletRequest request) {
        var variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        Object id = variables instanceof Map<?,?> map ? map.get("id") : null;
        // Match SecurityConfig's path limit and keep query parameters out of audit events.
        String target = id instanceof String value && !value.isBlank() && !"null".equalsIgnoreCase(value)
                ? value : request.getRequestURI();
        return target.substring(0, Math.min(target.length(), 250));
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                                  Object handler, Exception exception) {
                // Every rejected state-changing API call by an authenticated user is audited (SRD-1.5.5).
                if (response.getStatus()<400 || "GET".equals(request.getMethod()) || !(handler instanceof HandlerMethod method)) return;
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth==null || !(auth.getPrincipal() instanceof AppUser user)) return;
                audit.rejected(user, method.getMethod().getName(), resourceId(request), response.getStatus());
            }
        }).addPathPatterns("/api/**").excludePathPatterns("/api/auth/login");
    }
}
