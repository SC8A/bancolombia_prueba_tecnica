CREATE TABLE IF NOT EXISTS shipments (
    guide TEXT PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    current_state TEXT
);

CREATE TABLE IF NOT EXISTS shipment_events (
    id UUID PRIMARY KEY,
    guide TEXT NOT NULL REFERENCES shipments(guide),
    version BIGINT NOT NULL,
    state TEXT NOT NULL,
    status TEXT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    detail TEXT,
    UNIQUE (guide, version)
);

CREATE INDEX IF NOT EXISTS shipment_events_pending
    ON shipment_events (next_attempt_at, created_at) WHERE status = 'PENDING';
