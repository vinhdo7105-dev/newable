CREATE DATABASE IF NOT EXISTS cinema_identity CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS cinema_catalog CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS cinema_booking CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON cinema_identity.* TO 'cinema'@'%';
GRANT ALL PRIVILEGES ON cinema_catalog.* TO 'cinema'@'%';
GRANT ALL PRIVILEGES ON cinema_booking.* TO 'cinema'@'%';
