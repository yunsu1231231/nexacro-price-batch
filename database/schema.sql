-- Schema for the price batch-change system (MySQL 8.0).
-- Re-runnable: drops and recreates everything. Used by tests, benchmark resets and localdb.sh reset.

DROP PROCEDURE IF EXISTS seed_products;
DROP TABLE IF EXISTS save_request;
DROP TABLE IF EXISTS product;

CREATE TABLE product (
  product_id   VARCHAR(20)     NOT NULL,
  product_name VARCHAR(100)    NOT NULL,
  category     VARCHAR(30)     NOT NULL,
  price        BIGINT          NOT NULL,
  version      INT             NOT NULL DEFAULT 0,
  updated_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT pk_product PRIMARY KEY (product_id),
  -- price: positive integer, at most 12 digits (SPEC §5)
  CONSTRAINT ck_product_price CHECK (price BETWEEN 1 AND 999999999999),
  INDEX ix_product_category (category),
  INDEX ix_product_name (product_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Idempotency record for batch saves (SPEC §4.3, ADR-004).
-- Written in the SAME transaction as the price updates, so "row exists" <=> "batch committed".
CREATE TABLE save_request (
  request_id   VARCHAR(64)  NOT NULL,
  strategy     VARCHAR(20)  NOT NULL,
  updated_rows INT          NOT NULL,
  -- SHA-256 of the submitted rows: a reused key with different content is rejected, not "already applied"
  payload_hash CHAR(64)     NOT NULL,
  created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT pk_save_request PRIMARY KEY (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Deterministic seed: no RNG, so the same n always yields byte-identical data.
DELIMITER //
CREATE PROCEDURE seed_products(IN n INT)
BEGIN
  DECLARE i INT DEFAULT 1;
  START TRANSACTION;
  DELETE FROM save_request;
  DELETE FROM product;
  WHILE i <= n DO
    INSERT INTO product (product_id, product_name, category, price, version, updated_at)
    VALUES (
      CONCAT('P', LPAD(i, 6, '0')),
      CONCAT(ELT(1 + (i % 10), '사과', '우유', '라면', '세제', '생수', '커피', '과자', '휴지', '샴푸', '참치'),
             ' 상품 ', LPAD(i, 6, '0')),
      ELT(1 + (i % 5), '신선식품', '가공식품', '음료', '생활용품', '뷰티'),
      1000 + ((i * 7919) % 99000) DIV 10 * 10,
      0,
      '2026-01-01 00:00:00.000'
    );
    SET i = i + 1;
  END WHILE;
  COMMIT;
END //
DELIMITER ;
