package com.shieldpay.fraud.card;

/** A card number or a network token in memory. Prints itself masked, so that it cannot reach a log by accident. */
public final class CardNumber {

    private final String digits;

    private CardNumber(String digits) {
        this.digits = digits;
    }

    /** Accepts 12 to 19 digits with a correct check digit. The message never contains the number. */
    public static CardNumber of(String digits) {
        if (digits.length() < 12 || digits.length() > 19 || !digits.chars().allMatch(c -> c >= '0' && c <= '9') || !checkDigit(digits)) {
            throw new IllegalArgumentException("not a card number");
        }
        return new CardNumber(digits);
    }

    private static boolean checkDigit(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int d = digits.charAt(digits.length() - 1 - i) - '0';
            sum += i % 2 == 0 ? d : d * 2 - (d > 4 ? 9 : 0);
        }
        return sum % 10 == 0;
    }

    /** 8 digits for numbers of 16 and more, else 6. Together with the last four this is what may be kept of a number. */
    public String bin() {
        return digits.substring(0, digits.length() >= 16 ? 8 : 6);
    }

    public String lastFour() {
        return digits.substring(digits.length() - 4);
    }

    String digits() {
        return digits;
    }

    @Override
    public String toString() {
        return bin() + "*".repeat(digits.length() - bin().length() - 4) + lastFour();
    }
}
