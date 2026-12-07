package vn.cinemaclub.catalog;

import java.util.List;
import java.util.Map;
import java.sql.Timestamp;
import java.time.LocalDateTime;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class CatalogController {
    private final JdbcTemplate jdbc;
    private final TmdbMovieService tmdbMovieService;
    private final GeminiMovieAgentService geminiMovieAgentService;

    @Autowired
    public CatalogController(
            JdbcTemplate jdbc,
            TmdbMovieService tmdbMovieService,
            GeminiMovieAgentService geminiMovieAgentService) {
        this.jdbc = jdbc;
        this.tmdbMovieService = tmdbMovieService;
        this.geminiMovieAgentService = geminiMovieAgentService;
    }

    CatalogController(JdbcTemplate jdbc, TmdbMovieService tmdbMovieService) {
        this.jdbc = jdbc;
        this.tmdbMovieService = tmdbMovieService;
        this.geminiMovieAgentService = null;
    }

    @PostMapping("/tmdb/agent")
    public GeminiMovieAgentService.AgentAnswer answerTmdbAgent(
            @Valid @RequestBody AgentQuestion request) {
        return geminiMovieAgentService.answer(
                request.message(),
                request.history(),
                request.contextMovieId(),
                request.contextPersonId(),
                request.contextPersonName());
    }

    public record AgentQuestion(
            @NotBlank(message = "Câu hỏi không được để trống.")
            @Size(max = 500, message = "Câu hỏi tối đa 500 ký tự.") String message,
            @Valid @Size(max = 8, message = "Chỉ hỗ trợ tối đa 8 tin nhắn lịch sử.")
            List<GeminiMovieAgentService.ConversationMessage> history,
            @Positive Integer contextMovieId,
            @Positive Integer contextPersonId,
            @Size(max = 100) String contextPersonName) {}

    @GetMapping("/tmdb/search")
    public TmdbMovieService.TmdbMoviePage searchTmdbMovies(
            @RequestParam String query,
            @RequestParam(defaultValue = "1") int page) {
        String searchTerm = query.trim();
        if (searchTerm.length() < 2 || searchTerm.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Từ khóa tìm phim phải dài từ 2 đến 100 ký tự.");
        }
        return tmdbMovieService.search(searchTerm, page);
    }

    @GetMapping("/tmdb/now-playing")
    public TmdbMovieService.TmdbMoviePage nowPlayingMovies(
            @RequestParam(defaultValue = "1") int page) {
        return tmdbMovieService.nowPlaying(page);
    }

    @GetMapping("/tmdb/{tmdbId}")
    public TmdbMovieService.TmdbMovieDetails tmdbMovieDetails(@PathVariable long tmdbId) {
        if (tmdbId < 1 || tmdbId > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "TMDB ID không hợp lệ.");
        }
        return tmdbMovieService.details((int) tmdbId);
    }

    @GetMapping("/movies")
    public List<Map<String, Object>> movies(@RequestParam(defaultValue = "NOW_SHOWING") String status) {
        if (!List.of("NOW_SHOWING", "COMING_SOON", "ALL").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Trạng thái phim không hợp lệ.");
        }
        String sql = "SELECT m.id, m.title, m.original_title, m.synopsis, m.genre, m.runtime_minutes, "
                + "m.age_rating, m.poster_url, m.status, t.tmdb_id "
                + "FROM movies m LEFT JOIN tmdb_movie_mappings t ON t.movie_id = m.id "
                + ("ALL".equals(status) ? "" : "WHERE m.status = ? ") + "ORDER BY m.title";
        return "ALL".equals(status) ? jdbc.queryForList(sql) : jdbc.queryForList(sql, status);
    }

    @GetMapping("/movies/{movieId}")
    public Map<String, Object> movie(@PathVariable long movieId) {
        return jdbc.query("SELECT id, title, original_title, synopsis, genre, runtime_minutes, age_rating, poster_url, status "
                        + "FROM movies WHERE id = ?",
                result -> {
                    if (!result.next()) {
                        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy phim.");
                    }
                    return Map.of(
                            "id", result.getLong("id"),
                            "title", result.getString("title"),
                            "originalTitle", result.getString("original_title"),
                            "synopsis", result.getString("synopsis"),
                            "genre", result.getString("genre"),
                            "runtimeMinutes", result.getInt("runtime_minutes"),
                            "ageRating", result.getString("age_rating"),
                            "posterUrl", result.getString("poster_url") == null ? "" : result.getString("poster_url"),
                            "status", result.getString("status"));
                }, movieId);
    }

    @GetMapping("/cinemas")
    public List<Map<String, Object>> cinemas() {
        return jdbc.queryForList("SELECT id, name, address, status FROM cinemas WHERE status = 'ACTIVE' ORDER BY name");
    }

    @GetMapping("/cinemas/{cinemaId}/auditoriums")
    public List<Map<String, Object>> auditoriums(@PathVariable long cinemaId) {
        return jdbc.queryForList(
                "SELECT a.id, a.cinema_id, a.name, a.capacity FROM auditoriums a "
                        + "JOIN cinemas c ON c.id = a.cinema_id "
                        + "WHERE a.cinema_id = ? AND a.status = 'ACTIVE' AND c.status = 'ACTIVE' ORDER BY a.name",
                cinemaId);
    }

    @GetMapping("/showtimes")
    public List<Map<String, Object>> showtimes(
            @RequestParam(required = false) Long movieId,
            @RequestParam(required = false) Long cinemaId,
            @RequestParam(required = false) String date) {
        StringBuilder sql = new StringBuilder(
                "SELECT s.id, s.movie_id, tm.tmdb_id, m.title AS movie_title, m.runtime_minutes, "
                        + "s.cinema_id, c.name AS cinema_name, "
                        + "s.auditorium_name, s.starts_at, s.ends_at, s.base_price_vnd, s.status "
                        + "FROM showtimes s JOIN movies m ON m.id = s.movie_id "
                        + "JOIN cinemas c ON c.id = s.cinema_id "
                        + "LEFT JOIN tmdb_movie_mappings tm ON tm.movie_id = m.id "
                        + "WHERE s.status = 'ON_SALE' AND c.status = 'ACTIVE' ");
        java.util.ArrayList<Object> args = new java.util.ArrayList<>();
        if (movieId != null) {
            sql.append("AND s.movie_id = ? ");
            args.add(movieId);
        }
        if (cinemaId != null) {
            sql.append("AND s.cinema_id = ? ");
            args.add(cinemaId);
        }
        if (date != null && !date.isBlank()) {
            sql.append("AND DATE(s.starts_at) = ? ");
            args.add(date);
        }
        sql.append("ORDER BY s.starts_at");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    @PostMapping("/admin/tmdb-movies")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> syncTmdbMovie(@Valid @RequestBody TmdbMovieRequest request) {
        List<Long> movieIds = jdbc.queryForList(
                "SELECT movie_id FROM tmdb_movie_mappings WHERE tmdb_id = ? FOR UPDATE",
                Long.class, request.tmdbId());
        String title = request.title().trim();
        String originalTitle = request.originalTitle() == null || request.originalTitle().isBlank()
                ? title : request.originalTitle().trim();
        String synopsis = request.synopsis() == null ? "" : request.synopsis().trim();
        String genre = request.genre() == null ? "" : request.genre().trim();
        long movieId;

        if (movieIds.isEmpty()) {
            jdbc.update("INSERT INTO movies "
                            + "(title, original_title, synopsis, genre, runtime_minutes, age_rating, poster_url, status) "
                            + "VALUES (?, ?, ?, ?, 120, 'T13', ?, 'NOW_SHOWING')",
                    title, originalTitle, synopsis, genre, request.posterUrl());
            movieId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            jdbc.update("INSERT INTO tmdb_movie_mappings (tmdb_id, movie_id) VALUES (?, ?)",
                    request.tmdbId(), movieId);
        } else {
            movieId = movieIds.get(0);
            jdbc.update("UPDATE movies SET title = ?, original_title = ?, synopsis = ?, genre = ?, "
                            + "runtime_minutes = 120, age_rating = 'T13', poster_url = ?, status = 'NOW_SHOWING' "
                            + "WHERE id = ?",
                    title, originalTitle, synopsis, genre, request.posterUrl(), movieId);
        }

        return Map.of("id", movieId, "tmdbId", request.tmdbId(), "title", title, "status", "NOW_SHOWING");
    }

    @PostMapping("/admin/showtimes")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> createShowtime(@Valid @RequestBody ShowtimeRequest request) {
        if (jdbc.queryForList(
                "SELECT m.id FROM movies m JOIN tmdb_movie_mappings t ON t.movie_id = m.id "
                        + "WHERE m.id = ? AND m.status = 'NOW_SHOWING'",
                Long.class, request.movieId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Phim chưa được đồng bộ từ danh sách TMDB đang chiếu.");
        }

        List<Long> auditoriumIds = jdbc.queryForList(
                "SELECT a.id FROM auditoriums a JOIN cinemas c ON c.id = a.cinema_id "
                        + "WHERE a.cinema_id = ? AND a.name = ? AND a.status = 'ACTIVE' "
                        + "AND c.status = 'ACTIVE' FOR UPDATE",
                Long.class, request.cinemaId(), request.auditoriumName().trim());
        if (auditoriumIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rạp hoặc phòng chiếu không hoạt động.");
        }

        LocalDateTime endsAt = request.startsAt().plusMinutes(120);
        Timestamp startsAtTimestamp = Timestamp.valueOf(request.startsAt());
        Timestamp endsAtTimestamp = Timestamp.valueOf(endsAt);
        List<Long> conflicts = jdbc.queryForList(
                "SELECT id FROM showtimes WHERE cinema_id = ? AND auditorium_name = ? AND status <> 'CANCELLED' "
                        + "AND starts_at < ? AND ends_at > ? LIMIT 1 FOR UPDATE",
                Long.class, request.cinemaId(), request.auditoriumName().trim(), endsAtTimestamp, startsAtTimestamp);
        if (!conflicts.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, request.auditoriumName().trim() + " đã có phim chiếu trong khung giờ này.");
        }

        jdbc.update("INSERT INTO showtimes "
                        + "(movie_id, cinema_id, auditorium_name, starts_at, ends_at, base_price_vnd, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 'ON_SALE')",
                request.movieId(), request.cinemaId(), request.auditoriumName().trim(),
                startsAtTimestamp, endsAtTimestamp, request.basePriceVnd());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return Map.of(
                "id", id,
                "movieId", request.movieId(),
                "cinemaId", request.cinemaId(),
                "auditoriumName", request.auditoriumName().trim(),
                "startsAt", request.startsAt().toString(),
                "endsAt", endsAt.toString(),
                "basePriceVnd", request.basePriceVnd(),
                "status", "ON_SALE");
    }

    @PostMapping("/admin/movies")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> createMovie(@Valid @RequestBody MovieRequest request) {
        if (request.runtimeMinutes() != 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời lượng phim được cố định là 120 phút.");
        }
        jdbc.update("INSERT INTO movies (title, original_title, synopsis, genre, runtime_minutes, age_rating, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                request.title().trim(), request.originalTitle().trim(), request.synopsis().trim(),
                request.genre().trim(), 120, request.ageRating(), request.status());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return Map.of("id", id, "title", request.title().trim(), "status", request.status());
    }

    @PutMapping("/admin/movies/{movieId}/status")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> updateMovieStatus(@PathVariable long movieId, @RequestParam String status) {
        if (!List.of("NOW_SHOWING", "COMING_SOON", "ARCHIVED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Trạng thái phim không hợp lệ.");
        }
        int changed = jdbc.update("UPDATE movies SET status = ? WHERE id = ?", status, movieId);
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy phim.");
        }
        return Map.of("id", movieId, "status", status);
    }

    public record MovieRequest(
            @NotBlank String title,
            @NotBlank String originalTitle,
            @NotBlank String synopsis,
            @NotBlank String genre,
            @NotNull @Min(1) @Max(400) Integer runtimeMinutes,
            @NotBlank String ageRating,
            @NotBlank String status) {}

    public record TmdbMovieRequest(
            @Positive long tmdbId,
            @NotBlank @Size(max = 180) String title,
            @Size(max = 180) String originalTitle,
            String synopsis,
            @Size(max = 80) String genre,
            @Size(max = 500) String posterUrl) {}

    public record ShowtimeRequest(
            @Positive long movieId,
            @Positive long cinemaId,
            @NotBlank @Size(max = 80) String auditoriumName,
            @NotNull LocalDateTime startsAt,
            @Positive long basePriceVnd) {}
}
