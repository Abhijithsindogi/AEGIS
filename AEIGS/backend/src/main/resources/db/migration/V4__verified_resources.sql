CREATE TABLE resource (
    id uuid PRIMARY KEY,
    name text NOT NULL,
    category text NOT NULL,
    position geography(Point,4326) NOT NULL,
    phone text NOT NULL,
    source text NOT NULL,
    status text NOT NULL,
    verified timestamptz NOT NULL DEFAULT now(),
    expires timestamptz NOT NULL
);
CREATE INDEX resource_position ON resource USING gist(position);
