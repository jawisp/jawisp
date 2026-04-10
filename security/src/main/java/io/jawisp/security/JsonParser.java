package io.jawisp.security;

public class JsonParser {

    public static String parseString(String json, String key) {
        // Find the key
        String searchKey = "\"" + key + "\":";
        int keyIndex = json.indexOf(searchKey);
        if (keyIndex == -1) {
            return null;
        }

        // Find the start of the value (after the colon)
        int valueStart = keyIndex + searchKey.length();

        // Skip whitespace
        while (valueStart < json.length() && Character.isWhitespace(json.charAt(valueStart))) {
            valueStart++;
        }

        // Handle string values (start with quote)
        if (valueStart < json.length() && json.charAt(valueStart) == '"') {
            int startQuote = valueStart;
            int endQuote = json.indexOf('"', startQuote + 1);

            // Handle escaped quotes
            while (endQuote != -1 && endQuote > 0 && json.charAt(endQuote - 1) == '\\') {
                endQuote = json.indexOf('"', endQuote + 1);
            }

            if (endQuote != -1) {
                return json.substring(startQuote + 1, endQuote);
            }
        }

        return null;
    }

    public static int parseInt(String json, String key) {
        // Find the key
        String searchKey = "\"" + key + "\":";
        int keyIndex = json.indexOf(searchKey);
        if (keyIndex == -1) {
            return -1;
        }

        // Find the start of the value (after the colon)
        int valueStart = keyIndex + searchKey.length();

        // Skip whitespace
        while (valueStart < json.length() && Character.isWhitespace(json.charAt(valueStart))) {
            valueStart++;
        }

        // Find the end of the number (space or comma or })
        int valueEnd = valueStart;
        while (valueEnd < json.length() &&
                (Character.isDigit(json.charAt(valueEnd)) || json.charAt(valueEnd) == '-')) {
            valueEnd++;
        }

        try {
            return Integer.parseInt(json.substring(valueStart, valueEnd).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}