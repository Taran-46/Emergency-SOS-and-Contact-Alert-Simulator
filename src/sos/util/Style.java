package sos.util;

/** Small ANSI helpers. Colour is opt-in so redirected output stays clean. */
public final class Style {

    private static final boolean COLOR = detect();

    private Style() {
    }

    private static boolean detect() {
        if (System.getProperty("sos.color") != null) {
            return Boolean.parseBoolean(System.getProperty("sos.color"));
        }
        String term = System.getenv("WT_SESSION");
        String ansi = System.getenv("TERM");
        return term != null || (ansi != null && !ansi.contains("dumb"));
    }

    private static String wrap(String code, String text) {
        return COLOR ? "\u001B[" + code + "m" + text + "\u001B[0m" : text;
    }

    public static String bold(String text) {
        return wrap("1", text);
    }

    public static String dim(String text) {
        return wrap("2", text);
    }

    public static String red(String text) {
        return wrap("91", text);
    }

    public static String green(String text) {
        return wrap("92", text);
    }

    public static String yellow(String text) {
        return wrap("93", text);
    }

    public static String blue(String text) {
        return wrap("94", text);
    }

    public static String magenta(String text) {
        return wrap("95", text);
    }

    public static String cyan(String text) {
        return wrap("96", text);
    }

    /** Strips ANSI escapes so table widths are measured on visible text. */
    public static String plain(String text) {
        return text == null ? "" : text.replaceAll("\u001B\\[[;\\d]*m", "");
    }
}
