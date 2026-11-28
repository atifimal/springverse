-- A few products to play with right after startup.
INSERT INTO products (sku, name, description, category, price, stock, version, updated_at)
VALUES ('KB-001', 'Mechanical Keyboard', 'Tenkeyless, brown switches', 'peripherals', 89.90, 25, 0, now()),
       ('MS-001', 'Wireless Mouse', 'Ergonomic, 2.4 GHz', 'peripherals', 34.50, 60, 0, now()),
       ('MN-001', '27" Monitor', '2560x1440, 144 Hz', 'displays', 279.00, 10, 0, now()),
       ('MN-002', '32" 4K Monitor', '3840x2160, USB-C', 'displays', 449.00, 5, 0, now()),
       ('HS-001', 'Headset', 'Closed-back, detachable mic', 'audio', 59.99, 40, 0, now());
