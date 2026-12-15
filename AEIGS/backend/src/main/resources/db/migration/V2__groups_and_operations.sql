CREATE TABLE family_group (
    id uuid PRIMARY KEY,
    owner uuid NOT NULL UNIQUE REFERENCES account(id) ON DELETE CASCADE,
    invite_hash char(64) UNIQUE,
    invite_expiry timestamptz
);
CREATE TABLE family_member (
    account_id uuid PRIMARY KEY REFERENCES account(id) ON DELETE CASCADE,
    group_id uuid NOT NULL REFERENCES family_group(id) ON DELETE CASCADE,
    sharing_since timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX family_member_group ON family_member(group_id);
CREATE TABLE facility_status (
    osm_node bigint PRIMARY KEY CHECK(osm_node>0),
    status text NOT NULL CHECK(status IN ('open','closed','unknown')),
    source text NOT NULL,
    verified timestamptz NOT NULL DEFAULT now(),
    expires timestamptz NOT NULL
);
CREATE TABLE moderation_audit (
    sequence bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    action text NOT NULL,
    target text NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT now()
);
