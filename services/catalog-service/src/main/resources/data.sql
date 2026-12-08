INSERT IGNORE INTO cinemas (id, name, address, status)
VALUES (1, 'Cinema Club Demo Hà Nội', 'Cầu Giấy, Hà Nội', 'ACTIVE');

UPDATE cinemas
SET name = 'Cinema Club Demo Hà Nội',
    address = 'Cầu Giấy, Hà Nội',
    status = 'ACTIVE'
WHERE id = 1;

UPDATE cinemas SET status = CASE WHEN id = 1 THEN 'ACTIVE' ELSE 'INACTIVE' END;

INSERT INTO auditoriums (cinema_id, name, capacity, status)
VALUES
  (1, 'Phòng 01', 60, 'ACTIVE'),
  (1, 'Phòng 02', 60, 'ACTIVE'),
  (1, 'Phòng 03', 60, 'ACTIVE'),
  (1, 'Phòng 04', 60, 'ACTIVE'),
  (1, 'Phòng 05', 60, 'ACTIVE')
ON DUPLICATE KEY UPDATE capacity = VALUES(capacity), status = VALUES(status);

DELETE FROM showtimes
WHERE id IN (101, 102, 103, 104, 201, 202, 203, 204, 301, 302, 303, 304,
             401, 402, 403, 404, 501, 502, 503, 504, 601, 602, 603, 604)
  AND movie_id IN (1, 2, 3, 4, 5, 6);

DELETE FROM movies
WHERE id IN (1, 2, 3, 4, 5, 6)
  AND title IN ('Kẻ Du Hành Cuối Cùng', 'Mùa Hè Năm Ấy', 'Vùng Tối Bí Ẩn',
                'Đường Đua Rực Lửa', 'Thành Phố Trên Mây', 'Bữa Tiệc Cuối Cùng')
  AND NOT EXISTS (SELECT 1 FROM showtimes s WHERE s.movie_id = movies.id)
  AND NOT EXISTS (SELECT 1 FROM tmdb_movie_mappings t WHERE t.movie_id = movies.id);

UPDATE movies SET runtime_minutes = 120;
