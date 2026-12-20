package com.shieldpay.fraud.ml;

import com.shieldpay.fraud.architecture.HexagonalRules;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    @Test
    void dependenciesPointInwards() {
        HexagonalRules.checkCore("com.shieldpay.fraud.ml");
    }
}
