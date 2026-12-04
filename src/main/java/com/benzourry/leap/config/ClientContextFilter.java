package com.benzourry.leap.config;

import com.benzourry.leap.security.AuthCookieUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

public class ClientContextFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String context = request.getHeader(AuthCookieUtils.CLIENT_CONTEXT_HEADER);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String oauthContext = path.startsWith("/oauth2/authorize/")
                ? request.getParameter(AuthCookieUtils.CLIENT_CONTEXT_PARAMETER) : null;
        if ((context != null && !AuthCookieUtils.isValidContext(context))
                || (oauthContext != null && !AuthCookieUtils.isValidContext(oauthContext))) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid client context");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
