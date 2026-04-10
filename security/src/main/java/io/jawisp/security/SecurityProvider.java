package io.jawisp.security;

import java.util.Optional;

import io.jawisp.http.Context;
import io.jawisp.plugin.Plugin;

/**
 * Authentication service interface for handling user authentication flows.
 * This interface provides methods for login, logout, and callback operations
 * as well as user information retrieval.
 *
 * @author Taras Chornyi
 * @since 1.0.25
 */
public interface SecurityProvider extends Plugin<SecurityProvider> {

    /**
     * Handles the login process for users.
     * This method typically redirects users to the authentication provider
     * or initiates the OAuth2/SSO flow.
     *
     * @param ctx the HTTP context containing request and response information
     */
    void login(Context ctx);

    /**
     * Handles the logout process for users.
     * This method typically invalidates the user's session and
     * redirects to the logout endpoint of the authentication provider.
     *
     * @param ctx the HTTP context containing request and response information
     */
    void logout(Context ctx);

    /**
     * Handles the callback from the authentication provider.
     * This method processes the authorization code or token received
     * from the authentication provider and completes the authentication flow.
     *
     * @param ctx the HTTP context containing request and response information
     * @return Optional containing session information if authentication was successful,
     *         empty Optional otherwise
     */
    Optional<SessionInfo> callback(Context ctx);

    /**
     * Retrieves user information using the provided access token.
     * This method can be used to fetch user profile details, roles,
     * or any other information associated with the authenticated user.
     *
     * @param userInfoURL the URL to fetch user information from
     * @param accessToken the access token obtained after successful authentication
     * @return Optional containing user information if available, empty Optional otherwise
     */
    Optional<String> getUserInfo(String userInfoURL, String accessToken);

}