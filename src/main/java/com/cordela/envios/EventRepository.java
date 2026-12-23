package com.cordela.envios;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class EventRepository {
    private final JdbcTemplate jdbc;

    public EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private ShipmentEvent map(ResultSet rs, int row) throws SQLException {
        return new ShipmentEvent(rs.getObject("id", UUID.class), rs.getString("guide"),
                rs.getLong("version"), rs.getString("state"),
                ShipmentEvent.Status.valueOf(rs.getString("status")), rs.getInt("attempts"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("detail"));
    }

    public Optional<ShipmentEvent> find(UUID id) {
        return jdbc.query("SELECT * FROM shipment_events WHERE id = ?", this::map, id)
                .stream().findFirst();
    }

    @Transactional
    public ShipmentEvent register(UUID id, String guide, String state) {
        jdbc.update("INSERT INTO shipments (guide) VALUES (?) ON CONFLICT DO NOTHING", guide);
        // Serialize changes for this guide so version and current state advance together.
        long version = jdbc.queryForObject(
                "SELECT version FROM shipments WHERE guide = ? FOR UPDATE", Long.class, guide) + 1;
        int inserted = jdbc.update("""
                INSERT INTO shipment_events (id, guide, version, state, status)
                VALUES (?, ?, ?, ?, 'PENDING') ON CONFLICT (id) DO NOTHING
                """, id, guide, version, state);
        ShipmentEvent event = find(id).orElseThrow();
        if (!event.guide().equals(guide) || !event.state().equals(state)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ID de evento reutilizado con otros datos");
        }
        if (inserted == 1) {
            jdbc.update("UPDATE shipments SET version = ?, current_state = ? WHERE guide = ?",
                    version, state, guide);
        }
        return event;
    }

    @Transactional
    public Optional<ShipmentEvent> claimNext() {
        // Any earlier unconfirmed event blocks this guide, including rejected events.
        return jdbc.query("""
                WITH candidate AS (
                    SELECT e.id FROM shipment_events e
                    WHERE e.status = 'PENDING' AND e.next_attempt_at <= CURRENT_TIMESTAMP
                    AND NOT EXISTS (
                        SELECT 1 FROM shipment_events previous
                        WHERE previous.guide = e.guide AND previous.version < e.version
                        AND previous.status <> 'CONFIRMED'
                    )
                    ORDER BY e.created_at, e.id LIMIT 1 FOR UPDATE OF e SKIP LOCKED
                )
                UPDATE shipment_events e SET status = 'IN_FLIGHT', attempts = attempts + 1
                FROM candidate WHERE e.id = candidate.id RETURNING e.*
                """, this::map).stream().findFirst();
    }

    public void finish(UUID id, ShipmentEvent.Status status, String detail, Duration delay) {
        jdbc.update("""
                UPDATE shipment_events SET status = ?, detail = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 millisecond')
                WHERE id = ? AND status = 'IN_FLIGHT'
                """, status.name(), detail, delay.toMillis(), id);
    }

    public void recoverInterruptedAttempts() {
        // Single-instance demo: a previous process may have sent the request before dying.
        jdbc.update("""
                UPDATE shipment_events SET status = 'UNCERTAIN', detail = 'Proceso interrumpido durante el intento'
                WHERE status = 'IN_FLIGHT'
                """);
    }
}
