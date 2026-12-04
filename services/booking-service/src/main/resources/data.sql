DELETE ss
FROM screening_seats ss
LEFT JOIN tickets t ON t.screening_seat_id = ss.id
WHERE ss.showtime_id IN (101, 102, 103, 104, 201, 202, 203, 204, 301, 302, 303, 304,
                         401, 402, 403, 404, 501, 502, 503, 504, 601, 602, 603, 604)
  AND ss.booking_id IS NULL
  AND t.id IS NULL;
