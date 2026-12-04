package vn.cinemaclub.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TmdbMovieServiceTest {
    private final TmdbMovieService service = new TmdbMovieService("");

    @Test
    void mapsMovieMetadataAndPosterFromSearchResponse() throws Exception {
        var response = new ObjectMapper().readTree("""
                {
                  "results": [{
                    "id": 603,
                    "title": "The Matrix",
                    "original_title": "The Matrix",
                    "release_date": "1999-03-30",
                    "poster_path": "/matrix.jpg",
                    "vote_average": 8.2,
                    "vote_count": 25000,
                    "overview": "A computer hacker learns the true nature of reality.",
                    "genre_ids": [28, 878]
                  }]
                }
                """);

        var movies = service.parseMovies(response);

        assertEquals(1, movies.size());
        assertEquals(603, movies.get(0).id());
        assertEquals("The Matrix", movies.get(0).title());
        assertEquals(1999, movies.get(0).year());
        assertEquals("https://image.tmdb.org/t/p/w500/matrix.jpg", movies.get(0).posterUrl());
        assertEquals(8.2, movies.get(0).tmdbRating());
        assertEquals("A computer hacker learns the true nature of reality.", movies.get(0).overview());
        assertEquals(java.util.List.of(28, 878), movies.get(0).genreIds());
    }

    @Test
    void reportsMissingAccessTokenInsteadOfFallingBack() {
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.search("The Matrix"));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatusCode());
    }

    @Test
    void fillsRegularPagesAndLeavesOnlyTheRemainderForTheLastPage() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode firstUpstreamPage = createPage(mapper, 31, 1, 20);
        ObjectNode secondUpstreamPage = createPage(mapper, 31, 21, 31);

        var fourthPage = service.toPage(java.util.List.of(firstUpstreamPage, secondUpstreamPage), 1, 4);
        var lastPage = service.toPage(secondUpstreamPage, 6);

        assertEquals(6, fourthPage.totalPages());
        assertEquals(31, fourthPage.totalResults());
        assertEquals(6, fourthPage.results().size());
        assertEquals(19, fourthPage.results().get(0).id());
        assertEquals(24, fourthPage.results().get(5).id());
        assertEquals(1, lastPage.results().size());
        assertEquals(31, lastPage.results().get(0).id());
    }

    private ObjectNode createPage(ObjectMapper mapper, int totalResults, int firstId, int lastId) {
        ObjectNode response = mapper.createObjectNode();
        response.put("total_results", totalResults);
        ArrayNode results = response.putArray("results");
        for (int id = firstId; id <= lastId; id++) {
            ObjectNode movie = results.addObject();
            movie.put("id", id);
            movie.put("title", "Movie " + id);
            movie.putArray("genre_ids");
        }
        return response;
    }
}
