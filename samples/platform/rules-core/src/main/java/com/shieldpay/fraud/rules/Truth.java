package com.shieldpay.fraud.rules;

/**
 * Three-valued logic. A condition on a missing field is UNKNOWN, and NOT UNKNOWN is still UNKNOWN, so a lost
 * lookup can never make a rule trigger.
 */
public enum Truth {
    TRUE, FALSE, UNKNOWN;

    static Truth of(boolean value) {
        return value ? TRUE : FALSE;
    }

    Truth negate() {
        return switch (this) {
            case TRUE -> FALSE;
            case FALSE -> TRUE;
            case UNKNOWN -> UNKNOWN;
        };
    }
}
