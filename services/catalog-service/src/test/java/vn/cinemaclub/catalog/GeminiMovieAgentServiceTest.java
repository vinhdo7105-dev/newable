package vn.cinemaclub.catalog;

import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiMovieAgentServiceTest {
    @Test
    void doesNotTreatGreetingAsMovieSearch() {
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("chào bạn"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("chao"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Còn diễn viên thì sao?"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("có diễn viên nào"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("trong phim đó có diễn viên nào?"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Ai là đạo diễn của phim đó?"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Đạo diễn của phim này là ai?"));
    }

    @Test
    void stillExtractsExplicitMovieTitlesFromCastQuestions() {
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Có diễn viên nào trong phim Mai?"));
    }

    @Test
    void recognizesActorFilmographyQuestionsAndExplicitNames() {
        assertTrue(GeminiMovieAgentService.isFilmographyQuestion("Phim của diễn viên này"));
        assertTrue(GeminiMovieAgentService.isFilmographyQuestion("Phim nào của diễn viên này?"));
        assertTrue(GeminiMovieAgentService.isFilmographyQuestion("Phương Anh Đào đóng phim nào?"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Phim của diễn viên này"));
        assertEquals("Phương Anh Đào",
                GeminiMovieAgentService.extractActorSearchTerm("Phim của diễn viên Phương Anh Đào"));
        assertEquals("", GeminiMovieAgentService.extractActorSearchTerm("Phim nào của diễn viên này?"));
        assertEquals("Phương Anh Đào",
                GeminiMovieAgentService.extractActorSearchTerm("Phương Anh Đào đóng phim nào?"));
        assertEquals("", GeminiMovieAgentService.extractActorSearchTerm("phim của diễn viên này"));
    }

    @Test
    void recognizesDirectorFilmographyAndUsesNamedDirectorSearch() {
        String decomposedQuestion = Normalizer.normalize(
                "Phim của đạo diễn Denis Villeneuve", Normalizer.Form.NFD);
        assertTrue(GeminiMovieAgentService.isFilmographyQuestion(decomposedQuestion));
        assertTrue(GeminiMovieAgentService.isDirectorFilmographyQuestion(decomposedQuestion));
        assertTrue(GeminiMovieAgentService.isDirectorFilmographyQuestion(
                Normalizer.normalize("Đạo diễn Denis Villeneuve", Normalizer.Form.NFD)));
        assertEquals("Denis Villeneuve",
                GeminiMovieAgentService.extractActorSearchTerm(decomposedQuestion));
        assertTrue(GeminiMovieAgentService.isDirectorFilmographyQuestion("đạo diễn trấn thành"));
        assertTrue(GeminiMovieAgentService.isFilmographyQuestion("đạo diễn trấn thành"));
        assertEquals("trấn thành",
                GeminiMovieAgentService.extractActorSearchTerm("đạo diễn trấn thành"));
        assertTrue(GeminiMovieAgentService.asksAboutDirector("Đạo diễn phim này là ai?"));
        assertTrue(GeminiMovieAgentService.asksAboutDirector("Ai là đạo diễn của phim đó?"));
        assertTrue(GeminiMovieAgentService.isDirectorFilmographyQuestion(
                "Đạo diễn này có những phim nào?"));
        assertTrue(!GeminiMovieAgentService.isDirectorFilmographyQuestion("đạo diễn phim này"));
        assertTrue(GeminiMovieAgentService.isDirectorFilmographyQuestion(
                "Dạo diễn này có những pphim nào?"));
        assertTrue(GeminiMovieAgentService.isFilmographyQuestion(
                "Đạo diễn này có những phim nào?"));
        assertEquals("Christopher Nolan",
                GeminiMovieAgentService.extractActorSearchTerm("Phim nào của đạo diễn Christopher Nolan?"));
        assertEquals("Christopher Nolan",
                GeminiMovieAgentService.extractActorSearchTerm(
                        "Đạo diễn Christopher Nolan có những phim nào?"));
        assertEquals("", GeminiMovieAgentService.extractActorSearchTerm(
                "Đạo diễn này có những phim nào?"));
        assertTrue(GeminiMovieAgentService.isDirectorFilmographyQuestion(
                "Thế có phim nào do Trấn Thành làm đạo diễn?"));
        assertEquals("Trấn Thành",
                GeminiMovieAgentService.extractActorSearchTerm(
                        "Thế có phim nào do Trấn Thành làm đạo diễn?"));
    }

    @Test
    void formatsDirectorFilmographyFromTmdbCreditsInsteadOfRelyingOnModelInference() {
        var credits = new TmdbMovieService.TmdbPersonCredits(List.of(
                new TmdbMovieService.TmdbMovieCredit(1, "Dune", "2021-09-03", "đạo diễn"),
                new TmdbMovieService.TmdbMovieCredit(2, "Prisoners", "2013-08-30", "đạo diễn"),
                new TmdbMovieService.TmdbMovieCredit(3, "Enemy", "2013-09-20", "Diễn viên")));

        assertEquals(
                "Các phim mình tìm thấy trên TMDB do Denis Villeneuve đạo diễn:\n"
                        + "- Dune (2021)\n"
                        + "- Prisoners (2013)",
                GeminiMovieAgentService.formatFilmographyAnswer("Denis Villeneuve", credits, true));
    }

    @Test
    void recognizesActorBiographyQuestionsAndNames() {
        assertTrue(GeminiMovieAgentService.isPersonInfoQuestion("Thông tin về diễn viên Phương Anh Đào"));
        assertTrue(GeminiMovieAgentService.isPersonInfoQuestion("Phương Anh Đào là ai?"));
        assertTrue(GeminiMovieAgentService.isPersonInfoQuestion("Diễn viên này sinh năm bao nhiêu?"));
        assertEquals("Phương Anh Đào",
                GeminiMovieAgentService.extractActorSearchTerm("Thông tin về diễn viên Phương Anh Đào"));
        assertEquals("Phương Anh Đào",
                GeminiMovieAgentService.extractActorSearchTerm("Phương Anh Đào là ai?"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Thông tin về diễn viên Phương Anh Đào"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Thông tin về phim Mai"));
    }

    @Test
    void extractsMovieTitleFromNaturalQuestions() {
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Phim Mai kể về chuyện gì?"));
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Mai đã chiếu từ lâu rồi"));
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Mai đã chiếu từ lâu rồi, nội dung phim là gì?"));
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Mai phát hành năm nào?"));
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Phim Mai ra mắt năm nào?"));
        assertEquals("Mai", GeminiMovieAgentService.extractMovieSearchTerm("Phim Mai thuộc thể loại gì?"));
        assertTrue(GeminiMovieAgentService.isGeneralCinemaQuestion("Phim noir là gì?"));
        assertEquals("", GeminiMovieAgentService.extractMovieSearchTerm("Phim noir là gì?"));
    }
}
