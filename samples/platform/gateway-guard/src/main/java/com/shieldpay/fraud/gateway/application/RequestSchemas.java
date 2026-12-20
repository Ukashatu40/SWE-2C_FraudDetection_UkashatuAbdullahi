package com.shieldpay.fraud.gateway.application;

import java.util.List;

/** Port to the schemas of api-specs/openapi. */
public interface RequestSchemas {

    /**
     * {@code problems} names fields and rules, never values: a refused body can contain a card number in the wrong field.
     * {@code cardNumber}: the body has a card number.
     */
    record Body(List<String> problems, boolean cardNumber) {}

    Body check(String route, byte[] body);
}
