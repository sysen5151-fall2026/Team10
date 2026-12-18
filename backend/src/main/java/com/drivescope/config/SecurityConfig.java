package com.drivescope.config;
import com.drivescope.security.TokenAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.*;
import java.util.List;

@Configuration @EnableMethodSecurity @EnableConfigurationProperties(StorageProperties.class) @RequiredArgsConstructor
public class SecurityConfig {
    private final TokenAuthenticationFilter tokenFilter;
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }
    private final com.drivescope.service.AuditService audit;
    private void denied(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        var actor = auth != null && auth.getPrincipal() instanceof com.drivescope.domain.AppUser u ? u : null;
        // Only record bounded request paths. Query strings and credentials are never audit fields.
        String path = request.getRequestURI();
        audit.rejected(actor, request.getMethod(), path.substring(0, Math.min(path.length(), 250)), 403);
        response.setStatus(403);
    }
    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.csrf(c -> c.disable()).cors(c -> {}).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(e -> e.authenticationEntryPoint((req,res,ex) -> denied(req,res)).accessDeniedHandler((req,res,ex) -> denied(req,res)))
            .authorizeHttpRequests(a -> a.requestMatchers("/api/auth/login", "/api/health").permitAll().requestMatchers("/h2-console/**").hasRole("ADMIN").anyRequest().authenticated())
            .headers(h -> h.frameOptions(f -> f.sameOrigin())).addFilterBefore(tokenFilter, UsernamePasswordAuthenticationFilter.class).build();
    }
    @Bean CorsConfigurationSource cors(StorageProperties p) {
        var c = new CorsConfiguration(); c.setAllowedOrigins(List.of(p.corsOrigin())); c.setAllowedMethods(List.of("GET","POST","PUT","DELETE","OPTIONS")); c.setAllowedHeaders(List.of("*"));
        var source = new UrlBasedCorsConfigurationSource(); source.registerCorsConfiguration("/**", c); return source;
    }
}
