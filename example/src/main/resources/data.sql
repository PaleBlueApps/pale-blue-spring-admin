-- Demo data for an online store. Recreated from scratch on every start.

DROP TABLE IF EXISTS reviews;
DROP TABLE IF EXISTS order_items;
DROP TABLE IF EXISTS orders;
DROP TABLE IF EXISTS products;
DROP TABLE IF EXISTS categories;
DROP TABLE IF EXISTS addresses;
DROP TABLE IF EXISTS customers;

CREATE TABLE customers (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    first_name TEXT NOT NULL,
    last_name TEXT NOT NULL,
    email TEXT NOT NULL UNIQUE,
    phone TEXT,
    loyalty_points INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE addresses (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    customer_id INTEGER NOT NULL,
    label TEXT NOT NULL,
    line1 TEXT NOT NULL,
    city TEXT NOT NULL,
    postal_code TEXT NOT NULL,
    country TEXT NOT NULL,
    FOREIGN KEY(customer_id) REFERENCES customers(id) ON DELETE CASCADE
);
CREATE INDEX idx_addresses_customer ON addresses(customer_id);

CREATE TABLE categories (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL UNIQUE,
    description TEXT
);

CREATE TABLE products (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    sku TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    description TEXT,
    price NUMERIC(10, 2) NOT NULL,
    stock_quantity INTEGER NOT NULL,
    active BOOLEAN NOT NULL DEFAULT 1,
    category_id INTEGER NOT NULL,
    FOREIGN KEY(category_id) REFERENCES categories(id)
);
CREATE INDEX idx_products_category ON products(category_id);

CREATE TABLE orders (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    order_number TEXT NOT NULL UNIQUE,
    customer_id INTEGER NOT NULL,
    status TEXT NOT NULL,
    shipping_address_id INTEGER,
    created_at TEXT NOT NULL,
    FOREIGN KEY(customer_id) REFERENCES customers(id) ON DELETE CASCADE,
    FOREIGN KEY(shipping_address_id) REFERENCES addresses(id) ON DELETE SET NULL
);
CREATE INDEX idx_orders_customer ON orders(customer_id);

CREATE TABLE order_items (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    order_id INTEGER NOT NULL,
    product_id INTEGER NOT NULL,
    quantity INTEGER NOT NULL,
    unit_price NUMERIC(10, 2) NOT NULL,
    FOREIGN KEY(order_id) REFERENCES orders(id) ON DELETE CASCADE,
    FOREIGN KEY(product_id) REFERENCES products(id),
    UNIQUE(order_id, product_id)
);
CREATE INDEX idx_order_items_order ON order_items(order_id);
CREATE INDEX idx_order_items_product ON order_items(product_id);

CREATE TABLE reviews (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id INTEGER NOT NULL,
    customer_id INTEGER NOT NULL,
    rating INTEGER NOT NULL,
    title TEXT NOT NULL,
    body TEXT,
    created_at TEXT NOT NULL,
    FOREIGN KEY(product_id) REFERENCES products(id) ON DELETE CASCADE,
    FOREIGN KEY(customer_id) REFERENCES customers(id) ON DELETE CASCADE
);
CREATE INDEX idx_reviews_product ON reviews(product_id);
CREATE INDEX idx_reviews_customer ON reviews(customer_id);

INSERT INTO customers (id, first_name, last_name, email, phone, loyalty_points) VALUES
    (1, 'Olivia', 'Bennett', 'olivia.bennett@example.com', '+1 415 555 0101', 1240),
    (2, 'Liam', 'Carter', 'liam.carter@example.com', '+1 212 555 0144', 310),
    (3, 'Sofia', 'Martinez', 'sofia.martinez@example.net', '+34 612 555 019', 860),
    (4, 'Noah', 'Fischer', 'noah.fischer@example.de', NULL, 95),
    (5, 'Amara', 'Okafor', 'amara.okafor@example.com', '+44 20 7946 0321', 2015),
    (6, 'Kenji', 'Watanabe', 'kenji.watanabe@example.jp', '+81 3 5555 0188', 450),
    (7, 'Priya', 'Raman', 'priya.raman@example.in', '+91 98450 55501', 0),
    (8, 'Lucas', 'Dubois', 'lucas.dubois@example.fr', NULL, 120),
    (9, 'Emma', 'Lindqvist', 'emma.lindqvist@example.net', '+46 70 555 0172', 640),
    (10, 'Mateo', 'Rossi', 'mateo.rossi@example.it', '+39 345 555 0199', 75),
    (11, 'Hannah', 'Kowalski', 'hannah.kowalski@example.com', '+1 312 555 0167', 980),
    (12, 'Yusuf', 'Demir', 'yusuf.demir@example.net', NULL, 30),
    (13, 'Chloe', 'Nguyen', 'chloe.nguyen@example.com', '+1 206 555 0113', 0),
    (14, 'Daniel', 'Murphy', 'daniel.murphy@example.ie', '+353 87 555 0140', 215),
    (15, 'Aisha', 'Rahman', 'aisha.rahman@example.com', NULL, 0);

INSERT INTO addresses (id, customer_id, label, line1, city, postal_code, country) VALUES
    (1, 1, 'Home', '742 Valencia St', 'San Francisco', '94110', 'US'),
    (2, 1, 'Work', '500 Howard St, Floor 4', 'San Francisco', '94105', 'US'),
    (3, 2, 'Home', '88 Bedford Ave, Apt 3R', 'Brooklyn', '11211', 'US'),
    (4, 3, 'Home', 'Calle de Alcalá 120', 'Madrid', '28009', 'ES'),
    (5, 4, 'Home', 'Torstraße 41', 'Berlin', '10119', 'DE'),
    (6, 5, 'Home', '14 Brick Lane', 'London', 'E1 6RF', 'GB'),
    (7, 5, 'Parents', '22 Park Road', 'Manchester', 'M14 5RE', 'GB'),
    (8, 6, 'Home', '2-11-3 Meguro', 'Tokyo', '153-0063', 'JP'),
    (9, 7, 'Home', '45 Indiranagar 100ft Rd', 'Bengaluru', '560038', 'IN'),
    (10, 8, 'Home', '17 Rue Oberkampf', 'Paris', '75011', 'FR'),
    (11, 9, 'Home', 'Södermannagatan 9', 'Stockholm', '116 23', 'SE'),
    (12, 10, 'Home', 'Via Tortona 27', 'Milan', '20144', 'IT'),
    (13, 11, 'Home', '1550 N Damen Ave', 'Chicago', '60622', 'US'),
    (14, 12, 'Home', 'Bağdat Cd. 310', 'Istanbul', '34728', 'TR'),
    (15, 13, 'Home', '1201 3rd Ave', 'Seattle', '98101', 'US'),
    (16, 14, 'Home', '12 Grafton St', 'Dublin', 'D02 TX25', 'IE');

INSERT INTO categories (id, name, description) VALUES
    (1, 'Audio', 'Headphones, earbuds and speakers.'),
    (2, 'Computers', 'Laptops, monitors and accessories for work and play.'),
    (3, 'Home & Kitchen', 'Small appliances and cookware.'),
    (4, 'Outdoors', 'Gear for hiking, camping and cycling.'),
    (5, 'Books', 'Paperbacks and hardcovers across every genre.'),
    (6, 'Wearables', 'Smartwatches and fitness trackers.'),
    (7, 'Gift Cards', NULL);

INSERT INTO products (id, sku, name, description, price, stock_quantity, active, category_id) VALUES
    (1, 'AUD-001', 'Noise-Cancelling Headphones', 'Over-ear wireless headphones with 30h battery and adaptive ANC.', 249.00, 42, 1, 1),
    (2, 'AUD-002', 'True Wireless Earbuds', 'Compact earbuds with wireless charging case.', 129.00, 118, 1, 1),
    (3, 'AUD-003', 'Portable Bluetooth Speaker', 'Waterproof speaker, IP67, 12h playtime.', 79.99, 64, 1, 1),
    (4, 'AUD-004', 'Studio Monitor Speakers (Pair)', '5-inch active studio monitors.', 349.00, 0, 0, 1),
    (5, 'CMP-001', '14" Ultrabook', '14-inch laptop, 16GB RAM, 512GB SSD.', 1199.00, 15, 1, 2),
    (6, 'CMP-002', '27" 4K Monitor', 'IPS panel, USB-C with 65W power delivery.', 399.00, 23, 1, 2),
    (7, 'CMP-003', 'Mechanical Keyboard', 'Hot-swappable switches, aluminium frame.', 139.00, 57, 1, 2),
    (8, 'CMP-004', 'Wireless Mouse', 'Ergonomic mouse with silent clicks.', 49.99, 210, 1, 2),
    (9, 'CMP-005', 'USB-C Docking Station', 'Dual display dock with 100W passthrough.', 189.00, 31, 1, 2),
    (10, 'HOM-001', 'Espresso Machine', '15-bar pump espresso machine with steam wand.', 329.00, 12, 1, 3),
    (11, 'HOM-002', 'Cast Iron Skillet 12"', 'Pre-seasoned cast iron skillet.', 44.95, 80, 1, 3),
    (12, 'HOM-003', 'Electric Kettle', '1.7L kettle with temperature control.', 59.00, 95, 1, 3),
    (13, 'OUT-001', '2-Person Backpacking Tent', 'Freestanding tent, 1.6kg packed weight.', 289.00, 18, 1, 4),
    (14, 'OUT-002', 'Down Sleeping Bag', 'Rated to -5°C, 800-fill down.', 219.00, 9, 1, 4),
    (15, 'OUT-003', 'Trekking Poles', 'Carbon fibre, collapsible.', 89.00, 40, 1, 4),
    (16, 'BOK-001', 'Designing Data-Intensive Applications', 'Martin Kleppmann. The big ideas behind reliable, scalable systems.', 45.99, 60, 1, 5),
    (17, 'BOK-002', 'The Pragmatic Programmer', '20th anniversary edition.', 39.99, 44, 1, 5),
    (18, 'BOK-003', 'Project Hail Mary', 'A novel by Andy Weir.', 18.99, 120, 1, 5),
    (19, 'WEA-001', 'Smartwatch Series 5', 'GPS, heart-rate and sleep tracking.', 299.00, 27, 1, 6),
    (20, 'WEA-002', 'Fitness Band', 'Slim tracker with 14-day battery.', 69.00, 150, 1, 6);

INSERT INTO orders (id, order_number, customer_id, status, shipping_address_id, created_at) VALUES
    (1, 'ORD-2026-1001', 1, 'DELIVERED', 1, '2026-01-25 19:50:13.947'),
    (2, 'ORD-2026-1002', 1, 'DELIVERED', 1, '2026-01-26 08:15:00.000'),
    (3, 'ORD-2026-1003', 1, 'DELIVERED', 1, '2026-01-26 01:15:00'),
    (4, 'ORD-2026-1004', 2, 'PAID', 3, '2026-01-03 11:14:32.000'),
    (5, 'ORD-2026-1005', 3, 'DELIVERED', 4, '2026-01-15 17:17:51.000'),
    (6, 'ORD-2026-1006', 3, 'SHIPPED', 4, '2026-01-25 13:06:05.000'),
    (7, 'ORD-2026-1007', 3, 'SHIPPED', 4, '2026-03-09 20:02:46.000'),
    (8, 'ORD-2026-1008', 3, 'DELIVERED', 4, '2026-03-10 21:40:39.000'),
    (9, 'ORD-2026-1009', 4, 'SHIPPED', 5, '2026-01-28 09:24:17.000'),
    (10, 'ORD-2026-1010', 5, 'SHIPPED', 6, '2026-03-24 11:10:29.000'),
    (11, 'ORD-2026-1011', 5, 'PAID', 6, '2026-02-13 12:04:13.000'),
    (12, 'ORD-2026-1012', 6, 'CANCELLED', 8, '2026-01-24 16:34:16.000'),
    (13, 'ORD-2026-1013', 6, 'DELIVERED', 8, '2026-01-28 09:09:40.000'),
    (14, 'ORD-2026-1014', 8, 'PAID', 10, '2026-03-24 09:43:56.000'),
    (15, 'ORD-2026-1015', 9, 'DELIVERED', 11, '2026-03-24 12:32:48.000'),
    (16, 'ORD-2026-1016', 10, 'PAID', 12, '2026-01-12 20:10:34.000'),
    (17, 'ORD-2026-1017', 10, 'DELIVERED', 12, '2026-02-01 09:59:23.000'),
    (18, 'ORD-2026-1018', 11, 'PAID', 13, '2026-03-16 21:04:48.000'),
    (19, 'ORD-2026-1019', 12, 'PAID', 14, '2026-03-28 17:27:13.000'),
    (20, 'ORD-2026-1020', 12, 'DELIVERED', 14, '2026-03-15 09:15:14.000'),
    (21, 'ORD-2026-1021', 12, 'DELIVERED', 14, '2026-01-03 19:40:03.000'),
    (22, 'ORD-2026-1022', 14, 'DELIVERED', 16, '2026-03-08 12:42:31.000');

INSERT INTO order_items (id, order_id, product_id, quantity, unit_price) VALUES
    (1, 1, 1, 1, 249.00),
    (2, 2, 8, 1, 49.99),
    (3, 2, 5, 3, 1199.00),
    (4, 3, 19, 2, 299.00),
    (5, 4, 18, 1, 18.99),
    (6, 5, 14, 1, 219.00),
    (7, 5, 11, 1, 44.95),
    (8, 6, 12, 1, 59.00),
    (9, 7, 13, 1, 289.00),
    (10, 8, 3, 1, 79.99),
    (11, 8, 2, 1, 129.00),
    (12, 9, 6, 1, 399.00),
    (13, 9, 12, 1, 59.00),
    (14, 9, 19, 1, 299.00),
    (15, 10, 18, 1, 18.99),
    (16, 10, 8, 1, 49.99),
    (17, 10, 11, 1, 44.95),
    (18, 11, 7, 2, 139.00),
    (19, 11, 16, 1, 45.99),
    (20, 11, 13, 1, 289.00),
    (21, 12, 19, 1, 299.00),
    (22, 12, 13, 3, 289.00),
    (23, 12, 12, 2, 59.00),
    (24, 12, 8, 1, 49.99),
    (25, 13, 20, 3, 69.00),
    (26, 13, 3, 2, 79.99),
    (27, 13, 13, 3, 289.00),
    (28, 13, 18, 1, 18.99),
    (29, 14, 11, 2, 44.95),
    (30, 14, 4, 1, 349.00),
    (31, 14, 10, 2, 329.00),
    (32, 15, 10, 3, 329.00),
    (33, 16, 20, 1, 69.00),
    (34, 17, 2, 3, 129.00),
    (35, 17, 8, 1, 49.99),
    (36, 18, 5, 3, 1199.00),
    (37, 18, 16, 1, 45.99),
    (38, 19, 10, 1, 329.00),
    (39, 19, 13, 2, 289.00),
    (40, 20, 1, 1, 249.00),
    (41, 20, 19, 3, 299.00),
    (42, 20, 18, 1, 18.99),
    (43, 21, 2, 1, 129.00),
    (44, 22, 19, 2, 299.00),
    (45, 22, 20, 1, 69.00);

INSERT INTO reviews (id, product_id, customer_id, rating, title, body, created_at) VALUES
    (1, 1, 1, 5, 'Best headphones I''ve owned', 'The noise cancelling on flights is unreal. Battery lasts all week.', '2026-02-02 10:12:00.000'),
    (2, 1, 5, 4, 'Great, but pricey', 'Sound is excellent; the case is a bit bulky.', '2026-02-10 18:40:00.000'),
    (3, 5, 1, 5, 'Fast and light', 'Boots in seconds, perfect for travel.', '2026-01-30 09:05:00.000'),
    (4, 6, 11, 4, 'Crisp text', 'Colours are great out of the box. Stand wobbles slightly.', '2026-03-01 21:15:00.000'),
    (5, 7, 3, 5, 'Typing is a joy', 'Thocky and solid. Swapped to tactile switches easily.', '2026-02-18 12:00:00.000'),
    (6, 10, 9, 5, 'Café-quality at home', 'Took a week to dial in, now I prefer it to my local café.', '2026-02-25 07:45:00.000'),
    (7, 11, 2, 5, 'Will outlive me', 'Great sear, easy to maintain.', '2026-01-19 19:30:00.000'),
    (8, 13, 8, 3, 'Good tent, small vestibule', 'Sets up fast but two packs barely fit.', '2026-03-08 16:20:00.000'),
    (9, 16, 4, 5, 'Required reading', 'Every backend engineer should read this.', '2026-01-12 22:10:00.000'),
    (10, 16, 6, 5, 'Dense but rewarding', 'Took notes on every chapter.', '2026-02-14 08:00:00.000'),
    (11, 18, 9, 4, 'Couldn''t put it down', 'Funny and clever, the science is fun.', '2026-03-03 23:55:00.000'),
    (12, 19, 14, 2, 'Battery disappoints', 'GPS drains it in a day. Otherwise fine.', '2026-02-27 13:35:00.000'),
    (13, 20, 5, 4, 'Does the job', 'Accurate step count, band is comfy.', '2026-03-12 11:11:00.000'),
    (14, 3, 2, 5, 'Great for the beach', 'Survived a drop in the pool.', '2026-02-21 17:00:00.000');
