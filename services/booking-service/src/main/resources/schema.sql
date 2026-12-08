CREATE TABLE IF NOT EXISTS bookings (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  reference VARCHAR(16) NOT NULL UNIQUE,
  owner_email VARCHAR(190) NOT NULL,
  cinema_id BIGINT NOT NULL,
  seat_count INT NOT NULL,
  status VARCHAR(24) NOT NULL,
  total_vnd BIGINT NOT NULL,
  expires_at DATETIME NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_bookings_owner_created (owner_email, created_at),
  INDEX idx_bookings_status_expiry (status, expires_at)
);

CREATE TABLE IF NOT EXISTS screening_seats (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  showtime_id BIGINT NOT NULL,
  cinema_id BIGINT NOT NULL,
  seat_label VARCHAR(8) NOT NULL,
  price_vnd BIGINT NOT NULL,
  status VARCHAR(12) NOT NULL DEFAULT 'AVAILABLE',
  booking_id BIGINT NULL,
  hold_expires_at DATETIME NULL,
  CONSTRAINT fk_screening_seats_booking FOREIGN KEY (booking_id) REFERENCES bookings(id),
  CONSTRAINT uq_screening_seat UNIQUE (showtime_id, seat_label),
  INDEX idx_screening_seats_availability (showtime_id, status)
);

CREATE TABLE IF NOT EXISTS payment_attempts (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  booking_id BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL,
  amount_vnd BIGINT NOT NULL,
  idempotency_key VARCHAR(100) NOT NULL UNIQUE,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_payments_booking FOREIGN KEY (booking_id) REFERENCES bookings(id)
);

CREATE TABLE IF NOT EXISTS tickets (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  booking_id BIGINT NOT NULL,
  screening_seat_id BIGINT NOT NULL,
  ticket_code VARCHAR(24) NOT NULL UNIQUE,
  ticket_status VARCHAR(16) NOT NULL DEFAULT 'VALID',
  checked_in_at DATETIME NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_tickets_booking FOREIGN KEY (booking_id) REFERENCES bookings(id),
  CONSTRAINT fk_tickets_screening_seat FOREIGN KEY (screening_seat_id) REFERENCES screening_seats(id),
  INDEX idx_tickets_screening_seat (screening_seat_id)
);
