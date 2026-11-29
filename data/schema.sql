PRAGMA application_id = 1414548308;
PRAGMA user_version = 1;
PRAGMA foreign_keys = ON;
CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
CREATE TABLE agency (name TEXT NOT NULL, timezone TEXT NOT NULL);
CREATE TABLE stops (
 stop_id TEXT PRIMARY KEY, code TEXT NOT NULL, name TEXT NOT NULL,
 latitude REAL NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude REAL NOT NULL CHECK(longitude BETWEEN -180 AND 180)
) WITHOUT ROWID;
CREATE INDEX stop_code ON stops(code);
CREATE TABLE routes (
 route_id TEXT PRIMARY KEY, short_name TEXT NOT NULL, long_name TEXT NOT NULL,
 type INTEGER NOT NULL CHECK(type IN (0,3)), color TEXT NOT NULL, text_color TEXT NOT NULL
) WITHOUT ROWID;
CREATE TABLE services (service_id TEXT PRIMARY KEY) WITHOUT ROWID;
CREATE TABLE calendar (
 service_id TEXT PRIMARY KEY REFERENCES services(service_id), weekday_mask INTEGER NOT NULL,
 start_day INTEGER NOT NULL, end_day INTEGER NOT NULL CHECK(end_day>=start_day)
) WITHOUT ROWID;
CREATE TABLE calendar_dates (
 service_id TEXT NOT NULL REFERENCES services(service_id), day INTEGER NOT NULL,
 exception INTEGER NOT NULL CHECK(exception IN (1,2)), PRIMARY KEY(service_id,day)
) WITHOUT ROWID;
CREATE TABLE trips (
 trip_id TEXT PRIMARY KEY, route_id TEXT NOT NULL REFERENCES routes(route_id),
 service_id TEXT NOT NULL REFERENCES services(service_id), headsign TEXT NOT NULL,
 direction INTEGER CHECK(direction IN (0,1))
) WITHOUT ROWID;
CREATE TABLE stop_times (
 trip_id TEXT NOT NULL REFERENCES trips(trip_id), sequence INTEGER NOT NULL CHECK(sequence>=0),
 stop_id TEXT NOT NULL REFERENCES stops(stop_id),
 arrival_seconds INTEGER NOT NULL CHECK(arrival_seconds BETWEEN 0 AND 172799),
 departure_seconds INTEGER NOT NULL CHECK(departure_seconds BETWEEN arrival_seconds AND 172799),
 pickup INTEGER NOT NULL CHECK(pickup IN (0,1)), dropoff INTEGER NOT NULL CHECK(dropoff IN (0,1)),
 timepoint INTEGER NOT NULL CHECK(timepoint IN (0,1)), PRIMARY KEY(trip_id,sequence)
) WITHOUT ROWID;
CREATE INDEX departures_by_stop ON stop_times(stop_id,departure_seconds);
CREATE INDEX trips_by_service ON trips(service_id);
