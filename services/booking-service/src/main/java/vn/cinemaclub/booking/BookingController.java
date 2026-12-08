package vn.cinemaclub.booking;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class BookingController {
    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @GetMapping("/showtimes/{showtimeId}/seats")
    public List<Map<String, Object>> seats(@PathVariable long showtimeId) {
        return bookingService.seats(showtimeId);
    }

    @PostMapping("/admin/showtimes/{showtimeId}/seats")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> initializeSeats(
            @PathVariable @Positive long showtimeId,
            @Valid @RequestBody SeatInventoryRequest request) {
        int seatCount = bookingService.initializeSeats(showtimeId, request.cinemaId(), request.priceVnd());
        return Map.of("showtimeId", showtimeId, "seatCount", seatCount);
    }

    @PostMapping("/bookings/holds")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'STAFF_CASHIER', 'ADMIN')")
    public Map<String, Object> holdSeats(@Valid @RequestBody HoldRequest request, @AuthenticationPrincipal Jwt jwt) {
        return bookingService.holdSeats(request.showtimeId(), request.seats(), jwt.getSubject(),
                roles(jwt), cinemaIds(jwt));
    }

    @PostMapping("/bookings/{reference}/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'STAFF_CASHIER', 'ADMIN')")
    public Map<String, Object> cancelBooking(@PathVariable String reference, @AuthenticationPrincipal Jwt jwt) {
        return bookingService.cancelBooking(reference, jwt.getSubject(), roles(jwt), cinemaIds(jwt));
    }

    @PostMapping("/bookings/{reference}/demo-payment")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'STAFF_CASHIER', 'ADMIN')")
    public Map<String, Object> completePayment(
            @PathVariable String reference,
            @Valid @RequestBody DemoPaymentRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return bookingService.completeDemoPayment(reference, request.succeeded(), request.idempotencyKey(),
                jwt.getSubject(), roles(jwt), cinemaIds(jwt));
    }

    @GetMapping("/bookings/{reference}")
    public Map<String, Object> booking(@PathVariable String reference, @AuthenticationPrincipal Jwt jwt) {
        return bookingService.booking(reference, jwt.getSubject(), roles(jwt), cinemaIds(jwt));
    }

    @PostMapping("/staff/tickets/validate")
    @PreAuthorize("hasAnyRole('STAFF_CHECKER', 'ADMIN')")
    public Map<String, Object> validateTicket(
            @Valid @RequestBody TicketValidationRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return bookingService.validateTicket(request.ticketCode(), roles(jwt), cinemaIds(jwt));
    }

    @GetMapping("/staff/bookings")
    @PreAuthorize("hasAnyRole('STAFF_CASHIER', 'STAFF_CHECKER', 'ADMIN')")
    public List<Map<String, Object>> staffBookings(
            @RequestParam(defaultValue = "") String query,
            @AuthenticationPrincipal Jwt jwt) {
        return bookingService.searchStaffBookings(query, roles(jwt), cinemaIds(jwt));
    }

    @PostMapping("/staff/bookings/{reference}/cancel")
    @PreAuthorize("hasAnyRole('STAFF_CASHIER', 'STAFF_CHECKER', 'ADMIN')")
    public Map<String, Object> cancelStaffBooking(
            @PathVariable String reference,
            @AuthenticationPrincipal Jwt jwt) {
        return bookingService.cancelStaffBooking(reference, roles(jwt), cinemaIds(jwt));
    }

    @PostMapping("/staff/bookings/{reference}/change")
    @PreAuthorize("hasAnyRole('STAFF_CASHIER', 'STAFF_CHECKER', 'ADMIN')")
    public Map<String, Object> changeStaffBooking(
            @PathVariable String reference,
            @Valid @RequestBody StaffBookingChangeRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return bookingService.changeStaffBooking(
                reference, request.showtimeId(), request.seats(), roles(jwt), cinemaIds(jwt));
    }

    @GetMapping("/admin/overview")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> overview() {
        return bookingService.overview();
    }

    private List<String> roles(Jwt jwt) {
        return jwt.getClaimAsStringList("roles");
    }

    private List<Integer> cinemaIds(Jwt jwt) {
        return jwt.getClaimAsStringList("cinemaIds").stream().map(Integer::valueOf).toList();
    }

    public record HoldRequest(
            @Positive long showtimeId,
            @NotEmpty @Size(max = 8) List<@NotBlank String> seats) {}

    public record DemoPaymentRequest(
            @NotNull Boolean succeeded,
            @Size(max = 100) String idempotencyKey) {}

    public record TicketValidationRequest(@NotBlank @Size(max = 40) String ticketCode) {}

    public record StaffBookingChangeRequest(
            @Positive long showtimeId,
            @NotEmpty @Size(max = 8) List<@NotBlank @Size(max = 8) String> seats) {}

    public record SeatInventoryRequest(@Positive long cinemaId, @Positive long priceVnd) {}
}
