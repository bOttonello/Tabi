ALTER TABLE products
    ADD COLUMN available BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE restaurant_orders
    ADD COLUMN table_number VARCHAR(40) NOT NULL DEFAULT '';

ALTER TABLE restaurant_orders
    ADD COLUMN notes VARCHAR(1000) NOT NULL DEFAULT '';

ALTER TABLE restaurant_orders
    ADD COLUMN updated_by BIGINT REFERENCES app_users(id);

ALTER TABLE restaurant_orders
    ADD COLUMN updated_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE restaurant_orders
    ADD COLUMN cancelled_by BIGINT REFERENCES app_users(id);

ALTER TABLE restaurant_orders
    ADD COLUMN cancelled_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE order_items
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'PENDING';

ALTER TABLE order_items
    ADD COLUMN notes VARCHAR(500) NOT NULL DEFAULT '';

ALTER TABLE order_items
    ADD COLUMN started_by BIGINT REFERENCES app_users(id);

ALTER TABLE order_items
    ADD COLUMN started_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE order_items
    ADD COLUMN completed_by BIGINT REFERENCES app_users(id);

ALTER TABLE order_items
    ADD COLUMN completed_at TIMESTAMP WITH TIME ZONE;

UPDATE order_items
SET status = 'COMPLETED'
WHERE order_id IN (
    SELECT id FROM restaurant_orders WHERE status = 'COMPLETED'
);

UPDATE restaurant_orders
SET status = 'OPEN'
WHERE status NOT IN ('OPEN', 'COMPLETED');

CREATE INDEX products_available_ix ON products (category_id, active, available);
CREATE INDEX order_items_order_status_ix ON order_items (order_id, status, display_order);
