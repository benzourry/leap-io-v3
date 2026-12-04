package com.benzourry.leap.config;

import com.benzourry.leap.security.AuthCookieUtils;
import com.benzourry.leap.security.TokenProvider;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SimpleUrlLogoutSuccessHandler;
import org.springframework.util.Assert;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Created by MohdRazif on 3/2/2017.
 */

public class LogoutSuccessHandler extends SimpleUrlLogoutSuccessHandler {

    private final HttpStatus httpStatusToReturn;
    private final TokenProvider tokenProvider;
    private static final String REDIRECT_PARAM = "redirect_uri";
    public LogoutSuccessHandler(HttpStatus httpStatusToReturn, TokenProvider tokenProvider) {
        Assert.notNull(httpStatusToReturn, "The provided HttpStatus must not be null.");
        this.httpStatusToReturn = httpStatusToReturn;
        this.tokenProvider = tokenProvider;
    }

    public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException, ServletException {

        Set<String> tokens = new LinkedHashSet<>();
        AuthCookieUtils.getAuthCookie(request).filter(LogoutSuccessHandler::isJwt).ifPresent(tokens::add);
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            tokens.add(authorization.substring(7));
        }
        String token = request.getParameter("token");
        if (token != null && !token.isBlank()) {
            tokens.add(token);
        }
        try {
            tokenProvider.revokeTokens(tokens);
        } catch (DataAccessException | TransactionException ex) {
            logger.error("Unable to revoke tokens during logout", ex);
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Unable to complete logout");
            return;
        }
        if (request.getHeader(AuthCookieUtils.CLIENT_CONTEXT_HEADER) == null) {
            var session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            new CookieClearingLogoutHandler("JSESSIONID").logout(request, response, authentication);
        }
        AuthCookieUtils.clearAuthCookie(request, response);
        AuthCookieUtils.requireReauthentication(request, response);

        String redirectUri = request.getContextPath() + "/login?logout";

        if(request.getParameter(REDIRECT_PARAM)!= null) {
            redirectUri = request.getParameter(REDIRECT_PARAM);
        }else{
            response.setStatus(this.httpStatusToReturn.value());
            response.getWriter().flush();
        }

        setDefaultTargetUrl(redirectUri);
        super.onLogoutSuccess(request, response, authentication);

    }

    private static boolean isJwt(String value) {
        return value.chars().filter(character -> character == '.').count() == 2;
    }
}
