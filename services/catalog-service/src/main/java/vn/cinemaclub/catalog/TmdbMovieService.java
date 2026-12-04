package vn.cinemaclub.catalog;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TmdbMovieService {
    private static final Logger logger = LoggerFactory.getLogger(TmdbMovieService.class);
    private static final int RESULT_LIMIT = 20;
    private static final int PAGE_SIZE = 6;
    private static final int MAX_TMDB_PAGE = 500;
    private static final int MAX_APP_PAGE = (MAX_TMDB_PAGE * RESULT_LIMIT + PAGE_SIZE - 1) / PAGE_SIZE;
    private static final String IMAGE_BASE_URL = "https://image.tmdb.org/t/p/w500";

    private final RestClient restClient;
    private final String accessToken;

    public TmdbMovieService(@Value("${tmdb.access-token:}") String accessToken) {
        this.accessToken = accessToken;
        this.restClient = RestClient.builder()
                .baseUrl("https://api.themoviedb.org/3")
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    public List<TmdbMovie> search(String searchTerm) {
        return fetchMovies("/search/movie", searchTerm, 1);
    }

    public TmdbMoviePage search(String searchTerm, int page) {
        validatePage(page);
        return fetchPage("/search/movie", searchTerm, page);
    }

    public TmdbMoviePage nowPlaying(int page) {
        validatePage(page);
        return fetchPage("/movie/now_playing", null, page);
    }

    private void validatePage(int page) {
        if (page < 1 || page > MAX_APP_PAGE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Số trang phải nằm trong khoảng 1 đến " + MAX_APP_PAGE + ".");
        }
    }

    private TmdbMoviePage fetchPage(String path, String searchTerm, int page) {
        JsonNode firstResponse = fetchResponse(path, searchTerm, 1);
        int totalResults = firstResponse.path("total_results").asInt();
        PageWindow window = pageWindow(totalResults, page);
        if (page > window.totalPages()) {
            return new TmdbMoviePage(page, window.totalPages(), totalResults, List.of());
        }

        int firstUpstreamPage = (window.startIndex() / RESULT_LIMIT) + 1;
        int lastUpstreamPage = ((window.endIndex() - 1) / RESULT_LIMIT) + 1;
        List<JsonNode> responses = new ArrayList<>();
        for (int upstreamPage = firstUpstreamPage; upstreamPage <= lastUpstreamPage; upstreamPage++) {
            responses.add(upstreamPage == 1
                    ? firstResponse
                    : fetchResponse(path, searchTerm, upstreamPage));
        }
        return toPage(responses, firstUpstreamPage, page);
    }

    TmdbMoviePage toPage(JsonNode response, int page) {
        int totalResults = response.path("total_results").asInt(response.path("results").size());
        int upstreamPage = pageWindow(totalResults, page).startIndex() / RESULT_LIMIT + 1;
        return toPage(List.of(response), upstreamPage, page);
    }

    TmdbMoviePage toPage(List<JsonNode> responses, int firstUpstreamPage, int page) {
        int totalResults = responses.get(0).path("total_results").asInt();
        PageWindow window = pageWindow(totalResults, page);
        if (page > window.totalPages()) {
            return new TmdbMoviePage(page, window.totalPages(), totalResults, List.of());
        }

        List<TmdbMovie> movies = new ArrayList<>();
        for (int index = 0; index < responses.size(); index++) {
            int upstreamPage = firstUpstreamPage + index;
            int upstreamStartIndex = (upstreamPage - 1) * RESULT_LIMIT;
            int fromIndex = Math.max(0, window.startIndex() - upstreamStartIndex);
            int toIndex = Math.min(RESULT_LIMIT, window.endIndex() - upstreamStartIndex);
            if (fromIndex < toIndex) {
                movies.addAll(parseMovies(responses.get(index), fromIndex, toIndex));
            }
        }
        return new TmdbMoviePage(page, window.totalPages(), totalResults, movies);
    }

    private PageWindow pageWindow(int totalResults, int page) {
        int totalPages = totalResults <= 0
                ? 0
                : Math.min((totalResults + PAGE_SIZE - 1) / PAGE_SIZE, MAX_APP_PAGE);
        int startIndex = (page - 1) * PAGE_SIZE;
        int endIndex = Math.min(startIndex + PAGE_SIZE, totalResults);
        return new PageWindow(totalPages, startIndex, endIndex);
    }

    private List<TmdbMovie> fetchMovies(String path, String searchTerm, int upstreamPage) {
        JsonNode response = fetchResponse(path, searchTerm, upstreamPage);
        return parseMovies(response);
    }

    private JsonNode fetchResponse(String path, String searchTerm, int upstreamPage) {
        if (accessToken.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "TMDB API chưa được cấu hình. Hãy thiết lập biến TMDB_ACCESS_TOKEN trong .env.");
        }

        JsonNode response;
        try {
            response = restClient.get()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path(path).queryParam("language", "vi-VN");
                        if (searchTerm != null) {
                            builder.queryParam("query", searchTerm).queryParam("include_adult", false);
                        } else {
                            builder.queryParam("region", "VN");
                        }
                        return builder.queryParam("page", upstreamPage).build();
                    })
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException exception) {
            logger.warn("TMDB search failed with HTTP status {}", exception.getStatusCode());
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "TMDB từ chối yêu cầu. Kiểm tra API token và giới hạn truy cập.",
                    exception);
        } catch (RestClientException exception) {
            logger.warn("Unable to reach TMDB API", exception);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Không thể kết nối TMDB API.", exception);
        }

        if (response == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "TMDB trả về dữ liệu rỗng.");
        }
        return response;
    }

    List<TmdbMovie> parseMovies(JsonNode response) {
        JsonNode results = response.path("results");
        if (!results.isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "TMDB trả về cấu trúc dữ liệu không hợp lệ.");
        }

        return parseMovies(response, 0, Math.min(RESULT_LIMIT, results.size()));
    }

    private List<TmdbMovie> parseMovies(JsonNode response, int fromIndex, int toIndex) {
        JsonNode results = response.path("results");
        if (!results.isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "TMDB trả về cấu trúc dữ liệu không hợp lệ.");
        }

        List<TmdbMovie> movies = new ArrayList<>();
        for (int index = fromIndex; index < Math.min(toIndex, results.size()); index++) {
            JsonNode movie = results.get(index);
            JsonNode id = movie.path("id");
            String title = text(movie, "title");
            if (!id.canConvertToInt() || title.isBlank()) {
                continue;
            }

            String posterPath = text(movie, "poster_path");
            String releaseDate = text(movie, "release_date");
            JsonNode rating = movie.path("vote_average");
            JsonNode votes = movie.path("vote_count");
            movies.add(new TmdbMovie(
                    id.intValue(),
                    title,
                    text(movie, "original_title"),
                    releaseDate.length() >= 4 ? parseYear(releaseDate) : null,
                    posterPath.isBlank() ? "" : IMAGE_BASE_URL + posterPath,
                    rating.isNumber() ? rating.doubleValue() : null,
                    votes.isNumber() ? votes.intValue() : null,
                    text(movie, "overview"),
                    integerList(movie.path("genre_ids"))));
        }
        return movies;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : "";
    }

    private static Integer parseYear(String releaseDate) {
        try {
            return Integer.valueOf(releaseDate.substring(0, 4));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static List<Integer> integerList(JsonNode values) {
        List<Integer> result = new ArrayList<>();
        if (values.isArray()) {
            for (JsonNode value : values) {
                if (value.canConvertToInt()) {
                    result.add(value.intValue());
                }
            }
        }
        return result;
    }

    public record TmdbMovie(
            int id,
            String title,
            String originalTitle,
            Integer year,
            String posterUrl,
            Double tmdbRating,
            Integer voteCount,
            String overview,
            List<Integer> genreIds) {}

    public record TmdbMoviePage(int page, int totalPages, int totalResults, List<TmdbMovie> results) {}

    private record PageWindow(int totalPages, int startIndex, int endIndex) {}
}
