CREATE TABLE IF NOT EXISTS cinemas (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  name VARCHAR(120) NOT NULL,
  address VARCHAR(255) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS movies (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  title VARCHAR(180) NOT NULL,
  original_title VARCHAR(180) NOT NULL,
  synopsis TEXT NOT NULL,
  genre VARCHAR(80) NOT NULL,
  runtime_minutes INT NOT NULL,
  age_rating VARCHAR(8) NOT NULL,
  poster_url VARCHAR(500) NULL,
  status VARCHAR(20) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS tmdb_movie_mappings (
  tmdb_id BIGINT PRIMARY KEY,
  movie_id BIGINT NOT NULL UNIQUE,
  CONSTRAINT fk_tmdb_movie_mapping_movie FOREIGN KEY (movie_id) REFERENCES movies(id)
);

CREATE TABLE IF NOT EXISTS auditoriums (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  cinema_id BIGINT NOT NULL,
  name VARCHAR(80) NOT NULL,
  capacity INT NOT NULL DEFAULT 60,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  CONSTRAINT fk_auditoriums_cinema FOREIGN KEY (cinema_id) REFERENCES cinemas(id),
  CONSTRAINT uq_auditoriums_cinema_name UNIQUE (cinema_id, name)
);

CREATE TABLE IF NOT EXISTS showtimes (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  movie_id BIGINT NOT NULL,
  cinema_id BIGINT NOT NULL,
  auditorium_name VARCHAR(80) NOT NULL,
  starts_at DATETIME NOT NULL,
  ends_at DATETIME NOT NULL,
  base_price_vnd BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ON_SALE',
  CONSTRAINT fk_showtimes_movie FOREIGN KEY (movie_id) REFERENCES movies(id),
  CONSTRAINT fk_showtimes_cinema FOREIGN KEY (cinema_id) REFERENCES cinemas(id),
  INDEX idx_showtimes_cinema_starts (cinema_id, starts_at),
  INDEX idx_showtimes_movie_starts (movie_id, starts_at)
);
