package io.jawisp.security;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.http.Context;
import io.netty.handler.codec.http.cookie.DefaultCookie;
import io.netty.handler.codec.http.cookie.ServerCookieDecoder;
import io.netty.handler.codec.http.cookie.ServerCookieEncoder;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.cookie.Cookie;
import io.netty.handler.codec.http.cookie.CookieHeaderNames.SameSite;

import static io.netty.handler.codec.http.HttpHeaderNames.SET_COOKIE;
import static io.netty.handler.codec.http.HttpHeaderNames.COOKIE;

public class SessionManager {

    private static final Logger logger = LoggerFactory.getLogger(SessionManager.class);

    /**
     * The name of the session cookie used to store session data.
     */
    public static final String SESSION_NAME = "JAWISP";

    /**
     * Saves the provided user session data into an HTTP cookie.
     *
     * <p>
     * The session data is serialized to JSON, URL-encoded, and stored in a cookie
     * with the name specified by {@link #SESSION_NAME}. The cookie includes
     * security
     * and expiration settings to ensure proper session handling.
     * </p>
     *
     * @param exchange    the {@link HttpExchange} instance for the current request
     * @param sessionData the {@link User} object containing session data to be
     *                    saved
     * @throws IOException if there is an issue during serialization or cookie
     *                     setting
     */
    public static void saveUserSession(Context ctx, User sessionData) {
        try {
            var encodedValue = URLEncoder.encode(sessionData.toJson(), StandardCharsets.UTF_8.toString());
            var cookieValue = SESSION_NAME + "=" + encodedValue +
                    "; Path=/" +
                    "; HttpOnly" +
                    "; Max-Age=" + (int) Duration.ofDays(1).getSeconds() +
                    "; SameSite=Strict";

            // Set the cookie in the response
            ctx.response().headers().add(HttpHeaderNames.SET_COOKIE, cookieValue);
            Locale.setDefault(Locale.of(sessionData.language()));
        } catch (Exception e) {
            logger.info("Failed to serialize session data: " + e.getMessage());
        }
    }

    /**
     * Reads and deserializes user session data from the request's cookies.
     *
     * <p>
     * If no valid session cookie exists or if the session data cannot be parsed,
     * an empty {@link Optional} is returned.
     * </p>
     *
     */
    public static Optional<User> readUserSession(Context ctx) {
        // Retrieve the session cookie
        String cookieHeader = ctx.request().headers().get(COOKIE);
        if (cookieHeader == null) {
            return Optional.empty();
        }

        Set<Cookie> cookies = ServerCookieDecoder.LAX.decode(cookieHeader);
        Optional<String> sessionValue = cookies.stream()
                .filter(c -> SESSION_NAME.equals(c.name()))
                .map(c -> c.value()) 
                .findFirst();
        if (sessionValue.isEmpty()) {
            return Optional.empty();
        }

        try {
            // URL-decode the cookie value
            var decodedValue = URLDecoder.decode(sessionValue.get(), StandardCharsets.UTF_8.toString());
            var language = JsonParser.parseString(decodedValue, "language");
            var sessionData = new User(
                    JsonParser.parseString(decodedValue, "id"),
                    JsonParser.parseString(decodedValue, "name"),
                    JsonParser.parseString(decodedValue, "email"),
                    JsonParser.parseString(decodedValue, "avatar"),
                    JsonParser.parseString(decodedValue, "language"));
            if (sessionData.name() == null || sessionData.name().isEmpty()) {
                throw new IOException("Failed to parse session data: name is empty");
            }
            Locale.setDefault(Locale.of(language));
            return Optional.of(sessionData);
        } catch (Exception e) {
            logger.info("Failed to decode cookie value: {}", e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * Parses a list of cookie header values into a map of cookie names to their
     * values.
     *
     * <p>
     * This method handles parsing cookies that may appear in multiple headers,
     * such as when a client sends multiple "Cookie" headers due to cookie limits.
     * </p>
     *
     * @param cookieHeaders a list of strings representing cookie headers, or null
     *                      if no cookies are present
     * @return a map of cookie names to their corresponding values
     */
    static Map<String, String> parseCookies(List<String> cookieHeaders) {
        Map<String, String> cookies = new HashMap<>();
        if (cookieHeaders != null) {
            for (String cookieHeader : cookieHeaders) {
                String[] cookiePairs = cookieHeader.split(";\\s*");
                for (String pair : cookiePairs) {
                    int equalsIndex = pair.indexOf('=');
                    if (equalsIndex > 0) {
                        String name = pair.substring(0, equalsIndex).trim();
                        String value = pair.substring(equalsIndex + 1).trim();
                        cookies.put(name, value);
                    }
                }
            }
        }

        return cookies;
    }

    /**
     * Logs the user out by clearing the session cookie.
     *
     * <p>
     * This method sets the session cookie's value to an empty string and Max-Age to
     * 0
     * to instruct the browser to delete the cookie. It also preserves Path and
     * security flags.
     * </p>
     *
     */
    public static void logout(Context ctx) {
        DefaultCookie deleteCookie = new DefaultCookie(SESSION_NAME, "deleted");
        deleteCookie.setPath("/");
        deleteCookie.setHttpOnly(true);
        deleteCookie.setMaxAge(0);
        deleteCookie.setSameSite(SameSite.Strict);

        String cookieValue = ServerCookieEncoder.STRICT.encode(deleteCookie);
        ctx.response().headers().add(SET_COOKIE, cookieValue);
        logger.info("Session cookie cleared (logout)");
    }
}
