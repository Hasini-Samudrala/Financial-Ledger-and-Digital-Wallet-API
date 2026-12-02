package com.finledger.api.security;

import com.finledger.api.config.AppProperties;
import com.finledger.api.exception.GlobalExceptionHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * Enforces in-memory rate limits after API-key authentication so authenticated
 * endpoints are keyed by {@code userId} and unauthenticated/admin endpoints
 * are keyed by client IP.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimitService rateLimitService;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(
            RateLimitService rateLimitService,
            AppProperties appProperties,
            ObjectMapper objectMapper) {
        this.rateLimitService = rateLimitService;
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return (HttpMethod.GET.matches(request.getMethod()) && "/health".equals(request.getRequestURI()))
                || SecurityConfig.isStaticUiGet(request);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        AppProperties.RateLimitProperties cfg = appProperties.getRateLimit();
        if (!cfg.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        String method = request.getMethod();
        String clientIp = request.getRemoteAddr();
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        String bucketKey;
        int limit;

        if (path.startsWith("/admin/")) {
            bucketKey = "admin:" + clientIp;
            limit = cfg.getAdminRequestsPerWindow();
        } else if (HttpMethod.POST.matches(method) && "/users".equals(path)) {
            bucketKey = "public:" + clientIp;
            limit = cfg.getPublicRequestsPerWindow();
        } else if (auth != null && auth.isAuthenticated()) {
            String userId = auth.getName();
            if (HttpMethod.POST.matches(method) && path.startsWith("/transfers")) {
                bucketKey = "transfer:" + userId;
                limit = cfg.getTransferRequestsPerWindow();
            } else {
                bucketKey = "user:" + userId;
                limit = cfg.getUserRequestsPerWindow();
            }
        } else {
            bucketKey = "ip:" + clientIp;
            limit = cfg.getPublicRequestsPerWindow();
        }

        RateLimitService.RateLimitDecision decision = rateLimitService.tryConsume(bucketKey, limit);
        if (!decision.allowed()) {
            writeTooManyRequests(response, objectMapper, decision.retryAfterSeconds());
            return;
        }

        filterChain.doFilter(request, response);
    }

    static void writeTooManyRequests(
            HttpServletResponse response,
            ObjectMapper objectMapper,
            long retryAfterSeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(
                response.getWriter(),
                GlobalExceptionHandler.envelope(
                        "RATE_LIMIT_EXCEEDED",
                        "Too many requests. Please retry later."));
    }
}
