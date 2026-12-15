CREATE EXTENSION IF NOT EXISTS postgis;
CREATE TABLE account (
    id uuid PRIMARY KEY,
    token_hash char(64) UNIQUE NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE field_event (
    owner uuid NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    id uuid NOT NULL,
    kind text NOT NULL CHECK(kind IN ('assistance','report','checkin')),
    description text NOT NULL CHECK(length(description)<=1600),
    observed timestamptz NOT NULL,
    position geometry(Point,4326),
    received timestamptz NOT NULL DEFAULT now(),
    verification text NOT NULL DEFAULT 'unverified',
    PRIMARY KEY(owner,id)
);
CREATE INDEX field_event_position ON field_event USING gist(position);
