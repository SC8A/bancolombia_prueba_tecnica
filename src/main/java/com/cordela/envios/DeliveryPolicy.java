package com.cordela.envios;

import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import static com.cordela.envios.ShipmentEvent.Status.*;

@Component
public class DeliveryPolicy {
    enum Outcome { APPLIED, REJECTED, SAFE_RETRY, UNKNOWN }
    record Decision(ShipmentEvent.Status status, Duration delay) {}
    private final int maxAttempts;
    private final Duration initialDelay;

    public DeliveryPolicy(@Value("${crm.max-attempts}") int maxAttempts,
                          @Value("${crm.retry-delay-ms}") long initialDelayMs) {
        if (maxAttempts < 1 || initialDelayMs < 1) {
            throw new IllegalArgumentException("Configuración de reintentos inválida");
        }
        this.maxAttempts = maxAttempts;
        this.initialDelay = Duration.ofMillis(initialDelayMs);
    }

    Outcome classify(int status, String crmOutcome) {
        if (status == 200 && "APPLIED".equals(crmOutcome)) return Outcome.APPLIED;
        if (status == 422 && "NOT_APPLIED".equals(crmOutcome)) return Outcome.REJECTED;
        if (status == 503 && "NOT_APPLIED".equals(crmOutcome)) return Outcome.SAFE_RETRY;
        return Outcome.UNKNOWN;
    }

    Decision decide(Outcome outcome, int attempts) {
        return switch (outcome) {
            case APPLIED -> new Decision(CONFIRMED, Duration.ZERO);
            case REJECTED -> new Decision(REJECTED, Duration.ZERO);
            case UNKNOWN -> new Decision(UNCERTAIN, Duration.ZERO);
            case SAFE_RETRY -> attempts >= maxAttempts
                    ? new Decision(EXHAUSTED, Duration.ZERO)
                    : new Decision(PENDING, initialDelay.multipliedBy(1L << Math.min(attempts - 1, 10)));
        };
    }
}
