CREATE TABLE road_observation (
    osm_way bigint PRIMARY KEY CHECK(osm_way>0),
    verified_closed boolean NOT NULL,
    exposure double precision NOT NULL CHECK(exposure BETWEEN 0 AND 1),
    uncertainty double precision NOT NULL CHECK(uncertainty BETWEEN 0 AND 1),
    source text NOT NULL,
    observed timestamptz NOT NULL,
    expires timestamptz NOT NULL CHECK(expires>observed)
);
