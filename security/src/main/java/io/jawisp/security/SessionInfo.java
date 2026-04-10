package io.jawisp.security;

/**
 * Record representing session information for authenticated users.
 * 
 * This record contains all essential information about a user's authentication session,
 * including user details and token information for session management.
 * 
 * @param id User's unique identifier
 * @param name User's full name
 * @param email User's email address
 * @param avatar URL or path to user's avatar image
 * @param accessToken Authentication token for API requests
 * @param expiredAt Unix timestamp indicating when the session expires
 * 
 * @author Taras Chornyi
 * @since 1.0.25
 */
public record SessionInfo(
    String id, 
    String name, 
    String email, 
    String avatar, 
    String accessToken, 
    int expiredAt 
) {
    
}