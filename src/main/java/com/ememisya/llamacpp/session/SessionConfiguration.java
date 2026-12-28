package com.ememisya.llamacpp.session;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.util.UrlPathHelper;

/** Require a named session before entering any application API, including memory streams. */
@Configuration
@EnableScheduling
public class SessionConfiguration {
    /**
     * Reject stale cookies before any controller can allocate resources.
     * @param directory active session leases
     * @return session guard for the application API
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    Filter sessionAccess(final SessionDirectory directory) {
        return (request, response, chain) -> {
            final HttpServletRequest http = (HttpServletRequest) request;
            final String path = UrlPathHelper.defaultInstance.getPathWithinApplication(http);
            final boolean entry = path.equals("/v1/session") && !"DELETE".equals(http.getMethod());
            if (!path.startsWith("/v1/") || entry || "OPTIONS".equals(http.getMethod())) {
                chain.doFilter(request, response);
                return;
            }
            final Workspace workspace = directory.lookup(http.getSession(false), !path.equals("/v1/memory-usage/events"),
                    http.getHeader("X-Workspace"));
            if (workspace == null) {
                final HttpServletResponse result = (HttpServletResponse) response;
                result.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                result.setContentType("application/json");
                result.getWriter().write("{\"message\":\"Start a session to continue\"}");
                return;
            }
            final Workspace previous = Workspace.bind(workspace);
            try {
                chain.doFilter(request, response);
            } finally {
                Workspace.bind(previous);
            }
        };
    }
}
