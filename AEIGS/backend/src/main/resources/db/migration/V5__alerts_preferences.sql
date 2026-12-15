-- Official CAP alerts are reference data, never inferred by the service.
CREATE TABLE official_alert (
    alert_id text PRIMARY KEY,
    source_url text NOT NULL UNIQUE,
    sender text NOT NULL,
    sent timestamptz NOT NULL,
    msg_type text NOT NULL,
    event text NOT NULL,
    severity text NOT NULL,
    urgency text NOT NULL,
    certainty text NOT NULL,
    area_desc text NOT NULL,
    effective timestamptz,
    onset timestamptz,
    expires timestamptz,
    instructions text NOT NULL DEFAULT '',
    ingested timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX official_alert_expires ON official_alert(expires);

CREATE TABLE alert_ingest_run (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    started timestamptz NOT NULL DEFAULT now(),
    finished timestamptz,
    ok boolean NOT NULL DEFAULT false,
    detail text NOT NULL DEFAULT ''
);

-- Optional cross-device settings only. Personal emergency data is never sent here.
CREATE TABLE device_preference (
    owner uuid PRIMARY KEY REFERENCES account(id) ON DELETE CASCADE,
    locale text NOT NULL DEFAULT 'en' CHECK(locale IN ('en','kn','hi')),
    radius_km int NOT NULL DEFAULT 15 CHECK(radius_km BETWEEN 10 AND 15),
    movement_km int NOT NULL DEFAULT 3 CHECK(movement_km BETWEEN 2 AND 3),
    wifi_only boolean NOT NULL DEFAULT true,
    auto_cache boolean NOT NULL DEFAULT true,
    updated timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE field_event ADD COLUMN assistance_state text NOT NULL DEFAULT 'stored'
    CHECK(assistance_state IN ('stored','acknowledged','completed'));
CREATE INDEX field_event_pending ON field_event(owner,kind,received);
