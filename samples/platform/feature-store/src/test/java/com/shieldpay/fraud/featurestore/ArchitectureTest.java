package com.shieldpay.fraud.featurestore;

import com.shieldpay.fraud.architecture.HexagonalRules;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    @Test
    void dependenciesPointInwards() {
        HexagonalRules.checkService("com.shieldpay.fraud.featurestore");
    }
}
