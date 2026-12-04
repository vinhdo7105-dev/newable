package vn.cinemaclub.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class CatalogControllerTest {
    private JdbcTemplate jdbc;
    private CatalogController controller;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        controller = new CatalogController(jdbc, mock(TmdbMovieService.class));
        when(jdbc.queryForList(contains("FROM movies"), eq(Long.class), eq(1L))).thenReturn(List.of(1L));
        when(jdbc.queryForList(contains("FROM auditoriums"), eq(Long.class), eq(1L), eq("Phòng 01")))
                .thenReturn(List.of(1L));
    }

    @Test
    void rejectsAnotherShowtimeThatOverlapsInTheSameRoom() {
        LocalDateTime startsAt = LocalDateTime.of(2030, 5, 1, 10, 0);
        when(jdbc.queryForList(contains("FROM showtimes"), eq(Long.class), eq(1L), eq("Phòng 01"),
                any(Timestamp.class), any(Timestamp.class))).thenReturn(List.of(77L));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.createShowtime(request(startsAt)));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void storesTheShowtimeWithAnEndTimeTwoHoursAfterStart() {
        LocalDateTime startsAt = LocalDateTime.of(2030, 5, 1, 10, 0);
        when(jdbc.queryForList(contains("FROM showtimes"), eq(Long.class), eq(1L), eq("Phòng 01"),
                any(Timestamp.class), any(Timestamp.class))).thenReturn(List.of());
        doReturn(1).when(jdbc).update(anyString(), any(Object[].class));
        when(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class)).thenReturn(900L);

        var result = controller.createShowtime(request(startsAt));

        assertEquals(startsAt.toString(), result.get("startsAt"));
        assertEquals(startsAt.plusMinutes(120).toString(), result.get("endsAt"));
        assertEquals(900L, result.get("id"));
        verify(jdbc).queryForList(contains("starts_at < ? AND ends_at > ?"), eq(Long.class), eq(1L),
                eq("Phòng 01"), eq(Timestamp.valueOf(startsAt.plusMinutes(120))), eq(Timestamp.valueOf(startsAt)));
    }

    @Test
    void syncsAnApiMovieToTheCatalogForShowtimeReferences() {
        when(jdbc.queryForList(contains("FROM tmdb_movie_mappings"), eq(Long.class), eq(603L)))
                .thenReturn(List.of());
        doReturn(1).when(jdbc).update(anyString(), any(Object[].class));
        when(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class)).thenReturn(900L);

        var result = controller.syncTmdbMovie(
                new CatalogController.TmdbMovieRequest(603, "The Matrix", "The Matrix",
                        "A computer hacker learns the truth.", "Action, Science Fiction",
                        "https://image.tmdb.org/t/p/w500/matrix.jpg"));

        assertEquals(900L, result.get("id"));
        assertEquals(603L, result.get("tmdbId"));
        assertEquals("The Matrix", result.get("title"));
        verify(jdbc).update(contains("INSERT INTO tmdb_movie_mappings"), any(Object[].class));
    }

    private CatalogController.ShowtimeRequest request(LocalDateTime startsAt) {
        return new CatalogController.ShowtimeRequest(1, 1, "Phòng 01", startsAt, 95000);
    }
}
