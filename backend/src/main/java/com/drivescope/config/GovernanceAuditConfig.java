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
    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                                  Object handler, Exception exception) {
                int status = exception == null ? response.getStatus() : 500;
                if (status < 400 || !(handler instanceof HandlerMethod method)
                        || !java.util.Set.of("POST", "PUT", "PATCH", "DELETE").contains(request.getMethod())) return;
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth==null || !(auth.getPrincipal() instanceof AppUser user)) return;
                var variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                Object id = variables instanceof Map<?,?> map ? map.get("id") : null;
                String route = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                // Collection writes have no object ID yet. Use the mapped route, never request bodies or query strings.
                String resource = id == null ? route : id.toString();
                audit.rejected(user, method.getMethod().getName(), resource.substring(0, Math.min(resource.length(), 250)), status);
            }
        }).addPathPatterns("/api/reviews/**", "/api/assets/*/disposition/**", "/api/organization/**",
                "/api/admin/**", "/api/vehicles/**", "/api/llm/config", "/api/experiments/permissions/*",
                "/api/releases/**");
    }
}
