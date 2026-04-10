package io.jawisp.security;

/**
 * Configuration record for authentication providers.
 * 
 * This record holds the essential configuration parameters required to
 * authenticate with external providers such as OAuth2 services.
 * 
 * @param clientId     The client identifier provided by the authentication
 *                     provider
 * @param clientSecret The client secret provided by the authentication provider
 * @param callback     The callback URL used for redirecting after
 *                     authentication
 * @param authUrl      The authorization endpoint URL for the authentication provider
 * @param tokenUrl     The token endpoint URL for exchanging authorization codes for tokens
 * @param userUrl      The user information endpoint URL for retrieving user details
 * 
 * @author Taras Chornyi
 * @since 1.0.25
 */
public record ProviderConfig(
    String clientId, 
    String clientSecret, 
    String clientScope, 
    String responseType, 
    String accessType, 
    String grantType, 
    String callback,
    String authUrl, 
    String tokenUrl,
    String userUrl
) {
}