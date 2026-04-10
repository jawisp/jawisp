package io.jawisp.security;

/**
 * Represents a user entity in the system.
 * 
 * This record encapsulates the core information about a user including their
 * unique identifier, personal details, and profile information.
 * 
 * @param id      The unique identifier for the user
 * @param name    The full name of the user
 * @param email   The email address associated with the user account
 * @param avatar  The URL or path to the user's avatar/image
 */
public record User(String id, String name, String email, String avatar, String language) {
    /**
     * Serializes this User record to a JSON string.
     * 
     * @return A JSON string representation of this User.
     */
    public String toJson() {
        return "{" +
            "\"id\":" + toJsonValue(id) + "," +
            "\"name\":" + toJsonValue(name) + "," +
            "\"email\":" + toJsonValue(email) + "," +
            "\"avatar\":" + toJsonValue(avatar) +
            "\"language\":" + toJsonValue(language) +
            "}";
    }

    /**
     * Converts a String value to its JSON representation, handling null and escaping.
     * 
     * @param value The string value to convert.
     * @return The JSON value as a string.
     */
    private static String toJsonValue(String value) {
        if (value == null) {
            return "null";
        }
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}