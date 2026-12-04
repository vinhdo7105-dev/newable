CREATE TABLE IF NOT EXISTS users (
  email VARCHAR(190) PRIMARY KEY,
  full_name VARCHAR(120) NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS user_roles (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_email VARCHAR(190) NOT NULL,
  role_code VARCHAR(32) NOT NULL,
  cinema_id BIGINT NULL,
  CONSTRAINT fk_user_roles_user FOREIGN KEY (user_email) REFERENCES users(email),
  CONSTRAINT uq_user_role_scope UNIQUE (user_email, role_code, cinema_id)
);
