package sos.util;

import java.util.Locale;

/** Formatting and validation helpers shared by the console layer. */
public final class Text {

    private Text() {
    }

    public static String title(String text, int width) {
        String body = " " + text + " ";
        int side = Math.max(0, width - body.length());
        int left = side / 2;
        int right = side - left;
        return "|" + "-".repeat(left) + body + "-".repeat(right) + "|";
    }

    public static String rule(char fill, int width) {
        return String.valueOf(fill).repeat(width);
    }

    public static String center(String text, int width) {
        String plain = Style.plain(text);
        if (plain.length() >= width) {
            return text;
        }
        int padding = width - plain.length();
        int left = padding / 2;
        return " ".repeat(left) + text + " ".repeat(padding - left);
    }

    public static String pad(String text, int width) {
        String plain = Style.plain(text);
        if (plain.length() >= width) {
            return text;
        }
        return text + " ".repeat(width - plain.length());
    }

    public static String capitalize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.substring(0, 1).toUpperCase(Locale.ENGLISH) + trimmed.substring(1);
    }

    public static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Math.max(0, max - 3)) + "...";
    }

    public static boolean isValidPhone(String phone) {
        if (phone == null) {
            return false;
        }
        String cleaned = phone.replaceAll("[\\s\\-()+]", "");
        // 3 digits allows short emergency codes such as 102 or 112
        return cleaned.matches("\\d{3,15}");
    }

    public static boolean isValidEmail(String email) {
        return email != null && email.matches("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$");
    }

    public static String normalizePhone(String phone) {
        return phone == null ? "" : phone.replaceAll("[^\\d]", "");
    }

    /**
     * Compares two numbers ignoring formatting. When both have at least 10
     * digits the trailing 10 are compared, so "+91 90000 00001" matches
     * "9000000001". Shorter codes such as 102 must match exactly.
     */
    public static boolean sameNumber(String a, String b) {
        String left = normalizePhone(a);
        String right = normalizePhone(b);
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        if (left.length() >= 10 && right.length() >= 10) {
            return left.substring(left.length() - 10).equals(right.substring(right.length() - 10));
        }
        return left.equals(right);
    }
}
