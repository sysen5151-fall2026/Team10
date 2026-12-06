package com.drivescope.security;

import com.drivescope.config.StorageProperties;
import com.drivescope.repository.InstallationRetirementRepository;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Single-backend installation. Drain admitted requests before taking the final inventory. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
@RequiredArgsConstructor
public class InstallationGate extends OncePerRequestFilter {
    public static final String ID = "local-installation";
    public static final String COMPLETE = "/api/admin/retirement/complete";
    public final ReentrantReadWriteLock requests = new ReentrantReadWriteLock(true);
    private final InstallationRetirementRepository retirements;
    private final StorageProperties storage;

    public Path root() { return Path.of(storage.storageRoot()).toAbsolutePath().normalize(); }
    public boolean closing() {
        return Files.exists(root().resolve(".retired"), LinkOption.NOFOLLOW_LINKS) || retirements.existsById(ID);
    }

    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        var lock = "POST".equals(req.getMethod()) && COMPLETE.equals(path) ? requests.writeLock() : requests.readLock();
        lock.lock();
        try {
            if (closing()) {
                res.setStatus(HttpServletResponse.SC_GONE);
                res.setContentType("application/json");
                res.getWriter().write("{\"error\":\"Installation closed to access\"}");
                return;
            }
            chain.doFilter(req, res);
        } finally {
            lock.unlock();
        }
    }
}
