package vn.cinemaclub.booking;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BookingService {
    private final JdbcTemplate jdbc;

    public BookingService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> holdSeats(long showtimeId, List<String> requestedSeats, String email,
            List<String> roles, List<Integer> cinemaIds) {
        List<String> seats = requestedSeats.stream().map(String::trim).distinct().sorted().toList();
        if (seats.isEmpty() || seats.size() != requestedSeats.size() || seats.size() > 8
                || seats.stream().anyMatch(String::isBlank)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chọn từ 1 đến 8 ghế hợp lệ.");
        }

        String placeholders = String.join(",", java.util.Collections.nCopies(seats.size(), "?"));
        List<Object> parameters = new ArrayList<>();
        parameters.add(showtimeId);
        parameters.addAll(seats);
        List<Map<String, Object>> inventory = jdbc.queryForList(
                "SELECT id, cinema_id, seat_label, price_vnd, "
                        + "IF(status = 'AVAILABLE' OR (status = 'HELD' AND hold_expires_at <= UTC_TIMESTAMP()), 1, 0) AS can_book "
                        + "FROM screening_seats WHERE showtime_id = ? AND seat_label IN (" + placeholders + ") FOR UPDATE",
                parameters.toArray());
        if (inventory.size() != seats.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Một hoặc nhiều ghế không tồn tại.");
        }
        if (inventory.stream().anyMatch(row -> ((Number) row.get("can_book")).intValue() != 1)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Một hoặc nhiều ghế vừa được giữ hoặc bán.");
        }

        int cinemaId = ((Number) inventory.get(0).get("cinema_id")).intValue();
        if (roles.contains("STAFF_CASHIER") && !roles.contains("ADMIN") && !cinemaIds.contains(cinemaId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không được bán vé tại rạp này.");
        }

        long total = inventory.stream().mapToLong(row -> ((Number) row.get("price_vnd")).longValue()).sum();
        String reference = "CN" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).plusMinutes(5);
        jdbc.update("INSERT INTO bookings (reference, owner_email, cinema_id, seat_count, status, total_vnd, expires_at) "
                + "VALUES (?, ?, ?, ?, 'PENDING_PAYMENT', ?, ?)",
                reference, email, cinemaId, seats.size(), total, Timestamp.valueOf(expiresAt));

        Long bookingId = jdbc.queryForObject("SELECT id FROM bookings WHERE reference = ?", Long.class, reference);
        for (Map<String, Object> seat : inventory) {
            int changed = jdbc.update("UPDATE screening_seats SET status = 'HELD', booking_id = ?, hold_expires_at = ? "
                            + "WHERE id = ? AND (status = 'AVAILABLE' OR (status = 'HELD' AND hold_expires_at <= UTC_TIMESTAMP()))",
                    bookingId, Timestamp.valueOf(expiresAt), seat.get("id"));
            if (changed != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ghế vừa được đặt bởi khách khác.");
            }
        }
        return Map.of("reference", reference, "showtimeId", showtimeId, "seats", seats,
                "totalVnd", total, "expiresAt", expiresAt.toString(), "status", "PENDING_PAYMENT");
    }

    @Transactional
    public Map<String, Object> completeDemoPayment(String reference, boolean succeeded, String idempotencyKey,
            String email, List<String> roles, List<Integer> cinemaIds) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, owner_email, cinema_id, seat_count, status, total_vnd, expires_at "
                        + "FROM bookings WHERE reference = ? FOR UPDATE",
                reference);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn đặt vé.");
        }
        Map<String, Object> booking = rows.get(0);
        String status = (String) booking.get("status");
        int cinemaId = ((Number) booking.get("cinema_id")).intValue();
        boolean assignedCashier = roles.contains("STAFF_CASHIER") && cinemaIds.contains(cinemaId);
        if (!email.equals(booking.get("owner_email")) && !assignedCashier && !roles.contains("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền thanh toán đơn này.");
        }
        if ("CONFIRMED".equals(status)) {
            return ticketReceipt(reference);
        }
        if (!"PENDING_PAYMENT".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn đặt vé không còn chờ thanh toán.");
        }

        Long bookingId = ((Number) booking.get("id")).longValue();
        List<Map<String, Object>> heldSeats = jdbc.queryForList(
                "SELECT id, seat_label, CASE WHEN hold_expires_at <= UTC_TIMESTAMP() THEN 1 ELSE 0 END AS expired "
                        + "FROM screening_seats WHERE booking_id = ? AND status = 'HELD' FOR UPDATE", bookingId);
        int expectedSeatCount = ((Number) booking.get("seat_count")).intValue();
        if (heldSeats.size() != expectedSeatCount
                || heldSeats.stream().anyMatch(seat -> ((Number) seat.get("expired")).intValue() == 1)) {
            expireBooking(bookingId);
            throw new ResponseStatusException(HttpStatus.GONE, "Thời gian giữ ghế đã hết.");
        }

        String paymentKey = (idempotencyKey == null || idempotencyKey.isBlank())
                ? UUID.randomUUID().toString() : idempotencyKey;
        if (!succeeded) {
            jdbc.update("INSERT INTO payment_attempts (booking_id, status, amount_vnd, idempotency_key) "
                    + "VALUES (?, 'FAILED', ?, ?)", bookingId, booking.get("total_vnd"), paymentKey);
            jdbc.update("UPDATE bookings SET status = 'PAYMENT_FAILED' WHERE id = ?", bookingId);
            jdbc.update("UPDATE screening_seats SET status = 'AVAILABLE', booking_id = NULL, hold_expires_at = NULL "
                    + "WHERE booking_id = ? AND status = 'HELD'", bookingId);
            return Map.of("reference", reference, "status", "PAYMENT_FAILED",
                    "message", "Thanh toán mô phỏng thất bại; ghế đã được trả lại.");
        }

        jdbc.update("INSERT INTO payment_attempts (booking_id, status, amount_vnd, idempotency_key) "
                + "VALUES (?, 'SUCCEEDED', ?, ?)", bookingId, booking.get("total_vnd"), paymentKey);
        for (Map<String, Object> seat : heldSeats) {
            String ticketCode = "CINE-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
            jdbc.update("INSERT INTO tickets (booking_id, screening_seat_id, ticket_code) VALUES (?, ?, ?)",
                    bookingId, seat.get("id"), ticketCode);
            jdbc.update("UPDATE screening_seats SET status = 'SOLD', hold_expires_at = NULL WHERE id = ?",
                    seat.get("id"));
        }
        jdbc.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", bookingId);
        return ticketReceipt(reference);
    }

    @Transactional
    public Map<String, Object> cancelBooking(String reference, String email,
            List<String> roles, List<Integer> cinemaIds) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, owner_email, cinema_id, status FROM bookings WHERE reference = ? FOR UPDATE",
                reference);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn đặt vé.");
        }

        Map<String, Object> booking = rows.get(0);
        int cinemaId = ((Number) booking.get("cinema_id")).intValue();
        boolean assignedCashier = roles.contains("STAFF_CASHIER") && cinemaIds.contains(cinemaId);
        if (!email.equals(booking.get("owner_email")) && !assignedCashier && !roles.contains("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền hủy đơn này.");
        }

        String status = (String) booking.get("status");
        if ("CANCELLED".equals(status) || "EXPIRED".equals(status)) {
            return Map.of("reference", reference, "status", status);
        }
        if (!"PENDING_PAYMENT".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn đặt vé không thể hủy ở trạng thái hiện tại.");
        }

        Long bookingId = ((Number) booking.get("id")).longValue();
        jdbc.update("UPDATE screening_seats SET status = 'AVAILABLE', booking_id = NULL, hold_expires_at = NULL "
                + "WHERE booking_id = ? AND status = 'HELD'", bookingId);
        jdbc.update("UPDATE bookings SET status = 'CANCELLED' WHERE id = ?", bookingId);
        return Map.of("reference", reference, "status", "CANCELLED");
    }

    public List<Map<String, Object>> seats(long showtimeId) {
        return jdbc.queryForList("SELECT seat_label, price_vnd, "
                + "CASE WHEN status = 'HELD' AND hold_expires_at <= UTC_TIMESTAMP() THEN 'AVAILABLE' ELSE status END AS status "
                + "FROM screening_seats WHERE showtime_id = ? ORDER BY seat_label", showtimeId);
    }

    @Transactional
    public int initializeSeats(long showtimeId, long cinemaId, long priceVnd) {
        Integer mismatchedSeats = jdbc.queryForObject(
                "SELECT COUNT(*) FROM screening_seats WHERE showtime_id = ? AND cinema_id <> ?",
                Integer.class, showtimeId, cinemaId);
        if (mismatchedSeats != null && mismatchedSeats > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Suất chiếu đã có sơ đồ ghế thuộc rạp khác.");
        }

        List<Object[]> seats = new ArrayList<>();
        for (char row : new char[] {'A', 'B', 'C', 'D', 'E', 'F'}) {
            for (int number = 1; number <= 10; number++) {
                seats.add(new Object[] {showtimeId, cinemaId, row + String.valueOf(number), priceVnd});
            }
        }
        jdbc.batchUpdate(
                "INSERT IGNORE INTO screening_seats (showtime_id, cinema_id, seat_label, price_vnd, status) "
                        + "VALUES (?, ?, ?, ?, 'AVAILABLE')",
                seats);
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM screening_seats WHERE showtime_id = ? AND cinema_id = ?",
                Integer.class, showtimeId, cinemaId);
    }

    public Map<String, Object> booking(String reference, String email, List<String> roles, List<Integer> cinemaIds) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, owner_email, cinema_id, status, total_vnd, expires_at "
                        + "FROM bookings WHERE reference = ?", reference);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn đặt vé.");
        }
        Map<String, Object> row = rows.get(0);
        int cinemaId = ((Number) row.get("cinema_id")).intValue();
        boolean assignedCashier = roles.contains("STAFF_CASHIER") && cinemaIds.contains(cinemaId);
        if (!email.equals(row.get("owner_email")) && !assignedCashier && !roles.contains("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền xem đơn đặt vé này.");
        }
        Map<String, Object> receipt = new HashMap<>(ticketReceipt(reference));
        receipt.put("status", row.get("status"));
        receipt.put("totalVnd", row.get("total_vnd"));
        receipt.put("expiresAt", row.get("expires_at"));
        return receipt;
    }

    public List<Map<String, Object>> searchStaffBookings(
            String query, List<String> roles, List<Integer> cinemaIds) {
        if (!isStaff(roles)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền quản lý vé.");
        }
        if (!roles.contains("ADMIN") && cinemaIds.isEmpty()) {
            return List.of();
        }

        String normalizedQuery = query == null ? "" : query.trim();
        String pattern = "%" + normalizedQuery + "%";
        StringBuilder sql = new StringBuilder(
                "SELECT b.id AS booking_id, b.reference, b.owner_email, b.cinema_id, b.status AS booking_status, "
                        + "b.total_vnd, b.seat_count, b.created_at, ss.showtime_id, s.starts_at, "
                        + "m.title AS movie_title, c.name AS cinema_name, s.auditorium_name, "
                        + "t.ticket_code, t.ticket_status, t.checked_in_at, ss.seat_label "
                        + "FROM bookings b "
                        + "JOIN tickets t ON t.booking_id = b.id "
                        + "JOIN screening_seats ss ON ss.id = t.screening_seat_id "
                        + "JOIN cinema_catalog.showtimes s ON s.id = ss.showtime_id "
                        + "JOIN cinema_catalog.movies m ON m.id = s.movie_id "
                        + "JOIN cinema_catalog.cinemas c ON c.id = s.cinema_id "
                        + "WHERE b.status IN ('CONFIRMED', 'CANCELLED') "
                        + "AND (? = '' OR b.reference LIKE ? OR b.owner_email LIKE ? "
                        + "OR EXISTS (SELECT 1 FROM tickets search_ticket WHERE search_ticket.booking_id = b.id "
                        + "AND search_ticket.ticket_code LIKE ?))");
        List<Object> parameters = new ArrayList<>();
        parameters.add(normalizedQuery);
        parameters.add(pattern);
        parameters.add(pattern);
        parameters.add(pattern);
        if (!roles.contains("ADMIN")) {
            String placeholders = String.join(",", Collections.nCopies(cinemaIds.size(), "?"));
            sql.append(" AND b.cinema_id IN (").append(placeholders).append(")");
            parameters.addAll(cinemaIds);
        }
        sql.append(" ORDER BY b.created_at DESC LIMIT 50");

        Map<String, Map<String, Object>> bookings = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> ticketsByReference = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(sql.toString(), parameters.toArray())) {
            String reference = (String) row.get("reference");
            Map<String, Object> result = bookings.computeIfAbsent(reference, ignored -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("reference", reference);
                item.put("customerEmail", row.get("owner_email"));
                item.put("cinemaId", row.get("cinema_id"));
                item.put("cinemaName", row.get("cinema_name"));
                item.put("showtimeId", row.get("showtime_id"));
                item.put("startsAt", row.get("starts_at"));
                item.put("movieTitle", row.get("movie_title"));
                item.put("auditoriumName", row.get("auditorium_name"));
                item.put("status", row.get("booking_status"));
                item.put("totalVnd", row.get("total_vnd"));
                item.put("seatCount", row.get("seat_count"));
                item.put("createdAt", row.get("created_at"));
                List<Map<String, Object>> ticketList = new ArrayList<>();
                item.put("tickets", ticketList);
                ticketsByReference.put(reference, ticketList);
                return item;
            });
            if (row.get("ticket_code") != null) {
                Map<String, Object> ticket = new LinkedHashMap<>();
                ticket.put("ticketCode", row.get("ticket_code"));
                ticket.put("ticketStatus", row.get("ticket_status"));
                ticket.put("checkedInAt", row.get("checked_in_at"));
                ticket.put("seat", row.get("seat_label"));
                ticketsByReference.get(reference).add(ticket);
            }
        }
        return new ArrayList<>(bookings.values());
    }

    @Transactional
    public Map<String, Object> cancelStaffBooking(
            String reference, List<String> roles, List<Integer> cinemaIds) {
        Map<String, Object> booking = lockStaffBooking(reference, roles, cinemaIds);
        ensureManageableConfirmedBooking(booking);
        long bookingId = ((Number) booking.get("id")).longValue();

        jdbc.update("UPDATE tickets SET ticket_status = 'CANCELLED' "
                + "WHERE booking_id = ? AND ticket_status = 'VALID'", bookingId);
        jdbc.update("UPDATE screening_seats SET status = 'AVAILABLE', booking_id = NULL, hold_expires_at = NULL "
                + "WHERE booking_id = ? AND status = 'SOLD'", bookingId);
        jdbc.update("UPDATE bookings SET status = 'CANCELLED' WHERE id = ?", bookingId);
        return Map.of("reference", reference, "status", "CANCELLED",
                "message", "Đã hủy vé. Thanh toán hiện là mô phỏng nên không có khoản tiền thật được hoàn.");
    }

    @Transactional
    public Map<String, Object> changeStaffBooking(
            String reference, long showtimeId, List<String> requestedSeats,
            List<String> roles, List<Integer> cinemaIds) {
        Map<String, Object> booking = lockStaffBooking(reference, roles, cinemaIds);
        ensureManageableConfirmedBooking(booking);

        List<String> seats = requestedSeats.stream().map(String::trim).map(String::toUpperCase)
                .distinct().sorted().toList();
        int expectedSeatCount = ((Number) booking.get("seat_count")).intValue();
        if (seats.isEmpty() || seats.size() != requestedSeats.size()
                || seats.size() != expectedSeatCount || seats.size() > 8
                || seats.stream().anyMatch(String::isBlank)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Số ghế mới phải đúng bằng số vé trong đơn.");
        }

        List<Map<String, Object>> targetShowtimes = jdbc.queryForList(
                "SELECT s.cinema_id FROM cinema_catalog.showtimes s "
                        + "JOIN cinema_catalog.cinemas c ON c.id = s.cinema_id "
                        + "WHERE s.id = ? AND s.status = 'ON_SALE' AND s.starts_at > UTC_TIMESTAMP() "
                        + "AND c.status = 'ACTIVE'",
                showtimeId);
        if (targetShowtimes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Suất chiếu mới không còn mở bán hoặc đã bắt đầu.");
        }
        long targetCinemaId = ((Number) targetShowtimes.get(0).get("cinema_id")).longValue();
        if (!hasCinemaAccess(roles, cinemaIds, targetCinemaId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Bạn không được xử lý vé tại rạp của suất chiếu mới.");
        }

        String placeholders = String.join(",", Collections.nCopies(seats.size(), "?"));
        List<Object> parameters = new ArrayList<>();
        parameters.add(showtimeId);
        parameters.addAll(seats);
        List<Map<String, Object>> targetSeats = jdbc.queryForList(
                "SELECT id, cinema_id, seat_label, price_vnd, status, booking_id "
                        + "FROM screening_seats WHERE showtime_id = ? AND seat_label IN ("
                        + placeholders + ") ORDER BY seat_label FOR UPDATE",
                parameters.toArray());
        if (targetSeats.size() != seats.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Không tìm thấy đủ ghế ở suất chiếu mới.");
        }

        long bookingId = ((Number) booking.get("id")).longValue();
        for (Map<String, Object> seat : targetSeats) {
            boolean sameCinema = ((Number) seat.get("cinema_id")).longValue() == targetCinemaId;
            Object assignedBooking = seat.get("booking_id");
            boolean alreadyInBooking = assignedBooking instanceof Number
                    && ((Number) assignedBooking).longValue() == bookingId;
            boolean available = "AVAILABLE".equals(seat.get("status")) || alreadyInBooking;
            if (!sameCinema || !available) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Một hoặc nhiều ghế ở suất chiếu mới không còn trống.");
            }
        }

        List<Map<String, Object>> tickets = jdbc.queryForList(
                "SELECT id FROM tickets WHERE booking_id = ? AND ticket_status = 'VALID' "
                        + "ORDER BY screening_seat_id FOR UPDATE",
                bookingId);
        if (tickets.size() != expectedSeatCount) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Số vé hợp lệ trong đơn không khớp; không thể đổi vé.");
        }

        long newTotal = targetSeats.stream()
                .mapToLong(seat -> ((Number) seat.get("price_vnd")).longValue())
                .sum();
        jdbc.update("UPDATE screening_seats SET status = 'AVAILABLE', booking_id = NULL, hold_expires_at = NULL "
                + "WHERE booking_id = ? AND status = 'SOLD'", bookingId);
        for (Map<String, Object> seat : targetSeats) {
            int changed = jdbc.update(
                    "UPDATE screening_seats SET status = 'SOLD', booking_id = ?, hold_expires_at = NULL "
                            + "WHERE id = ? AND status = 'AVAILABLE'",
                    bookingId, seat.get("id"));
            if (changed != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Ghế ở suất chiếu mới vừa được người khác đặt.");
            }
        }
        for (int index = 0; index < tickets.size(); index++) {
            jdbc.update("UPDATE tickets SET screening_seat_id = ? WHERE id = ? AND ticket_status = 'VALID'",
                    targetSeats.get(index).get("id"), tickets.get(index).get("id"));
        }
        jdbc.update("UPDATE bookings SET cinema_id = ?, total_vnd = ? WHERE id = ?",
                targetCinemaId, newTotal, bookingId);

        Map<String, Object> receipt = new HashMap<>(ticketReceipt(reference));
        receipt.put("status", "CONFIRMED");
        receipt.put("totalVnd", newTotal);
        return receipt;
    }

    @Transactional
    public Map<String, Object> validateTicket(String ticketCode, List<String> roles, List<Integer> cinemaIds) {
        String normalizedCode = ticketCode.trim().toUpperCase();
        List<Map<String, Object>> bookingIds = jdbc.queryForList(
                "SELECT booking_id FROM tickets WHERE ticket_code = ?",
                normalizedCode);
        if (bookingIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy vé hợp lệ.");
        }
        Long bookingId = ((Number) bookingIds.get(0).get("booking_id")).longValue();
        List<Map<String, Object>> lockedBookings = jdbc.queryForList(
                "SELECT id FROM bookings WHERE id = ? FOR UPDATE", bookingId);
        if (lockedBookings.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn đặt vé.");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.id, t.checked_in_at, t.booking_id, t.ticket_status, ss.seat_label, "
                        + "ss.cinema_id, ss.status AS seat_status, b.reference, b.status AS booking_status "
                        + "FROM tickets t JOIN screening_seats ss ON ss.id = t.screening_seat_id "
                        + "JOIN bookings b ON b.id = t.booking_id WHERE t.ticket_code = ? FOR UPDATE",
                normalizedCode);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy vé hợp lệ.");
        }
        Map<String, Object> ticket = rows.get(0);
        if (!roles.contains("ADMIN") && !cinemaIds.contains(((Number) ticket.get("cinema_id")).intValue())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Vé này không thuộc rạp được phân công.");
        }
        if (ticket.get("checked_in_at") != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Vé này đã được sử dụng trước đó.");
        }
        if (!"VALID".equals(ticket.get("ticket_status"))
                || !"CONFIRMED".equals(ticket.get("booking_status"))
                || !"SOLD".equals(ticket.get("seat_status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Vé này đã bị hủy hoặc không còn hiệu lực.");
        }
        jdbc.update("UPDATE tickets SET checked_in_at = UTC_TIMESTAMP() WHERE id = ?", ticket.get("id"));
        return Map.of("ticketCode", normalizedCode, "bookingReference", ticket.get("reference"),
                "seat", ticket.get("seat_label"), "status", "CHECKED_IN");
    }

    private Map<String, Object> lockStaffBooking(
            String reference, List<String> roles, List<Integer> cinemaIds) {
        if (!isStaff(roles)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền quản lý vé.");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, owner_email, cinema_id, seat_count, status "
                        + "FROM bookings WHERE reference = ? FOR UPDATE",
                reference);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn đặt vé.");
        }
        Map<String, Object> booking = rows.get(0);
        long cinemaId = ((Number) booking.get("cinema_id")).longValue();
        if (!hasCinemaAccess(roles, cinemaIds, cinemaId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Đơn vé này không thuộc rạp được phân công.");
        }
        return booking;
    }

    private void ensureManageableConfirmedBooking(Map<String, Object> booking) {
        if (!"CONFIRMED".equals(booking.get("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Chỉ có thể xử lý đơn vé đã thanh toán và chưa bị hủy.");
        }

        long bookingId = ((Number) booking.get("id")).longValue();
        List<Map<String, Object>> tickets = jdbc.queryForList(
                "SELECT ticket_status, checked_in_at FROM tickets WHERE booking_id = ? FOR UPDATE",
                bookingId);
        if (tickets.size() != ((Number) booking.get("seat_count")).intValue()
                || tickets.stream().anyMatch(ticket -> !"VALID".equals(ticket.get("ticket_status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Số vé hợp lệ trong đơn không khớp; không thể xử lý.");
        }

        if (tickets.stream().anyMatch(ticket -> ticket.get("checked_in_at") != null)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Không thể hủy hoặc đổi vé đã check-in.");
        }

        Integer startedShowtimes = jdbc.queryForObject(
                "SELECT COUNT(*) FROM tickets t "
                        + "JOIN screening_seats ss ON ss.id = t.screening_seat_id "
                        + "JOIN cinema_catalog.showtimes s ON s.id = ss.showtime_id "
                        + "WHERE t.booking_id = ? AND t.ticket_status = 'VALID' "
                        + "AND s.starts_at <= UTC_TIMESTAMP()",
                Integer.class, bookingId);
        if (startedShowtimes != null && startedShowtimes > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Chỉ có thể hủy hoặc đổi vé trước giờ chiếu.");
        }
    }

    private boolean isStaff(List<String> roles) {
        return roles.contains("ADMIN") || roles.stream().anyMatch(role -> role.startsWith("STAFF_"));
    }

    private boolean hasCinemaAccess(List<String> roles, List<Integer> cinemaIds, long cinemaId) {
        return roles.contains("ADMIN")
                || (isStaff(roles) && cinemaIds.contains(Math.toIntExact(cinemaId)));
    }

    public Map<String, Object> overview() {
        Map<String, Object> totals = jdbc.queryForMap(
                "SELECT COUNT(*) AS bookings_today, "
                        + "COALESCE(SUM(CASE WHEN status = 'CONFIRMED' THEN total_vnd ELSE 0 END), 0) AS demo_sales_vnd "
                        + "FROM bookings WHERE DATE(created_at) = UTC_DATE()");
        return totals;
    }

    @Transactional
    @Scheduled(fixedDelayString = "${app.holds.cleanup-interval-ms:30000}")
    public void releaseExpiredHolds() {
        jdbc.update("UPDATE bookings SET status = 'EXPIRED' WHERE status = 'PENDING_PAYMENT' AND expires_at <= UTC_TIMESTAMP()");
        jdbc.update("UPDATE screening_seats SET status = 'AVAILABLE', booking_id = NULL, hold_expires_at = NULL "
                + "WHERE status = 'HELD' AND hold_expires_at <= UTC_TIMESTAMP()");
    }

    private Map<String, Object> ticketReceipt(String reference) {
        List<Map<String, Object>> tickets = jdbc.queryForList(
                "SELECT t.ticket_code, ss.seat_label FROM tickets t "
                        + "JOIN screening_seats ss ON ss.id = t.screening_seat_id "
                        + "JOIN bookings b ON b.id = t.booking_id "
                        + "WHERE b.reference = ? AND t.ticket_status = 'VALID' ORDER BY ss.seat_label",
                reference);
        List<String> seatLabels = tickets.stream().map(ticket -> (String) ticket.get("seat_label")).toList();
        List<String> ticketCodes = tickets.stream().map(ticket -> (String) ticket.get("ticket_code")).toList();
        return Map.of("reference", reference, "seats", seatLabels, "ticketCodes", ticketCodes);
    }

    private void expireBooking(long bookingId) {
        jdbc.update("UPDATE bookings SET status = 'EXPIRED' WHERE id = ?", bookingId);
        jdbc.update("UPDATE screening_seats SET status = 'AVAILABLE', booking_id = NULL, hold_expires_at = NULL "
                + "WHERE booking_id = ? AND status = 'HELD'", bookingId);
    }
}
