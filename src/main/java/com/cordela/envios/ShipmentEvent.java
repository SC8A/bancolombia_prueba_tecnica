package com.cordela.envios;

import java.time.Instant;
import java.util.UUID;

public record ShipmentEvent(UUID id, String guide, long version, String state,
                            Status status, int attempts, Instant createdAt, String detail) {
    public enum Status {
        PENDING, IN_FLIGHT, CONFIRMED, REJECTED, UNCERTAIN, EXHAUSTED
    }
}
