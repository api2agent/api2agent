package io.api2agent.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;

final class A2aNumbers {
    private A2aNumbers() {}

    static boolean representable(JsonNode value) {
        if (value.isNumber()) {
            double number = value.doubleValue();
            if (!Double.isFinite(number)) {
                return false;
            }
            var decimal = value.decimalValue();
            if (decimal.stripTrailingZeros().scale() <= 0) {
                return new BigDecimal(number).compareTo(decimal) == 0;
            }
            return BigDecimal.valueOf(number).compareTo(decimal) == 0;
        }
        for (var child : value) {
            if (!representable(child)) {
                return false;
            }
        }
        return true;
    }
}
