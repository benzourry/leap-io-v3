package com.benzourry.leap.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

@Component
public class OriginValidationFilter extends OncePerRequestFilter {

    private static final Set<String> STATE_CHANGING_METHODS = Set.of(
            HttpMethod.POST.name(),
            HttpMethod.PUT.name(),
            HttpMethod.PATCH.name(),
            HttpMethod.DELETE.name()
    );

    private final AuthorizedOriginPolicy originPolicy;

    public OriginValidationFilter(AuthorizedOriginPolicy originPolicy) {
        this.originPolicy = originPolicy;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (STATE_CHANGING_METHODS.contains(request.getMethod()) && origin != null
                && !originPolicy.isAllowed(origin, request)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Untrusted request origin");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
