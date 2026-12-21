package com.shieldpay.fraud.observe;

import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks card numbers and personal data in free text: the masks of configs/observability/logging.yaml, in the same order.
 *
 * <p>The services do not log such data; this is the net below. It errs towards masking: a 10-digit amount that looks like a
 * phone number is masked too. A number is only taken for a card or an Aadhaar number when its check digit fits, so ids and
 * amounts of 13 to 19 digits mostly stay readable.
 */
public final class Masker {

    /** One mask: where to look, an optional check of the found digits, and the replacement ($1 refers to group 1). */
    public record Mask(String id, Pattern pattern, Predicate<String> check, String replacement) {}

    private static final String OCTET = "(?:25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])";

    private static final List<Mask> MASKS = List.of(
            new Mask("card-number", Pattern.compile("(?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9])"), Masker::luhn, "[card]"),
            new Mask("aadhaar", Pattern.compile("(?<![0-9])[2-9][0-9]{3}[ -]?[0-9]{4}[ -]?[0-9]{4}(?![0-9])"), Masker::verhoeff, "[aadhaar]"),
            new Mask("tax-pan", Pattern.compile("(?<![A-Za-z0-9])[A-Z]{3}[ABCFGHLJPT][A-Z][0-9]{4}[A-Z](?![A-Za-z0-9])"), s -> true, "[tax-id]"),
            new Mask("email", Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), s -> true, "[email]"),
            new Mask("phone", Pattern.compile("(?:\\+|00)91[ -]?[6-9][0-9]{4}[ -]?[0-9]{5}(?![0-9])"), s -> true, "[phone]"),
            new Mask("token", Pattern.compile("(?:eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*|(?i:bearer)\\s+[A-Za-z0-9._~+/-]{10,}=*)"), s -> true, "[token]"),
            new Mask("secret", Pattern.compile("(?i)\\b(password|passwd|secret|api[_-]?key|private[_-]?key)\\s*[=:]\\s*[^\\s,;]+"), s -> true, "$1=[secret]"),
            new Mask("ipv4", Pattern.compile("(?<![0-9.])(" + OCTET + "\\." + OCTET + "\\." + OCTET + ")\\." + OCTET + "(?![0-9.])"), s -> true, "$1.0"));

    private Masker() {}

    public static List<String> ids() {
        return MASKS.stream().map(Mask::id).toList();
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        for (Mask m : MASKS) {
            out = apply(m, out);
        }
        return out;
    }

    private static String apply(Mask m, String text) {
        Matcher matcher = m.pattern().matcher(text);
        if (!matcher.find()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        do {
            String found = matcher.group();
            String digits = found.replaceAll("[^0-9]", "");
            matcher.appendReplacement(out, m.check().test(digits) ? m.replacement() : Matcher.quoteReplacement(found));
        } while (matcher.find());
        matcher.appendTail(out);
        return out.toString();
    }

    static boolean luhn(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int d = digits.charAt(digits.length() - 1 - i) - '0';
            if (i % 2 == 1) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
        }
        return sum % 10 == 0;
    }

    private static final int[][] D = {{0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, {1, 2, 3, 4, 0, 6, 7, 8, 9, 5}, {2, 3, 4, 0, 1, 7, 8, 9, 5, 6}, {3, 4, 0, 1, 2, 8, 9, 5, 6, 7},
        {4, 0, 1, 2, 3, 9, 5, 6, 7, 8}, {5, 9, 8, 7, 6, 0, 4, 3, 2, 1}, {6, 5, 9, 8, 7, 1, 0, 4, 3, 2}, {7, 6, 5, 9, 8, 2, 1, 0, 4, 3}, {8, 7, 6, 5, 9, 3, 2, 1, 0, 4},
        {9, 8, 7, 6, 5, 4, 3, 2, 1, 0}};
    private static final int[][] P = {{0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, {1, 5, 7, 6, 2, 8, 3, 0, 9, 4}, {5, 8, 0, 3, 7, 9, 6, 1, 4, 2}, {8, 9, 1, 6, 0, 4, 3, 5, 2, 7},
        {9, 4, 5, 3, 1, 2, 6, 8, 7, 0}, {4, 2, 8, 6, 5, 7, 3, 9, 0, 1}, {2, 7, 9, 3, 8, 0, 6, 4, 1, 5}, {7, 0, 4, 6, 9, 1, 3, 2, 5, 8}};

    /** Check digit of Aadhaar numbers. */
    static boolean verhoeff(String digits) {
        int c = 0;
        for (int i = 0; i < digits.length(); i++) {
            c = D[c][P[i % 8][digits.charAt(digits.length() - 1 - i) - '0']];
        }
        return c == 0;
    }
}
