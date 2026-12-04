package vn.cinemaclub.booking;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    @Transactional
    public Map<String, Object> validateTicket(String ticketCode, List<String> roles, List<Integer> cinemaIds) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.id, t.checked_in_at, t.booking_id, ss.seat_label, ss.cinema_id, b.reference "
                        + "FROM tickets t JOIN screening_seats ss ON ss.id = t.screening_seat_id "
                        + "JOIN bookings b ON b.id = t.booking_id WHERE t.ticket_code = ? FOR UPDATE",
                ticketCode.trim().toUpperCase());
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
        jdbc.update("UPDATE tickets SET checked_in_at = UTC_TIMESTAMP() WHERE id = ?", ticket.get("id"));
        return Map.of("ticketCode", ticketCode.trim().toUpperCase(), "bookingReference", ticket.get("reference"),
                "seat", ticket.get("seat_label"), "status", "CHECKED_IN");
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
                        + "JOIN bookings b ON b.id = t.booking_id WHERE b.reference = ? ORDER BY ss.seat_label",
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
