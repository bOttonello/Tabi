ALTER TABLE restaurant_orders
    ADD COLUMN priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL';

ALTER TABLE restaurant_orders
    ADD COLUMN priority_updated_by BIGINT REFERENCES app_users(id);

ALTER TABLE restaurant_orders
    ADD COLUMN priority_updated_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE restaurant_orders
    ADD COLUMN delivered_by BIGINT REFERENCES app_users(id);

ALTER TABLE restaurant_orders
    ADD COLUMN delivered_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE restaurant_orders
    ADD CONSTRAINT restaurant_orders_priority_ck CHECK (priority IN ('NORMAL', 'URGENT'));

-- Historical completed orders stay closed; delivery times cannot be inferred.
CREATE INDEX restaurant_orders_service_date_ix ON restaurant_orders (restaurant_id, service_date);
