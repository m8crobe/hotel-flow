-- Runs once on a new volume. Flyway owns objects, the application only uses them.
\getenv owner_password HOTEL_OWNER_PASSWORD
\getenv app_password HOTEL_APP_PASSWORD
CREATE ROLE hotel_owner LOGIN PASSWORD :'owner_password';
CREATE ROLE hotel_app LOGIN PASSWORD :'app_password';
ALTER DATABASE hotel_flow OWNER TO hotel_owner;
ALTER DEFAULT PRIVILEGES FOR ROLE hotel_owner GRANT USAGE ON SCHEMAS TO hotel_app;
ALTER DEFAULT PRIVILEGES FOR ROLE hotel_owner GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO hotel_app;
ALTER DEFAULT PRIVILEGES FOR ROLE hotel_owner GRANT USAGE, SELECT ON SEQUENCES TO hotel_app;
