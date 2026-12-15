-- Flyway V2 (DEV SEED). Datos de prueba del monolito ServiYa (NO para prod).
-- Concatenación de mysql/02..10_*.sql (orden original) el 2026-12-14 (M25 cutover).
-- Se aplica SOLO si la location classpath:db/seed está en spring.flyway.locations (dev).

-- ===== 02_populate_users_database.sql =====
SET NAMES utf8mb4;

INSERT INTO users (email, password_hash, is_banned, deleted_at, created_at) VALUES
('alice.johnson@example.com', '$2y$12$eImiTxSpA2M7vNUrXv2wEunb6WpE8K6xG2G8Z.2S4N8x1a2b3c4d5', FALSE, NULL, '2026-01-15 08:30:00'),
('bob.smith@example.com', '$2y$12$v9R8xK3m1N7qL2pB5vE8uO9zXyW1vB2c3d4e5f6g7h8i9j0k1l2m3', FALSE, NULL, '2026-01-20 14:15:22'),
('charlie.brown@example.com', '$2y$12$Zq2w3e4r5t6y7u8i9o0pO1w2e3r4t5y6u7i8o9p0a1s2d3f4g5h6', TRUE, NULL, '2026-02-01 11:02:45'),
('david.miller@example.com', '$2y$12$mN7b6v5c4x3z2a1sQWERTyuioPASDFGhjklZXCVBnm987654321o', FALSE, '2026-05-12 09:45:00', '2026-02-10 16:40:11'),
('emma.davis@example.com', '$2y$12$P5vE8uO9zXyW1vB2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0', FALSE, NULL, '2026-02-14 18:22:19'),
('frank.wilson@example.com', '$2y$12$1a2b3c4d5e6f7g8h9i0j1k2l3m4n5o6p7q8r9s0t1u2v3w4x5y6z', FALSE, NULL, '2026-02-28 07:11:05'),
('grace.lee@example.com', '$2y$12$XyZ1w2v3u4t5s6r7q8p9o0n9m8l7k6j5i4h3g2f1e0d9c8b7a6b5', TRUE, '2026-06-01 15:30:22', '2026-03-05 10:00:00'),
('henry.jones@example.com', '$2y$12$qWERTyuioPASDFGhjklZXCVBnm987654321oP5vE8uO9zXyW1vB2', FALSE, NULL, '2026-03-12 13:55:12'),
('isabella.clark@example.com', '$2y$12$8x1a2b3c4d5eImiTxSpA2M7vNUrXv2wEunb6WpE8K6xG2G8Z.2S4N', FALSE, NULL, '2026-03-19 21:04:33'),
('jack.taylor@example.com', '$2y$12$5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0v9R8xK3m1N7qL2pB5vE8u', FALSE, NULL, '2026-04-02 09:18:47'),
('karen.white@example.com', '$2y$12$4t5y6u7i8o9p0a1s2d3f4g5h6Zq2w3e4r5t6y7u8i9o0pO1w2e3r', FALSE, NULL, '2026-04-09 11:30:00'),
('leo.harris@example.com', '$2y$12$CVBnm987654321oP5vE8uO9zXyW1vB2mN7b6v5c4x3z2a1sQWERT', FALSE, NULL, '2026-04-15 15:24:10'),
('mia.martin@example.com', '$2y$12$h8i9j0k1l2m3n4o5p6q7r8s9t0P5vE8uO9zXyW1vB2c3d4e5f6g7', FALSE, NULL, '2026-04-22 17:41:59'),
('nathan.clark@example.com', '$2y$12$7q8r9s0t1u2v3w4x5y6z1a2b3c4d5e6f7g8h9i0j1k2l3m4n5o6p', TRUE, NULL, '2026-05-01 08:05:14'),
('olivia.lewis@example.com', '$2y$12$i4h3g2f1e0d9c8b7a6b5XyZ1w2v3u4t5s6r7q8p9o0n9m8l7k6j5', FALSE, NULL, '2026-05-05 12:12:12'),
('peter.walker@example.com', '$2y$12$FGhjklZXCVBnm987654321oP5vE8uO9zXyW1vB2qWERTyuioPASD', FALSE, '2026-05-28 18:00:00', '2026-05-10 14:20:00'),
('quinn.allen@example.com', '$2y$12$vNUrXv2wEunb6WpE8K6xG2G8Z.2S4N8x1a2b3c4d5eImiTxSpA2M', FALSE, NULL, '2026-05-15 10:33:45'),
('rachel.young@example.com', '$2y$12$3n4o5p6q7r8s9t0v9R8xK3m1N7qL2pB5vE8uO9zXyW1vB2c3d4e5', FALSE, NULL, '2026-05-20 09:15:30'),
('sam.king@example.com', '$2y$12$1s2d3f4g5h6Zq2w3e4r5t6y7u8i9o0pO1w2e3r4t5y6u7i8o9p0a', FALSE, NULL, '2026-06-01 11:00:00'),
('tara.wright@example.com', '$2y$12$z2a1sQWERTyuioPASDFGhjklZXCVBnm987654321oP5vE8uO9zX', FALSE, NULL, '2026-06-05 16:50:22');

INSERT INTO user_profiles (user_id, full_name, document_type, document_number, phone_number, primary_address_id, profile_photo_url, bio, profile_type) VALUES
(1, 'Alice Johnson', 'DNI', '12345678A', '+1234567890', NULL, 'https://example.com/photos/alice.jpg', 'Experienced handyman specializing in home repairs and maintenance.', 'NATURAL'),
(2, 'Bob Smith', 'DNI', '87654321B', '+0987654321', NULL, 'https://example.com/photos/bob.jpg', 'Professional cleaner with over 10 years of experience in residential and commercial cleaning.', 'NATURAL'),
(3, 'Charlie Brown', 'DNI', '11223344C', '+1122334455', NULL, 'https://example.com/photos/charlie.jpg', 'Skilled gardener offering landscaping and lawn care services.', 'NATURAL'),
(4, 'David Miller', 'DNI', '44332211D', '+5566778899', NULL, 'https://example.com/photos/david.jpg', 'Certified electrician providing safe and reliable electrical services.', 'NATURAL'),
(5, 'Emma Davis', 'DNI', '55667788E', '+6677889900', NULL, 'https://example.com/photos/emma.jpg', 'Experienced tutor specializing in math and science subjects for high school students.', 'NATURAL'),
(6, 'Frank Wilson', 'DNI', '99887766F', '+7788990011', NULL, 'https://example.com/photos/frank.jpg', 'Professional pet sitter offering dog walking and pet care services.', 'NATURAL'),
(7, 'Grace Lee', 'DNI', '33445566G', '+8899001122', NULL, 'https://example.com/photos/grace.jpg', 'Skilled photographer specializing in portrait and event photography.', 'NATURAL'),
(8, 'Henry Jones', 'DNI', '66778899H', '+9900112233', NULL, 'https://example.com/photos/henry.jpg', 'Experienced chef offering private cooking classes and catering services.', 'NATURAL'),
(9, 'Isabella Clark', 'DNI', '77665544I', '+1011121314', NULL, 'https://example.com/photos/isabella.jpg', 'Professional personal trainer providing fitness coaching and workout plans.', 'NATURAL'),
(10, 'Jack Taylor', 'DNI', '55443322J', '+1213141516', NULL, 'https://example.com/photos/jack.jpg', 'Skilled carpenter offering custom furniture building and home improvement services.', 'NATURAL'),
(11, 'Karen White', 'DNI', '22334455K', '+1314151617', NULL, 'https://example.com/photos/karen.jpg', 'Experienced graphic designer specializing in branding and digital design.', 'NATURAL'),
(12, 'Leo Harris', 'DNI', '66554433L', '+1415161718', NULL, 'https://example.com/photos/leo.jpg', 'Professional translator offering translation services for documents and websites.', 'NATURAL'),
(13, 'Mia Martin', 'DNI', '33442211M', '+1516171819', NULL, 'https://example.com/photos/mia.jpg', 'Skilled makeup artist providing makeup services for weddings and special events.', 'NATURAL'),
(14, 'Nathan Clark', 'DNI', '77889900N', '+1617181920', NULL, 'https://example.com/photos/nathan.jpg', 'Experienced software developer offering freelance programming and web development services.', 'NATURAL'),
(15, 'Olivia Lewis', 'DNI', '11224433O', '+1718192021', NULL, 'https://example.com/photos/olivia.jpg', 'Professional event planner specializing in corporate events and weddings.', 'NATURAL'),
(16, 'Peter Walker', 'DNI', '55667788P', '+1819202122', NULL, 'https://example.com/photos/peter.jpg', 'Skilled mechanic offering car repair and maintenance services.', 'NATURAL'),
(17, 'Quinn Allen', 'DNI', '44332211Q', '+1920212223', NULL, 'https://example.com/photos/quinn.jpg', 'Experienced virtual assistant providing administrative support and customer service.', 'NATURAL'),
(18, 'Rachel Young', 'DNI', '66778899R', '+2021222324', NULL, 'https://example.com/photos/rachel.jpg', 'Professional interior designer offering home staging and interior decorating services.', 'NATURAL'),
(19, 'Sam King', 'DNI', '99887766S', '+2122232425', NULL, 'https://example.com/photos/sam.jpg', 'Skilled plumber providing plumbing repair and installation services.', 'NATURAL'),
(20, 'Tara Wright', 'DNI', '77889900T', '+2223242526', NULL, 'https://example.com/photos/tara.jpg', 'Experienced yoga instructor offering private and group yoga classes.', 'NATURAL');
-- ===== 03_populate_categories_database.sql =====
-- =====================================================
-- CATEGORÍAS (sin dependencias)
-- ids: 1=Electricidad 2=Fontanería 3=Carpintería 4=Pintura
--      5=Jardinería 6=Limpieza 7=Electrodomésticos 8=Vehículos 9=Tecnología
-- =====================================================
SET NAMES utf8mb4;

insert into categories (name) values
('Carpintería'),
('Electricidad'),
('Fontanería'),
('Jardinería'),
('Limpieza'),
('Pintura'),
('Reparaciones de electrodomésticos'),
('Reparaciones de vehículos'),
('Tecnología y electrónica'),
('Otros');

-- ===== 04_populate_services_database.sql =====
-- =====================================================
-- SERVICIOS (requiere users + categories + offerer_profiles)
-- Categorías: 1=Carpintería 2=Electricidad 3=Fontanería
--   4=Jardinería 5=Limpieza 6=Pintura
--   7=Electrodomésticos 8=Vehículos 9=Tecnología
-- Ofertantes: 1-10 (requiere offerer_profiles)
-- =====================================================
SET NAMES utf8mb4;

INSERT INTO services (
    offerer_id,
    title,
    description,
    photos,
    price_hourly,
    category_id,
    average_duration_minutes,
    is_active,
    operation_radius_km
)
VALUES
-- ── CARPINTERÍA (cat 1) ──────────────────────────────────
(1,
 'Carpintería a medida - Muebles y restauración',
 'Fabricación de muebles a medida: cocinas, armarios, estanterías y repisas en madera maciza. Restauración de muebles antiguos, injerto de piezas y acabados en barniz o laca. Trabajo con materiales como roble, pino, nogal y MDF. Presupuesto sin compromiso.',
 '["https://images.serviya.com/carpinteria/mueble-cocina-01.jpg", "https://images.serviya.com/carpinteria/restauracion-mesa-02.jpg"]',
 35.00,
 1,
 180,
 TRUE,
 8.50
),

(10,
 'Puertas y ventanas - Instalación y ajuste',
 'Instalación, reparación y ajuste de puertas de interior y exterior, ventanas de madera y aluminio. Cambio de cerraduras, bisagras y guarniciones. Sellado y aislamiento para mejorar eficiencia energética del hogar.',
 '["https://images.serviya.com/carpinteria/puerta-madera-01.jpg", "https://images.serviya.com/carpinteria/ventana-aluminio-02.jpg"]',
 28.00,
 1,
 120,
 TRUE,
 5.25
),

(10,
 'Deck y terraza de madera',
 'Diseño e instalación de decks para terrazas, patios y jardines. Tratamiento anti-hongos e impermeabilización. Reparación de tablones sueltos y reacabado de superficies deterioradas por intemperie.',
 '["https://images.serviya.com/carpinteria/deck-terraza-01.jpg"]',
 42.00,
 1,
 240,
 TRUE,
 15.00
),

-- ── ELECTRICIDAD (cat 2) ─────────────────────────────────
(4,
 'Instalaciones eléctricas residenciales',
 'Instalación y renovación de cableado eléctrico en viviendas y apartamentos. Tableros generales y divisiones, puesta a tierra, protección contra sobrecorriente. Cumplimiento con normas RETIE. Atención de cortos circuitos y fallas de iluminación.',
 '["https://images.serviya.com/electricidad/tablero-residencial-01.jpg", "https://images.serviya.com/electricidad/cableado-02.jpg"]',
 40.00,
 2,
 150,
 TRUE,
 12.00
),

(4,
 'Iluminación LED - Proyectos y ejecución',
 'Diseño y ejecución de esquemas de iluminación LED para hogares, oficinas y locales comerciales. Instalación de perfiles LED, luces empotradas, tiras led y reguladores inteligentes. Ahorro energético garantizado.',
 '["https://images.serviya.com/electricidad/led-oficina-01.jpg", "https://images.serviya.com/electricidad/led-sala-02.jpg"]',
 38.00,
 2,
 120,
 TRUE,
 10.00
),

-- ── FONTANERÍA (cat 3) ──────────────────────────────────
(1,
 'Reparación de fugas y tuberías',
 'Detección y reparación de fugas de agua en paredes, techos y pisos. Soldadura de tuberías de PVC y cobre, reemplazo de grifería dañada, desatasco de obstrucciones. Servicio de emergencia disponible.',
 '["https://images.serviya.com/fontaneria/reparacion-fuga-01.jpg", "https://images.serviya.com/fontaneria/tuberia-cobre-02.jpg"]',
 32.00,
 3,
 90,
 TRUE,
 6.75
),

(1,
 'Instalación de baños completos',
 'Instalación sanitaria completa: inodoros, lavamanos, duchas, bañeras y accesorios. Conexión de agua fría y caliente, desagüe y ventilación. Remodelación de baños con acabados modernos.',
 '["https://images.serviya.com/fontaneria/bano-completo-01.jpg"]',
 55.00,
 3,
 240,
 TRUE,
 10.00
),

(1,
 'Calentador de agua - Instalación y mantenimiento',
 'Instalación y reparación de calentadores de gas y eléctricos. Des calcificación, cambio de resistencias, revisión de válvulas de seguridad. Asesoría para la选购 del equipo adecuado según consumo familiar.',
 '["https://images.serviya.com/fontaneria/calentador-gas-01.jpg"]',
 45.00,
 3,
 120,
 TRUE,
 8.00
),

-- ── JARDINERÍA (cat 4) ──────────────────────────────────
(1,
 'Mantenimiento de jardines y áreas verdes',
 'Podade de árboles y arbustos, desmalezado, siega de césped, abono y fertilización. Diseño de jardines con plantas nativas y exóticas. Instalación de sistemas de riego por aspersión y goteo.',
 '["https://images.serviya.com/jardineria/mantenimiento-jardin-01.jpg", "https://images.serviya.com/jardineria/riego-goteo-02.jpg"]',
 25.00,
 4,
 180,
 TRUE,
 15.00
),

(1,
 'Paisajismo y diseño de exteriores',
 'Proyecto integral de paisajismo: selección de especies, distribución espacial, senderos, fuentes ornamentales y iluminación de jardín. Transformación completa de patios, quintas y zonas comunes de conjuntos residenciales.',
 '["https://images.serviya.com/jardineria/paisajismo-01.jpg", "https://images.serviya.com/jardineria/fuente-ornamental-02.jpg"]',
 50.00,
 4,
 300,
 TRUE,
 20.00
),

-- ── LIMPIEZA (cat 5) ────────────────────────────────────
(2,
 'Limpieza profunda de hogares',
 'Servicio de aseo completo para viviendas: pisos, baños, cocinas, vidrieras, muebles tapizados y electrodomésticos. Productos biodegradables y equipo profesional. Ideal para mudanzas o limpieza de temporada.',
 '["https://images.serviya.com/limpieza/hogar-profundo-01.jpg", "https://images.serviya.com/limpieza/cocina-profunda-02.jpg"]',
 22.00,
 5,
 180,
 TRUE,
 4.50
),

(2,
 'Limpieza de oficinas y locales comerciales',
 'Aseo diario, semanal o quincenal de espacios comerciales. Limpieza de pisos, mobiliario, zonas de recepción, baños y áreas comunes. Servicios programados con personal fijo y productos de calidad.',
 '["https://images.serviya.com/limpieza/oficina-limpieza-01.jpg"]',
 20.00,
 5,
 120,
 TRUE,
 6.00
),

(2,
 'Limpieza de tapicerías y alfombras',
 'Limpieza profunda de muebles tapizados, alfombras, cortinas y colchones con extracción de suciedad y ácaros. Tratamiento antimanchas y desodorización. Servicio a domicilio con equipo especializado.',
 '["https://images.serviya.com/limpieza/tapiceria-01.jpg", "https://images.serviya.com/limpieza/alfombra-limpieza-02.jpg"]',
 28.00,
 5,
 90,
 TRUE,
 3.00
),

-- ── PINTURA (cat 6) ─────────────────────────────────────
(1,
 'Pintura interior y exterior de viviendas',
 'Preparación de superficies, tapizado de grietas, imprimación y pintura con acabados mates, satinados o brillantes. Pintura de techos, paredes, molduras y puertas. Asesoría en combinación de colores y tendencias.',
 '["https://images.serviya.com/pintura/interior-sala-01.jpg", "https://images.serviya.com/pintura/exterior-fachada-02.jpg"]',
 18.00,
 6,
 240,
 TRUE,
 12.50
),

(1,
 'Pintura decorativa - Falsos techos y paredes',
 'Ejecución de acabados decorativos: efecto empapelado, estuco veneciano, micaceo, marmolino y efecto concreto. Falsos techos de drywall con pintura texturizada. Renovación integral de interiores.',
 '["https://images.serviya.com/pintura/decorativa-estuco-01.jpg"]',
 30.00,
 6,
 180,
 TRUE,
 8.00
),

-- ── ELECTRODOMÉSTICOS (cat 7) ───────────────────────────
(1,
 'Reparación de neveras y congeladores',
 'Diagnóstico y reparación de refrigeradores domésticos y comerciales. Recarga de gas refrigerante, cambio de compresor, termostato y ventiladores. Solución de filtraciones y problemas de enfriamiento.',
 '["https://images.serviya.com/electrodomesticos/reparacion-nevera-01.jpg"]',
 45.00,
 7,
 120,
 TRUE,
 7.00
),

(1,
 'Lavadoras y secadoras - Servicio técnico',
 'Reparación de lavadoras automáticas, semiautomáticas y secadoras de ropa. Cambio de rodamientos, correas, válvulas y bombas de drenaje. Servicio a domicilio con garantía en repuestos.',
 '["https://images.serviya.com/electrodomesticos/lavadora-servicio-01.jpg"]',
 40.00,
 7,
 90,
 TRUE,
 5.50
),

(1,
 'Aire acondicionado - Instalación y mantenimiento',
 'Instalación, limpieza y recarga de gases para aires acondicionados split y centrales. Mantenimiento preventivo y correctivo. Desinfección de filtros y evaporadores. Atención de fugas de refrigerante.',
 '["https://images.serviya.com/electrodomesticos/aire-acondicionado-01.jpg"]',
 50.00,
 7,
 150,
 TRUE,
 18.00
),

-- ── VEHÍCULOS (cat 8) ───────────────────────────────────
(1,
 'Mecánica general - Carros y motos',
 'Diagnóstico computarizado, afinamiento mayor y menor, cambio de aceite y filtros, revisión de frenos, suspensión y dirección. Reparación de motor, caja de cambios y sistema de refrigeración. Atención a domicilio.',
 '["https://images.serviya.com/vehiculos/mecanica-general-01.jpg", "https://images.serviya.com/vehiculos/frenos-02.jpg"]',
 35.00,
 8,
 150,
 TRUE,
 10.00
),

(1,
 'Latonería y pintura automotriz',
 'Enderezamiento de laminas, reparación de abolladuras, pulido de pintura, desmanchado y encerado profesional. Pintura completa o parcial de carrocería. Tratamiento de óxido y protección anticorrosiva.',
 '["https://images.serviya.com/vehiculos/latoneria-pulido-01.jpg"]',
 40.00,
 8,
 300,
 TRUE,
 15.00
),

(1,
 'Electroautomotriz - Electricidad de vehículos',
 'Reparación del sistema eléctrico automotriz: alternadores, marchas, luces, cerraduras centrales, alarma y arranque remoto. Instalación de accesorios electrónicos: cámaras de reversa, pantallas y sonido.',
 '["https://images.serviya.com/vehiculos/electroautomotriz-01.jpg"]',
 42.00,
 8,
 120,
 TRUE,
 8.00
),

-- ── TECNOLOGÍA (cat 9) ──────────────────────────────────
(1,
 'Reparación de celulares y tablets',
 'Cambio de pantalla, batería, conector de carga y altavoces. Desbloqueo de equipos, recuperación de datos y formateo. Reparación de placas, soldadura de componentes y solución de fallas de software.',
 '["https://images.serviya.com/tecnologia/celular-reparacion-01.jpg", "https://images.serviya.com/tecnologia/tablet-servicio-02.jpg"]',
 25.00,
 9,
 60,
 TRUE,
 3.50
),

(1,
 'Soporte técnico de computadores',
 'Reparación de computadores de escritorio y portátiles: cambio de disco duro a SSD, ampliación de memoria RAM, limpieza interna y cambio de pasta térmica. Formateo con instalación de sistema operativo y programas.',
 '["https://images.serviya.com/tecnologia/pc-reparacion-01.jpg"]',
 30.00,
 9,
 90,
 TRUE,
 5.00
),

(1,
 'Redes y cableado estructurado',
 'Instalación y configuración de redes domésticas y empresariales. Cableado de par trenzado CAT6/CAT6A, patch panels, switches y routers. Configuración de WiFi, cámaras IP y sistemas de vigilancia.',
 '["https://images.serviya.com/tecnologia/redes-cableado-01.jpg"]',
 38.00,
 9,
 180,
 TRUE,
 20.00
),

(1,
 'Climatización de data centers',
 'Diseño e implementación de sistemas de climatización para salas de servidores. Instalación de aire acondicionado de precisión, monitoreo de temperatura y humedad. Optimización de eficiencia energética del rack.',
 '["https://images.serviya.com/tecnologia/datacenter-clima-01.jpg"]',
 65.00,
 9,
 360,
 TRUE,
 25.00
);

-- ===== 05_populate_addresses_database.sql =====
-- =====================================================
-- DIRECCIONES de clientes (requiere users)
-- =====================================================
-- `address_line` es VARBINARY (AES-256-GCM en runtime via PiiAttributeConverter).
-- El converter tiene fallback: si el valor almacenado no es ciphertext válido, lo
-- devuelve tal cual como texto UTF-8 (datos semilla/legacy). Por eso aquí se siembra
-- en claro y la aplicación lo lee sin romperse. NO requiere FOREIGN_KEY_CHECKS=0:
-- los user_id existen (02_populate_users) y las direcciones se crean ANTES que las
-- service_requests que las referencian (08).
--
-- ids de dirección resultantes (AUTO_INCREMENT):
--   1 -> user 2    2 -> user 11   3 -> user 12
--   4 -> user 13   5 -> user 5    6 -> user 2 (segunda dirección)
--   7 -> user 1    8 -> user 4    9 -> user 10
SET NAMES utf8mb4;

INSERT INTO addresses (user_id, address_line, city, latitude, longitude) VALUES
-- Clientes existentes
(2,  'Calle 10 # 5-23, Apto 301', 'Bogotá',   4.6097100, -74.0817500),
(11, 'Carrera 45 # 12-34',        'Medellín', 6.2476400, -75.5658100),
(12, 'Avenida 6N # 23-61',        'Cali',     3.4516500, -76.5319900),
(13, 'Calle 72 # 10-07, Of. 502', 'Bogotá',   4.6584700, -74.0548200),
(5,  'Carrera 7 # 80-44',         'Bogotá',   4.6664300, -74.0531500),
(2,  'Diagonal 25 # 40-15',       'Bogotá',   4.6280000, -74.0660000),
-- Oferentes en distintas zonas de Bogotá (para filtro de cercanía)
(1,  'Carrera 11 # 82-71, Chapinero',  'Bogotá', 4.6628800, -74.0523000),
(4,  'Carrera 7 # 138-45, Usaquén',     'Bogotá', 4.7215300, -74.0418600),
(10, 'Avenida Boyacá # 80-22, Suba',     'Bogotá', 4.7573700, -74.0873000);

-- Vincular direcciones de oferentes a sus perfiles
UPDATE user_profiles SET primary_address_id = 7 WHERE user_id = 1;
UPDATE user_profiles SET primary_address_id = 1 WHERE user_id = 2;
UPDATE user_profiles SET primary_address_id = 8 WHERE user_id = 4;
UPDATE user_profiles SET primary_address_id = 9 WHERE user_id = 10;

-- ===== 06_populate_offerer_profiles_database.sql =====
-- =====================================================
-- PERFIL DE OFERENTE DEL USUARIO 1 (requiere users)
-- =====================================================

SET NAMES utf8mb4;

INSERT INTO offerer_profiles (
    user_id,
    whatsapp_number,
    public_description,
    specialty
)
VALUES (
    1,
    '+573001112233',
    'Experienced service provider available throughout the week.',
    'General Services'
);

-- =====================================================
-- DISPONIBILIDAD DEL OFERENTE (offerer_id -> users.id)
-- week_day: 0=Domingo 1=Lunes ... 6=Sábado
-- =====================================================

INSERT INTO offerer_availabilities (
    offerer_id,
    week_day,
    start_time,
    end_time,
    is_active
)
VALUES
    (1, 1, '08:00:00', '12:00:00', TRUE),
    (1, 1, '14:00:00', '18:00:00', TRUE),

    (1, 2, '08:00:00', '12:00:00', TRUE),
    (1, 2, '14:00:00', '18:00:00', TRUE),

    (1, 3, '08:00:00', '12:00:00', TRUE),
    (1, 3, '14:00:00', '18:00:00', TRUE),

    (1, 4, '08:00:00', '12:00:00', TRUE),
    (1, 4, '14:00:00', '18:00:00', TRUE),

    (1, 5, '08:00:00', '12:00:00', TRUE),
    (1, 5, '14:00:00', '18:00:00', TRUE),

    (1, 6, '09:00:00', '13:00:00', TRUE),

    (1, 0, '10:00:00', '14:00:00', FALSE);

-- ===== 07_populate_service_availabilities.sql =====
-- =====================================================
-- DISPONIBILIDAD POR SERVICIO (requiere services)
-- week_day: 0=Domingo 1=Lunes ... 6=Sábado
-- =====================================================

insert into service_availabilities (service_id, week_day, start_time, end_time, is_active) values
(1, 1, '08:00:00', '17:00:00', true),
(1, 2, '08:00:00', '17:00:00', true),
(1, 3, '08:00:00', '17:00:00', true),
(1, 4, '08:00:00', '17:00:00', true),
(1, 5, '08:00:00', '17:00:00', true),
(2, 1, '09:00:00', '18:00:00', true),
(2, 2, '09:00:00', '18:00:00', true),
(2, 3, '09:00:00', '18:00:00', true),
(2, 4, '09:00:00', '18:00:00', true),
(2, 5, '09:00:00', '18:00:00', true),
(3, 4, '09:00:00', '18:00:00', true);
-- ===== 08_populate_service_requests.sql =====
-- =====================================================
-- SOLICITUDES DE SERVICIO (requiere services + users + addresses)
-- =====================================================
-- Consolida los dos seeds antiguos (03_populate_requests + 07_populate_service_requests)
-- en uno solo, COHERENTE y con TODAS las FKs reales (ya NO hace falta
-- FOREIGN_KEY_CHECKS=0):
--   * offerer_id siempre 1 (los 3 servicios sembrados pertenecen al oferente 1).
--   * service_id en {1,2,3} (los únicos servicios que existen).
--   * client_id distinto del oferente, con una address_id que pertenece a ese cliente
--     (ver 05_populate_addresses): cli 2->addr 1/6, cli 11->addr 2, cli 12->addr 3,
--     cli 13->addr 4, cli 5->addr 5.
--   * status en mayúscula (ENUM real de service_requests).
--
-- ids de solicitud resultantes (AUTO_INCREMENT, 1..11); la fila 6 referencia
-- previous_request_id=5 (reprogramación), que ya existe al insertarse en orden.
-- Las filas 9-11 son COMPLETED adicionales para poblar feedback y métricas.

INSERT INTO service_requests (
    service_id,
    previous_request_id,
    client_id,
    offerer_id,
    address_id,
    scheduled_date,
    status,
    updated_by,
    requested_price,
    created_at,
    completed_at,
    updated_status_at
) VALUES
-- 1. Cliente 2 crea una solicitud futura pendiente
(1, NULL, 2,  1, 1, '2026-07-15 10:00:00', 'PENDING',      NULL, 150.00, '2026-06-12 09:00:00', NULL, '2026-06-12 09:00:00'),

-- 2. Cliente 11 solicita y el oferente la acepta
(2, NULL, 11, 1, 2, '2026-07-20 14:30:00', 'ACCEPTED',     1,    85.50,  '2026-06-12 08:15:00', NULL, '2026-06-13 11:00:00'),

-- 3. Cliente 12 solicita; el oferente la rechaza
(3, NULL, 12, 1, 3, '2026-08-01 16:00:00', 'REJECTED',     1,    200.00, '2026-06-12 17:45:00', NULL, '2026-06-13 09:30:00'),

-- 4. Cliente 13 solicita y luego cancela
(1, NULL, 13, 1, 4, '2026-08-15 11:00:00', 'CANCELLED',    13,   175.00, '2026-06-12 10:00:00', NULL, '2026-06-14 14:20:00'),

-- 5. Cliente 5 crea una solicitud que se reprograma
(2, NULL, 5,  1, 5, '2026-07-05 13:00:00', 'RESCHEDULED',  1,    120.00, '2026-06-12 08:00:00', NULL, '2026-06-15 10:00:00'),

-- 6. Solicitud de seguimiento de la anterior (previous_request_id = 5)
(2, 5,    5,  1, 5, '2026-07-19 13:00:00', 'ACCEPTED',     1,    120.00, '2026-06-15 10:00:00', NULL, '2026-06-15 10:30:00'),

-- 7. Cliente 2: servicio completado (habilita feedback en 09)
(3, NULL, 2,  1, 6, '2026-06-10 09:00:00', 'COMPLETED',    1,    130.00, '2026-06-05 13:00:00', '2026-06-10 11:00:00', '2026-06-10 11:00:00'),

-- 8. Cliente 11: servicio completado (habilita feedback en 09)
(1, NULL, 11, 1, 2, '2026-06-12 08:00:00', 'COMPLETED',    1,    160.00, '2026-06-06 12:00:00', '2026-06-12 10:30:00', '2026-06-12 10:30:00'),

-- 9. Cliente 2: jardinería completada
(2, NULL, 2,  1, 1, '2026-06-15 14:00:00', 'COMPLETED',    1,    90.00,  '2026-06-10 10:00:00', '2026-06-15 16:30:00', '2026-06-15 16:30:00'),

-- 10. Cliente 12: reparación celulares completada
(4, NULL, 12, 1, 3, '2026-06-18 11:00:00', 'COMPLETED',    1,    140.00, '2026-06-14 09:00:00', '2026-06-18 12:15:00', '2026-06-18 12:15:00'),

-- 11. Cliente 5: plomería completada
(1, NULL, 5,  1, 5, '2026-06-20 09:00:00', 'COMPLETED',    1,    110.00, '2026-06-16 15:00:00', '2026-06-20 10:30:00', '2026-06-20 10:30:00');

-- ===== 09_populate_service_feedback.sql =====
-- =====================================================
-- FEEDBACK DE SERVICIO + MÉTRICAS PRECALCULADAS
-- =====================================================
-- Un feedback por solicitud (request_id es UNIQUE) y SOLO sobre solicitudes COMPLETED.
-- service_id y client_id coinciden con los de la solicitud referenciada.
-- Las métricas (service_metrics, offerer_metrics, client_metrics) se insertan
-- manualmente aquí para que el seed inicial tenga datos visibles sin depender de
-- los event listeners de Java (que solo se ejecutan en runtime).
--
-- Cálculo de service_metrics.average_rating (ponderado):
--   service 1 (plomería): ratings 4 + 3 → avg 3.50 | 2 ratings | 2 comments
--   service 2 (jardinería): rating 4        → avg 4.00 | 1 rating  | 1 comment
--   service 3 (limpieza): rating 5          → avg 5.00 | 1 rating  | 1 comment
--   service 4 (celulares): rating 5         → avg 5.00 | 1 rating  | 1 comment
--
-- Cálculo de offerer_metrics (offerer_id=1):
--   average_rating = (5+4+4+5+3)/5 = 4.20
--   total_completed_services = 5 (requests 7,8,9,10,11)
--   total_cancelled_services = 1 (request 4)
--   total_requests_received = 11
SET NAMES utf8mb4;

-- =====================================================
-- SERVICE FEEDBACK
-- =====================================================
insert into service_feedback (request_id, service_id, client_id, rating, comment) values
    (7,  3, 2,  5, 'Excelente servicio, muy recomendado.'),
    (8,  1, 11, 4, 'Buen trabajo, quedé satisfecho.'),
    (9,  2, 2,  4, 'Muy buen jardín, quedó hermoso.'),
    (10, 4, 12, 5, 'Rápido y eficiente, el celular quedó como nuevo.'),
    (11, 1, 5,  3, 'El trabajo estuvo bien pero demoró más de lo esperado.');

-- =====================================================
-- SERVICE METRICS (una fila por servicio)
-- =====================================================
insert into service_metrics (service_id, average_rating, total_ratings, total_comments, total_requests_received) values
    (1, 3.50, 2, 2, 3),   -- plomería
    (2, 4.00, 1, 1, 3),   -- jardinería
    (3, 5.00, 1, 1, 2),   -- limpieza
    (4, 5.00, 1, 1, 1);   -- celulares

-- =====================================================
-- OFFERER METRICS (oferente 1)
-- =====================================================
insert into offerer_metrics (
    offerer_id, average_rating, total_ratings, total_comments,
    total_positive_tags, total_negative_tags,
    total_requests_received, total_accepted_requests,
    total_completed_services, total_cancelled_services,
    total_reschedule_proposals_sent, total_not_provided_services
) values (
    1, 4.20, 5, 5,
    0, 0,
    11, 7,
    5, 1,
    0, 0
);

-- =====================================================
-- CLIENT METRICS (clientes con solicitudes)
-- =====================================================
insert into client_metrics (
    client_id, average_rating, total_ratings, total_comments,
    total_positive_tags, total_negative_tags,
    total_requests_sent, total_accepted_requests,
    total_completed_requests, total_cancelled_requests,
    total_rescheduled_requests, total_not_provided_requests
) values
    (2,  0.00, 0, 0, 0, 0, 3, 2, 2, 0, 0, 0),  -- Bob Smith
    (5,  0.00, 0, 0, 0, 0, 3, 2, 1, 0, 1, 0),  -- Emma Davis
    (11, 0.00, 0, 0, 0, 0, 2, 2, 1, 0, 0, 0),  -- Karen White
    (12, 0.00, 0, 0, 0, 0, 2, 1, 1, 0, 0, 0),  -- Leo Harris
    (13, 0.00, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0);  -- Mia Martin

-- ===== 10_populate_reschedule_proposals.sql =====
-- =====================================================
-- PROPUESTAS DE REPROGRAMACION (requiere service_requests + users)
-- =====================================================
-- Datos de prueba para ejercitar los reads de propuestas (recibidas/enviadas/detalle/
-- por-solicitud). client_id y offerer_id estan DENORMALIZADOS: deben coincidir con los de
-- la solicitud referenciada (ver 08_populate_service_requests). offerer_id siempre 1.
--
-- Solicitudes disponibles (id: client_id, status):
--   1: cli 2  PENDING   | 2: cli 11 ACCEPTED | 3: cli 12 REJECTED | 4: cli 13 CANCELLED
--   5: cli 5  RESCHEDULED| 6: cli 5  ACCEPTED | 7: cli 2 COMPLETED | 8: cli 11 COMPLETED
--
-- Se cubren los 5 estados de ProposalStatus. Las PENDING van sobre solicitudes ACCEPTED
-- (invariante del dominio); las resueltas se apoyan en solicitudes coherentes con su historia
-- (p.ej. SUPERSEDED sobre la solicitud 5 que quedo RESCHEDULED por reprogramacion libre).
-- La coherencia estricta de la maquina de estados NO es el objetivo de este seed; basta con
-- FKs validas y variedad de estados/fechas/partes para probar los listados y filtros.

INSERT INTO reschedule_proposals (
    request_id,
    client_id,
    offerer_id,
    reason,
    proposed_date,
    status,
    created_at,
    responded_at
) VALUES
-- 1. PENDING sobre la solicitud 2 (cli 11, ACCEPTED): el oferente propone mover la cita.
(2, 11, 1, 'El oferente propone mover la cita por cruce de agenda', '2026-07-22 10:00:00', 'PENDING',    '2026-06-14 09:00:00', NULL),

-- 2. PENDING sobre la solicitud 6 (cli 5, ACCEPTED): propuesta de nueva hora.
(6, 5,  1, 'Propuesta de nueva hora para el servicio agendado',    '2026-07-21 09:00:00', 'PENDING',    '2026-06-16 12:00:00', NULL),

-- 3. SUPERSEDED sobre la solicitud 5 (cli 5, RESCHEDULED): el cliente reprogramo libremente
--    y la propuesta del oferente quedo superada.
(5, 5,  1, 'El cliente reprogramo libremente; la propuesta quedo superada', '2026-07-12 13:00:00', 'SUPERSEDED', '2026-06-14 08:30:00', '2026-06-15 10:00:00'),

-- 4. REJECTED sobre la solicitud 2 (cli 11): una primera propuesta que el cliente rechazo
--    (la solicitud siguio ACCEPTED con su fecha original).
(2, 11, 1, 'Primera propuesta rechazada por el cliente',           '2026-07-25 15:00:00', 'REJECTED',   '2026-06-13 12:00:00', '2026-06-13 18:00:00'),

-- 5. CANCELLED sobre la solicitud 3 (cli 12): el oferente retiro su propuesta.
(3, 12, 1, 'Propuesta cancelada por el propio oferente',           '2026-08-05 16:00:00', 'CANCELLED',  '2026-06-13 08:00:00', '2026-06-13 09:00:00'),

-- 6. ACCEPTED sobre la solicitud 8 (cli 11): el cliente acepto una propuesta previa.
(8, 11, 1, 'Propuesta aceptada por el cliente',                     '2026-06-11 08:00:00', 'ACCEPTED',   '2026-06-07 10:00:00', '2026-06-08 09:00:00');

