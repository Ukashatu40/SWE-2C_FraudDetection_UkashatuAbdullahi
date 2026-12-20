package com.shieldpay.fraud.risk;

import com.shieldpay.fraud.architecture.HexagonalRules;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    @Test
    void dependenciesPointInwards() {
        HexagonalRules.checkCore("com.shieldpay.fraud.risk");
    }
}
