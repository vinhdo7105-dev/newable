package vn.cinemaclub.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {
    @Mock
    JdbcTemplate jdbc;

    @InjectMocks
    BookingService bookingService;

    @Test
    void holdSeatsRejectsDuplicateSeatLabelsBeforeDatabaseAccess() {
        assertThatThrownBy(() -> bookingService.holdSeats(101, List.of("A1", "A1"),
                "customer@cinema.demo", List.of("CUSTOMER"), List.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        verifyNoInteractions(jdbc);
    }

    @Test
    void holdSeatsRejectsUnavailableSeatWithoutCreatingBooking() {
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "cinema_id", 1, "seat_label", "A1",
                        "price_vnd", 95000, "can_book", 0)));

        assertThatThrownBy(() -> bookingService.holdSeats(101, List.of("A1"),
                "customer@cinema.demo", List.of("CUSTOMER"), List.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(jdbc).queryForList(anyString(), any(Object[].class));
        verify(jdbc, org.mockito.Mockito.never()).update(anyString(), any(Object[].class));
    }

    @Test
    void initializesSixtySeatsForANewShowtime() {
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.eq(Integer.class), org.mockito.ArgumentMatchers.eq(501L),
                org.mockito.ArgumentMatchers.eq(1L))).thenReturn(0, 60);

        assertThat(bookingService.initializeSeats(501, 1, 95000)).isEqualTo(60);

        verify(jdbc).batchUpdate(anyString(), anyList());
    }

    @Test
    void cancelBookingReleasesHeldSeatsForItsOwner() {
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 42L, "owner_email", "customer@cinema.demo",
                        "cinema_id", 1, "status", "PENDING_PAYMENT")));

        Map<String, Object> result = bookingService.cancelBooking(
                "CN12345678", "customer@cinema.demo", List.of("CUSTOMER"), List.of());

        assertThat(result).containsEntry("status", "CANCELLED");
        verify(jdbc).update(contains("UPDATE screening_seats SET status = 'AVAILABLE'"), eq(42L));
        verify(jdbc).update(contains("UPDATE bookings SET status = 'CANCELLED'"), eq(42L));
    }

    @Test
    void cancelBookingRejectsAnotherCustomersRequest() {
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 42L, "owner_email", "customer@cinema.demo",
                        "cinema_id", 1, "status", "PENDING_PAYMENT")));

        assertThatThrownBy(() -> bookingService.cancelBooking(
                "CN12345678", "other@cinema.demo", List.of("CUSTOMER"), List.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(jdbc, org.mockito.Mockito.never()).update(anyString(), any(Object[].class));
    }
}
