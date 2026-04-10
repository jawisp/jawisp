package io.jawisp.security;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jawisp.http.Context;
import io.jawisp.security.utilities.Utils;
import io.netty.handler.codec.http.QueryStringDecoder;

/**
 * Abstract base class for implementing OAuth authentication services.
 * This class provides common functionality such as session management,
 * token exchange, and user info retrieval from OAuth providers.
 */
public abstract class AbstractSecurityProvider implements SecurityProvider {

    private static final Logger logger = LoggerFactory.getLogger(AbstractSecurityProvider.class);

    /**
     * Configuration object containing provider-specific settings like client ID,
     * secret, redirect URI, etc.
     */
    protected ProviderConfig config;

    /**
     * State parameter used to prevent CSRF attacks during OAuth flow.
     */
    protected String state;

    /**
     * Logs out the current user by clearing their session.
     *
     */
    @Override
    public void logout(Context ctx) {
        SessionManager.logout(ctx);
    }

    /**
     * Initiates the OAuth2 provider authentication flow.
     * 
     * Redirects the user to authorization endpoint with:
     * - Client ID for the OAuth app
     * - Callback URL for redirection after authentication
     * - User scope to request user information
     * - State parameter for security (CSRF protection)
     * 
     */
    @Override
    public void login(Context ctx) {
        this.state = Utils.generateRandomState(32);
        String redirectUrl = config.authUrl() +
                "?client_id=" + URLEncoder.encode(config.clientId(), StandardCharsets.UTF_8) +
                "&redirect_uri=" + URLEncoder.encode(config.callback(), StandardCharsets.UTF_8) +
                "&scope=" + URLEncoder.encode(config.clientScope(), StandardCharsets.UTF_8) +
                "&response_type=" + URLEncoder.encode(config.responseType(), StandardCharsets.UTF_8) +
                "&access_type=" + URLEncoder.encode(config.accessType(), StandardCharsets.UTF_8) +
                "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);

        // Redirect to OAuth2 login
        // HttpUtils.redirectTo(exchange, redirectUrl);
    }

    /**
     * Exchanges the authorization code for an access token.
     * 
     * This method performs the token exchange with token endpoint
     * using the authorization code received from the OAuth flow.
     * 
     * @param code The authorization code received from provider
     * @return Optional containing SessionInfo with access token if successful,
     *         empty otherwise
     */
    protected Optional<SessionInfo> exchangeCodeForToken(String code) {
        return getAccessToken(config.tokenUrl(), code)
                .or(() -> {
                    logger.error("Failed to get access token");
                    return Optional.empty();
                });
    }

    /**
     * Parses a query string into a map of key-value pairs.
     *
     * @param query The URL-encoded query string to parse.
     * @return A map of parameter names to values.
     */
    protected Map<String, String> queryToMap(String query) {
        if (query == null || query.isEmpty()) {
            return Map.of();
        }

        return java.util.Arrays.stream(query.split("&"))
                .map(s -> s.split("=", 2))
                .collect(Collectors.toMap(
                        a -> a[0],
                        a -> a.length > 1 ? a[1] : "",
                        (oldValue, newValue) -> newValue // keep the latest
                ));
    }

    /**
     * Exchanges the authorization code received from an OAuth provider for an
     * access token.
     *
     * @param tokenUrl The URL to exchange the authorization code for an access
     *                 token.
     * @param code     The authorization code returned by the OAuth provider.
     * @return An Optional containing the session info if successful, otherwise
     *         empty.
     */
    protected Optional<SessionInfo> getAccessToken(String tokenUrl, String code) {
        try {
            var request = buildTokenRequest(tokenUrl, code);
            var client = HttpClient.newHttpClient();

            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                logger.error("Failed to get access token: {}", response.statusCode());
                return Optional.empty();
            }

            return parseSessionInfo(response.body());
        } catch (Exception e) {
            logger.error("Error exchanging code for token {}", e);
            return Optional.empty();
        }
    }

    /**
     * Builds an HTTP request to exchange the authorization code for an access
     * token.
     *
     * @param tokenUrl The URL where the token exchange request will be sent.
     * @param code     The authorization code to use in the exchange.
     * @return An HttpRequest object configured for token exchange.
     */
    private HttpRequest buildTokenRequest(String tokenUrl, String code) {
        var formData = buildFormData(code);

        return HttpRequest.newBuilder()
                .uri(URI.create(tokenUrl))
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formData))
                .build();
    }

    /**
     * Constructs form data required for exchanging the authorization code.
     *
     * @param code The authorization code to include in the request body.
     * @return Form-encoded string representing the data to send.
     */
    private String buildFormData(String code) {
        var params = Map.of(
                "code", code,
                "client_id", config.clientId(),
                "client_secret", config.clientSecret(),
                "redirect_uri", config.callback(),
                "grant_type", config.grantType());

        return params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" +
                        URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    /**
     * Parses the JSON response from an OAuth provider to extract session
     * information.
     *
     * @param json The raw JSON response containing the access token and expiration
     *             time.
     * @return An Optional wrapping a SessionInfo object if parsing was successful.
     */
    private Optional<SessionInfo> parseSessionInfo(String json) {
        var accessToken = JsonParser.parseString(json, "access_token");

        var expiresAt = JsonParser.parseInt(json, "expires_in");
        if (expiresAt <= 0) {
            expiresAt = 3600 * 8; // Default to 8 hour if not specified
        }

        var session = new SessionInfo("", "", "", "", accessToken, expiresAt);
        return Optional.of(session);
    }

    /**
     * Retrieves user information using the access token provided by the OAuth
     * provider.
     *
     * @param userInfoURL The endpoint to fetch user profile data from.
     * @param accessToken The access token used for authorization.
     * @return An Optional wrapping the raw JSON response from the user info
     *         endpoint.
     */
    @Override
    public Optional<String> getUserInfo(String userInfoURL, String accessToken) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(userInfoURL))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .build();

        try {
            HttpResponse<String> response = HttpClient.newHttpClient().send(request,
                    HttpResponse.BodyHandlers.ofString());
                    
            return Optional.ofNullable(response.body());
        } catch (IOException | InterruptedException e) {
            logger.error("Failed to get user info {}", e.getLocalizedMessage());
            return Optional.empty();
        }
    }

    /**
     * Handles the OAuth callback and attempts to finalize the authentication
     * process.
     * It retrieves the authorization code, exchanges it for a token, and extracts
     * user info.
     *
     * @param exchange The HTTP exchange representing the incoming callback request.
     * @return An Optional containing session info if successful, otherwise empty.
     */
    @Override
    public Optional<SessionInfo> callback(Context ctx) {
        return getCode(ctx)
                .flatMap(this::exchangeCodeForToken)
                .map(this::extractUserInfo);
    }

    /**
     * Extracts the authorization code and state from the HTTP exchange's query
     * parameters.
     * Validates that the state matches the expected value to prevent CSRF attacks.
     *
     * @param exchange The HTTP exchange containing the callback query parameters.
     * @return An Optional wrapping the authorization code if valid, otherwise
     *         empty.
     */
    protected Optional<String> getCode(Context ctx) {
        String uri = ctx.request().uri();
        QueryStringDecoder decoder = new QueryStringDecoder(uri);
        Map<String, String> params = queryToMap(decoder.rawQuery());

        Optional<String> stateOption = Optional.ofNullable(params.get("state"))
                .filter(state -> !state.isEmpty());

        if (!stateOption.isPresent() || !stateOption.get().equals(this.state)) {
            logger.error("No state provided");
            // HttpUtils.sendResponse(exchange, "No state provided", 400);
            return Optional.empty();
        }

        return Optional.ofNullable(params.get("code"))
                .filter(code -> !code.isEmpty());
    }

    /**
     * Abstract method to extract user information from session info.
     * Subclasses should override this to customize how user data is parsed or
     * stored.
     *
     * @param sessionInfo The session info that includes the access token.
     * @return SessionInfo populated with user details if successful.
     */
    protected abstract SessionInfo extractUserInfo(SessionInfo sessionInfo);

}
