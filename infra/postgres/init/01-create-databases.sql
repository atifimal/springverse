-- Runs once, when the postgres volume is empty. orders_db is created by POSTGRES_DB.
-- After adding a database here, recreate the volume: docker compose -f infra/docker-compose.yml down -v
CREATE DATABASE audit_db OWNER springverse;
CREATE DATABASE notification_db OWNER springverse;
CREATE DATABASE product_db OWNER springverse;
