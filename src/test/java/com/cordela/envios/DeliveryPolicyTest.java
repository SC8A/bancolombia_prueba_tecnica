package com.cordela.envios;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static com.cordela.envios.DeliveryPolicy.Outcome.*;
import static com.cordela.envios.ShipmentEvent.Status.*;

class DeliveryPolicyTest {
    private final DeliveryPolicy policy = new DeliveryPolicy(3, 250);

    @Test
    void classifiesOnlyExplicitContractGuarantees() {
        assertThat(policy.classify(200, "APPLIED")).isEqualTo(APPLIED);
        assertThat(policy.classify(422, "NOT_APPLIED")).isEqualTo(DeliveryPolicy.Outcome.REJECTED);
        assertThat(policy.classify(503, "NOT_APPLIED")).isEqualTo(SAFE_RETRY);
        assertThat(policy.classify(503, null)).isEqualTo(UNKNOWN);
        assertThat(policy.classify(200, null)).isEqualTo(UNKNOWN);
    }

    @Test
    void retriesSafelyWithIncreasingDelayAndLimit() {
        assertThat(policy.decide(SAFE_RETRY, 1)).isEqualTo(new DeliveryPolicy.Decision(PENDING, Duration.ofMillis(250)));
        assertThat(policy.decide(SAFE_RETRY, 2)).isEqualTo(new DeliveryPolicy.Decision(PENDING, Duration.ofMillis(500)));
        assertThat(policy.decide(SAFE_RETRY, 3).status()).isEqualTo(EXHAUSTED);
    }

    @Test
    void unknownAndDefinitiveRejectionsDoNotRetry() {
        assertThat(policy.decide(UNKNOWN, 1).status()).isEqualTo(UNCERTAIN);
        assertThat(policy.decide(DeliveryPolicy.Outcome.REJECTED, 1).status())
                .isEqualTo(ShipmentEvent.Status.REJECTED);
        assertThat(policy.decide(APPLIED, 1).status()).isEqualTo(CONFIRMED);
    }
}
