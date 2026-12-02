package sos.util;

import java.util.Scanner;

/**
 * Thin wrapper over Scanner that never throws on bad input and supports
 * "0" as a universal cancel inside sub-menus.
 */
public class Console {

    private final Scanner scanner;
    private boolean eof;

    public Console() {
        this.scanner = new Scanner(System.in);
    }

    /** True once the input stream has ended (Ctrl+Z / piped input exhausted). */
    public boolean isEof() {
        return eof;
    }

    public String readLine(String prompt) {
        System.out.print(prompt);
        System.out.flush();
        if (!scanner.hasNextLine()) {
            eof = true;
            return "";
        }
        return scanner.nextLine();
    }

    public String readText(String prompt) {
        return readLine(prompt).trim();
    }

    /** Repeats the prompt until the entered text passes {@code check}. */
    public String readValidated(String prompt, String hint, java.util.function.Predicate<String> check) {
        while (true) {
            String value = readText(prompt);
            if (value.isEmpty()) {
                if (eof) {
                    return "0";
                }
                System.out.println("  ! " + hint);
                continue;
            }
            if (check.test(value)) {
                return value;
            }
            System.out.println("  ! " + hint);
        }
    }

    /** Like readValidated, but a blank line is accepted and returned as "". */
    public String readValidatedAllowBlank(String prompt, String hint,
                                          java.util.function.Predicate<String> check) {
        while (true) {
            String value = readText(prompt);
            if (value.isEmpty() || check.test(value)) {
                return value;
            }
            System.out.println("  ! " + hint);
        }
    }

    public String readOptional(String prompt, String current) {
        String value = readText(prompt + (current == null || current.isBlank() ? ": " : " [" + current + "]: "));
        return value.isEmpty() ? current : value;
    }

    /** Returns Integer.MIN_VALUE when the user types 0 (cancel). */
    public int readInt(String prompt, int min, int max) {
        while (true) {
            String raw = readText(prompt).replaceAll("[^\\d-]", "");
            if (raw.isEmpty()) {
                if (eof) {
                    return min;
                }
                System.out.println("  ! Enter a number between " + min + " and " + max + ".");
                continue;
            }
            try {
                int value = Integer.parseInt(raw);
                if (value >= min && value <= max) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // fall through to the message below
            }
            System.out.println("  ! Enter a number between " + min + " and " + max + ".");
        }
    }

    public int readInt(String prompt) {
        return readInt(prompt, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /** Number in range, or -1 for cancel (also returned at end of input). */
    public int readOptionalInt(String prompt, int min, int max) {
        while (true) {
            String raw = readText(prompt);
            if (eof) {
                return -1;
            }
            if (raw.equals("0")) {
                return -1;
            }
            try {
                int value = Integer.parseInt(raw.trim());
                if (value >= min && value <= max) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // handled below
            }
            System.out.println("  ! Enter " + min + "-" + max + ", or 0 to cancel.");
        }
    }

    public boolean confirm(String prompt) {
        String answer = readText(prompt + " (y/n): ");
        return answer.equalsIgnoreCase("y") || answer.equalsIgnoreCase("yes");
    }

    public void pause() {
        readLine("\n  Press Enter to continue...");
    }
}
