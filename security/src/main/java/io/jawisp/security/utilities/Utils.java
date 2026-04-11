package io.jawisp.security.utilities;

import java.security.SecureRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.http.Context;
import io.netty.handler.codec.http.HttpHeaderNames;

public class Utils {

    private static final Logger logger = LoggerFactory.getLogger(Utils.class.getName());

    private static final SecureRandom secureRandom = new SecureRandom();
    private static final String CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    // Method to generate a cryptographically secure random string for state
    // parameter
    public static String generateRandomState(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            int randomIndex = secureRandom.nextInt(CHARACTERS.length());
            sb.append(CHARACTERS.charAt(randomIndex));
        }
        return sb.toString();
    }

    /**
     * Redirects to the specified location with 303 status.
     * 
     * @param location the redirect location URL
     * @throws IllegalArgumentException if exchange or location is null
     */
    public static void redirectTo(Context ctx, String location) {
        if (ctx == null || location == null) {
            throw new IllegalArgumentException("Context and location cannot be null");
        }

        try {
            ctx.response().headers().set(HttpHeaderNames.LOCATION, location);
            ctx.send().addListener(f -> {
                if (f.isSuccess()) {
                    ctx.close();
                }
            });
        } catch (Exception e) {
            logger.error("Failed redirect to {}, {}", location, e);
        }
    }

}