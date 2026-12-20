package com.shieldpay.fraud.graph;

import com.shieldpay.fraud.architecture.HexagonalRules;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    @Test
    void theCoreIsPlainJava() {
        HexagonalRules.checkCore("com.shieldpay.fraud.graph");
    }
}
