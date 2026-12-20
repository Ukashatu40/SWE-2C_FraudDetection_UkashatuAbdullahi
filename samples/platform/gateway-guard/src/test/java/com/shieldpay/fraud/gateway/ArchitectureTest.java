package com.shieldpay.fraud.gateway;

import com.shieldpay.fraud.architecture.HexagonalRules;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    @Test
    void dependenciesPointInwards() {
        HexagonalRules.checkService("com.shieldpay.fraud.gateway");
    }
}
