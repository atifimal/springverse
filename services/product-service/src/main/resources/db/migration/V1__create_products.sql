CREATE TABLE products
(
    id          BIGSERIAL PRIMARY KEY,
    sku         VARCHAR(64)    NOT NULL UNIQUE,
    name        VARCHAR(255)   NOT NULL,
    description VARCHAR(2000),
    category    VARCHAR(64)    NOT NULL,
    price       NUMERIC(12, 2) NOT NULL,
    stock       INT            NOT NULL CHECK (stock >= 0),
    version     BIGINT         NOT NULL,
    updated_at  TIMESTAMPTZ    NOT NULL
);

CREATE INDEX idx_products_category ON products (category, name);
