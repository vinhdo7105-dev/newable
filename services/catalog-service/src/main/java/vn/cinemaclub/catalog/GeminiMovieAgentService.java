package vn.cinemaclub.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class GeminiMovieAgentService {
    private static final Logger logger = LoggerFactory.getLogger(GeminiMovieAgentService.class);
    private static final String PRIMARY_MODEL = "gemini-3.8-flash";
    private static final String FALLBACK_MODEL = "gemini-3.5-flash-lite";
    private static final java.util.regex.Pattern GREETING = java.util.regex.Pattern.compile(
            "(?iu)^(?:xin\\s+ch[aà]o|ch[aà]o(?:\\s+b[aạ]n)?|hi|hello|hey|c[aả]m\\s+[ơo]n|thanks?|thank\\s+you|b[aạ]n\\s+kho[eỏ]e\\s+kh[oô]ng)[!.?\\s]*$");

    private final TmdbMovieService tmdbMovieService;
    private final RestClient geminiClient;
    private final String apiKey;

    public GeminiMovieAgentService(
            TmdbMovieService tmdbMovieService,
            @Value("${gemini.api-key:}") String apiKey) {
        this.tmdbMovieService = tmdbMovieService;
        this.apiKey = apiKey;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(18));
        this.geminiClient = RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .requestFactory(requestFactory)
                .build();
    }

    public AgentAnswer answer(
            String message,
            List<ConversationMessage> history,
            Integer contextMovieId,
            Integer contextPersonId,
            String contextPersonName) {
        if (apiKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Gemini API chưa được cấu hình. Thêm GEMINI_API_KEY vào file .env.");
        }
        if (message == null || message.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Câu hỏi không được để trống.");
        }

        boolean filmographyQuestion = isFilmographyQuestion(message);
        boolean directorFilmographyQuestion = isDirectorFilmographyQuestion(message);
        boolean personInfoQuestion = isPersonInfoQuestion(message);
        String personSearchTerm = extractActorSearchTerm(message);
        String searchTerm = filmographyQuestion || personInfoQuestion ? "" : extractMovieSearchTerm(message);
        TmdbMovieService.TmdbMovieDetails movie = null;
        if (!searchTerm.isBlank()) {
            TmdbMovieService.TmdbMoviePage searchPage = tmdbMovieService.search(searchTerm, 1);
            if (!searchPage.results().isEmpty()) {
                movie = tmdbMovieService.details(searchPage.results().get(0).id());
            }
        } else if (contextMovieId != null && !GREETING.matcher(message.trim()).matches()) {
            movie = tmdbMovieService.details(contextMovieId);
        }

        TmdbMovieService.TmdbPerson person = null;
        TmdbMovieService.TmdbPersonCredits personCredits = null;
        TmdbMovieService.TmdbPersonProfile personProfile = null;
        if (filmographyQuestion || personInfoQuestion) {
            if (!personSearchTerm.isBlank()) {
                person = tmdbMovieService.searchPerson(personSearchTerm);
            } else if (directorFilmographyQuestion && movie != null && !movie.directorPeople().isEmpty()) {
                person = movie.directorPeople().get(0);
            } else if (directorFilmographyQuestion && movie != null) {
                person = null;
            } else if (contextPersonId != null) {
                String name = contextPersonName == null || contextPersonName.isBlank()
                        ? "diễn viên đang được nhắc đến"
                        : contextPersonName;
                person = new TmdbMovieService.TmdbPerson(contextPersonId, name, "Acting");
            } else if (movie != null && !movie.cast().isEmpty()) {
                TmdbMovieService.TmdbCastMember leadActor = movie.cast().get(0);
                person = new TmdbMovieService.TmdbPerson(leadActor.id(), leadActor.name(), "Acting");
            }
            if (person != null && filmographyQuestion) {
                personCredits = tmdbMovieService.personMovieCredits(person.id());
            }
            if (person != null && personInfoQuestion) {
                personProfile = tmdbMovieService.personDetails(person.id());
            }
        } else if (asksAboutCast(message) && movie != null && !movie.cast().isEmpty()) {
            TmdbMovieService.TmdbCastMember leadActor = movie.cast().get(0);
            person = new TmdbMovieService.TmdbPerson(leadActor.id(), leadActor.name(), "Acting");
        } else if (asksAboutDirector(message) && movie != null && !movie.directorPeople().isEmpty()) {
            person = movie.directorPeople().get(0);
        }

        if (filmographyQuestion && person != null && personCredits != null
                && !personCredits.movies().isEmpty()) {
            String answer = formatFilmographyAnswer(person.name(), personCredits, directorFilmographyQuestion);
            if (!answer.isBlank()) {
                return new AgentAnswer(
                        answer,
                        movie == null ? null : movie.id(),
                        movie == null ? null : movie.title(),
                        "TMDB",
                        person.id(),
                        person.name());
            }
        }

        List<String> contextSections = new ArrayList<>();
        if (movie != null) {
            contextSections.add("""
                        Phim TMDB:
                        - ID: %d
                        - Tên: %s
                        - Tên gốc: %s
                        - Ngày phát hành: %s
                        - Nội dung: %s
                        - Thời lượng: %s phút
                        - Điểm TMDB: %s
                        - Thể loại: %s
                        - Đạo diễn: %s
                        - Diễn viên chính: %s
                        """.formatted(
                    movie.id(),
                    movie.title(),
                    movie.originalTitle(),
                    movie.releaseDate(),
                    movie.overview(),
                    movie.runtime() == null ? "chưa có dữ liệu" : movie.runtime(),
                    movie.tmdbRating() == null ? "chưa có dữ liệu" : movie.tmdbRating(),
                    String.join(", ", movie.genres()),
                    String.join(", ", movie.directors()),
                    movie.cast().stream().map(member ->
                            member.name() + (member.character().isBlank() ? "" : " vai " + member.character()))
                            .reduce((left, right) -> left + ", " + right).orElse("chưa có dữ liệu")));
        }
        if (person != null) {
            String filmography = personCredits == null || personCredits.movies().isEmpty()
                    ? "TMDB chưa có dữ liệu phim đã tham gia."
                    : personCredits.movies().stream()
                            .map(credit -> credit.title()
                                    + (credit.releaseDate().length() >= 4
                                            ? " (" + credit.releaseDate().substring(0, 4) + ")"
                                            : "")
                                    + (credit.role().isBlank() ? "" : " - " + credit.role()))
                            .reduce((left, right) -> left + "\n- " + right)
                            .orElse("TMDB chưa có dữ liệu phim đã tham gia.");
            StringBuilder personContext = new StringBuilder("""
                    Người làm phim TMDB:
                    - ID: %d
                    - Tên: %s
                    - Lĩnh vực hoạt động: %s
                    - Phim đã tham gia: %s
                    """.formatted(person.id(), person.name(), person.knownForDepartment(), filmography));
            if (personProfile != null) {
                personContext.append("""
                        - Ngày sinh: %s
                        - Nơi sinh: %s
                        - Ngày mất: %s
                        - Tiểu sử: %s
                        """.formatted(
                        personProfile.birthday().isBlank() ? "chưa có dữ liệu" : personProfile.birthday(),
                        personProfile.placeOfBirth().isBlank() ? "chưa có dữ liệu" : personProfile.placeOfBirth(),
                        personProfile.deathday().isBlank() ? "không có dữ liệu" : personProfile.deathday(),
                        truncate(personProfile.biography(), 1800)));
            }
            contextSections.add(personContext.toString());
        }
        String context = contextSections.isEmpty()
                ? "Không có dữ liệu phim hoặc diễn viên cụ thể cho câu hỏi này."
                : String.join("\n", contextSections);

        String instructions = """
                Bạn là trợ lý điện ảnh của Cinema Club.
                Chỉ trả lời bằng tiếng Việt, ngắn gọn, thân thiện.
                Dùng lịch sử trò chuyện để hiểu các câu hỏi nối tiếp như “còn diễn viên thì sao?” hoặc “phim đó dài bao lâu?”.
                Lịch sử giúp hiểu ngữ cảnh và đại từ, nhưng không dùng để khẳng định dữ kiện cụ thể nếu lượt hiện tại không có dữ liệu xác minh.
                Nếu phim trong dữ liệu TMDB phù hợp với câu hỏi tiếp nối, hãy trả lời dựa trên dữ liệu đó.
                Với câu hỏi khái quát về điện ảnh như thể loại, cách làm phim, thuật ngữ hoặc kiến thức chung, hãy trả lời bằng kiến thức nền của bạn; không nói đó là dữ liệu TMDB.
                Với câu hỏi thực tế về một phim hoặc người cụ thể, chỉ khẳng định thông tin có trong dữ liệu TMDB của lượt hiện tại.
                Với câu hỏi phim đã tham gia của một diễn viên, hãy dùng danh sách TMDB của diễn viên đó.
                Với câu hỏi phim do đạo diễn thực hiện, hãy dùng các mục crew có vai trò đạo diễn trong danh sách TMDB.
                Nếu đã có danh sách phim của một người và khách hỏi phim nào họ từng tham gia/thực hiện, hãy liệt kê danh sách đó thay vì hỏi chọn một phim.
                Với câu hỏi tiểu sử hoặc thông tin cá nhân, hãy dùng hồ sơ TMDB nếu có.
                Nếu không xác định được người đang được nhắc đến, hãy hỏi lại tên người đó.
                Không bịa dữ kiện về phim/người cụ thể. Nếu TMDB không có câu trả lời, hãy nói rõ dữ liệu chưa cung cấp.
                Nếu khách chào hỏi hoặc cảm ơn, hãy đáp lại tự nhiên; không tự gắn câu chào với một bộ phim.
                Nếu khách hỏi dữ kiện về phim nhưng chưa nêu rõ phim nào và không có ngữ cảnh phù hợp, hãy hỏi lại tên phim.
                Không tự nhận là người dùng vừa xem hoặc đã xem phim.
                """;
        String currentUserMessage = """
                Dữ liệu TMDB cho lượt hiện tại:
                %s

                Câu hỏi khách hàng:
                %s
                """.formatted(context, message);

        String model = PRIMARY_MODEL;
        JsonNode response;
        try {
            response = generateContent(model, instructions, currentUserMessage, history);
        } catch (RestClientResponseException exception) {
            if (!isTemporaryFailure(exception.getStatusCode())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Gemini từ chối yêu cầu (HTTP " + exception.getStatusCode().value() + ").",
                        exception);
            }
            logger.warn("{} unavailable (HTTP {}); trying {}", model,
                    exception.getStatusCode().value(), FALLBACK_MODEL);
            model = FALLBACK_MODEL;
            response = generateFallback(instructions, currentUserMessage, history);
        } catch (ResourceAccessException exception) {
            logger.warn("{} request timed out; trying {}", model, FALLBACK_MODEL);
            model = FALLBACK_MODEL;
            response = generateFallback(instructions, currentUserMessage, history);
        }

        JsonNode text = response == null
                ? null
                : response.path("candidates").path(0).path("content").path("parts").path(0).path("text");
        if (text == null || !text.isTextual() || text.asText().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gemini không trả lời.");
        }
        return new AgentAnswer(text.asText().trim(),
                movie == null ? null : movie.id(),
                movie == null ? null : movie.title(),
                model,
                person == null ? null : person.id(),
                person == null ? null : person.name());
    }

    private JsonNode generateContent(
            String model,
            String instructions,
            String currentUserMessage,
            List<ConversationMessage> history) {
        List<Map<String, Object>> contents = new ArrayList<>();
        if (history != null) {
            boolean hasUserMessage = false;
            for (ConversationMessage turn : history) {
                if (turn.role().equals("user")) {
                    hasUserMessage = true;
                } else if (!hasUserMessage) {
                    continue;
                }
                contents.add(Map.of(
                        "role", turn.role().equals("assistant") ? "model" : "user",
                        "parts", List.of(Map.of("text", turn.text()))));
            }
        }
        contents.add(Map.of(
                "role", "user",
                "parts", List.of(Map.of("text", currentUserMessage))));
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", instructions))),
                "contents", contents);
        return geminiClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/models/" + model + ":generateContent")
                        .queryParam("key", apiKey)
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
    }

    private JsonNode generateFallback(
            String instructions,
            String currentUserMessage,
            List<ConversationMessage> history) {
        try {
            return generateContent(FALLBACK_MODEL, instructions, currentUserMessage, history);
        } catch (RestClientResponseException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Gemini 3.8 đang quá tải và model dự phòng cũng không khả dụng (HTTP "
                            + exception.getStatusCode().value() + ").",
                    exception);
        } catch (ResourceAccessException exception) {
            throw new ResponseStatusException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "Các model Gemini đang phản hồi quá chậm. Vui lòng thử lại sau.",
                    exception);
        }
    }

    private boolean isTemporaryFailure(HttpStatusCode status) {
        return status.value() == HttpStatus.TOO_MANY_REQUESTS.value()
                || status.value() == HttpStatus.SERVICE_UNAVAILABLE.value()
                || status.is5xxServerError();
    }

    static String extractMovieSearchTerm(String message) {
        String text = message.trim();
        if (GREETING.matcher(text).matches()
                || isFilmographyQuestion(text)
                || isPersonInfoQuestion(text)
                || isGeneralCinemaQuestion(text)) {
            return "";
        }
        java.util.regex.Matcher vietnamese = java.util.regex.Pattern
                .compile("(?iu)\\b(?:phim|film)\\s+(?!là(?:\\s|$)|này(?:\\s|$)|đó(?:\\s|$)|gì(?:\\s|$)|nào(?:\\s|$)|đang(?:\\s|$))([\\p{L}\\p{N}][^,.?!]{0,60}?)(?:\\s+(?:kể|là|có|được|nói|về|đã|từ|chiếu|phát\\s+hành|khởi\\s+chiếu|ra\\s+rạp|ra\\s+mắt|năm\\s+nào|nội\\s+dung|ai|diễn|đóng|đạo\\s+diễn|thuộc|thể\\s+loại|thời\\s+lượng|rating|điểm|thì)|[,.?!]|$)")
                .matcher(text);
        if (vietnamese.find()) {
            String title = vietnamese.group(1).trim();
            if (!title.matches("(?iu)^(?:là|này|đó|gì|nào|đang)(?:\\s|$).*")) {
                return title;
            }
        }
        if (isContextualFollowUp(text)) {
            return "";
        }
        java.util.regex.Matcher titleFirst = java.util.regex.Pattern
                .compile("(?iu)^([\\p{L}\\p{N}][\\p{L}\\p{N} :'’-]{0,60}?)(?:\\s+(?:đã(?:\\s+chiếu)?|từng\\s+chiếu|chiếu(?:\\s+từ\\s+lâu)?|được(?:\\s+phát\\s+hành)?|phát\\s+hành|khởi\\s+chiếu|năm\\s+nào|ra\\s+năm\\s+nào|ra\\s+rạp|ra\\s+mắt|kể|nội\\s+dung|diễn\\s+viên|đạo\\s+diễn|thể\\s+loại|thời\\s+lượng|đóng\\s+ai|có\\s+hay|là\\s+gì)|[,.?!]|$)")
                .matcher(text);
        if (titleFirst.find()) {
            return titleFirst.group(1).trim().replaceFirst("(?iu)^(?:phim|film)\\s+", "");
        }
        String[] markers = {" về ", " của ", " kể ", " chiếu ", " diễn viên ", " đạo diễn ", " nội dung "};
        String lower = text.toLowerCase();
        int end = text.length();
        for (String marker : markers) {
            int index = lower.indexOf(marker);
            if (index >= 0) {
                end = Math.min(end, index);
            }
        }
        String candidate = text.substring(0, end).replaceAll("(?iu)^.*\\b(?:phim|film)\\s+", "").trim();
        if (candidate.length() >= 2 && candidate.length() <= 60 && !candidate.matches("(?iu).*(?:\\b(?:cho|mình|tôi|biết|hỏi|muốn|giúp|bạn)\\b).*")) {
            return candidate;
        }
        return text.length() <= 60 && !text.matches("(?iu).*(?:\\b(?:cho|mình|tôi|biết|hỏi|muốn|giúp|bạn)\\b).*")
                ? text
                : "";
    }

    static String extractActorSearchTerm(String message) {
        String normalizedMessage = Normalizer.normalize(message, Normalizer.Form.NFC)
                .replaceAll("\\s+", " ")
                .trim();
        String personName = extractPersonName(
                normalizedMessage,
                "(?iu)\\b(?:do|bởi)\\s+(?:(?:đạo\\s+diễn|chính)\\s+)?"
                        + "([\\p{L}\\p{M}][\\p{L}\\p{M} .'-]{0,60}?)"
                        + "(?=\\s+(?:làm|đạo\\s+diễn|thực\\s+hiện|đảm\\s+nhận)|[,.?!]|$)");
        if (!personName.isBlank()) {
            return personName;
        }

        personName = extractPersonName(
                normalizedMessage,
                "(?iu)(?:phim\\s+(?:nào\\s+)?của\\s+(?:(?:diễn\\s+viên|đạo\\s+diễn|dạo\\s+diễn)\\s+)?|"
                        + "thông\\s+tin\\s+(?:về\\s+)?(?:(?:diễn\\s+viên|đạo\\s+diễn|dạo\\s+diễn)\\s+)?|"
                        + "tiểu\\s+sử\\s+(?:của\\s+)?(?:(?:diễn\\s+viên|đạo\\s+diễn|dạo\\s+diễn)\\s+)?|"
                        + "(?:diễn\\s+viên|đạo\\s+diễn|dạo\\s+diễn)\\s+)"
                        + "([\\p{L}\\p{M}][\\p{L}\\p{M} .'-]{0,60}?)"
                        + "(?=\\s+(?:này|đó|nào|gì|đóng|tham\\s+gia|là|thì|có|trong|sinh|bao\\s+nhiêu|"
                        + "những|các|phim|đã|làm|thực\\s+hiện|"
                        + "ở\\s+đâu)|[,.?!]|$)");
        if (!personName.isBlank()) {
            return personName;
        }
        return extractPersonName(
                message,
                "(?iu)^([\\p{L}\\p{M}][\\p{L}\\p{M} .'-]{1,60}?)"
                        + "(?=\\s+(?:đóng|tham\\s+gia|diễn\\s+xuất|có\\s+phim|là\\s+ai|sinh\\s+năm|"
                        + "bao\\s+nhiêu\\s+tuổi|quê\\s+ở|đến\\s+từ|đạo\\s+diễn|làm\\s+phim))");
    }

    static boolean isPersonInfoQuestion(String message) {
        String normalized = normalizeText(message);
        boolean asksForInformation = normalized.matches(".*(?:tiểu sử|thông tin|sinh năm|ngày sinh|bao nhiêu tuổi|"
                + "tuổi của|quê quán|nơi sinh|sinh ở đâu|là ai|biography|date of birth|how old|who is).*");
        boolean refersToPerson = normalized.matches(".*(?:diễn viên|đạo diễn|nghệ sĩ|actor|actress|person|"
                + "người này|người đó|anh ấy|cô ấy|him|her).*")
                || normalized.contains("là ai");
        return asksForInformation && refersToPerson;
    }

    static boolean isGeneralCinemaQuestion(String message) {
        String normalized = message.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ").trim();
        return normalized.matches(".*(?:thuật ngữ điện ảnh|nghĩa là gì|thể loại phim là gì|dòng phim là gì|"
                + "cách làm phim|quy trình làm phim|quy trình sản xuất phim|quay phim là gì|dựng phim là gì|"
                + "biên kịch là gì|kịch bản phim là gì|cinematography|screenplay|film noir|phim noir|"
                + "phim độc lập là gì|phim tài liệu là gì).*");
    }

    private static String extractPersonName(String message, String expression) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(expression).matcher(message);
        if (!matcher.find()) {
            return "";
        }
        String candidate = matcher.group(1).trim();
        return candidate.matches("(?iu)(?:này|đó|ai|nào|gì|diễn viên|diễn viên\\s+(?:này|đó)|người\\s+(?:này|đó))")
                ? ""
                : candidate;
    }

    static boolean isFilmographyQuestion(String message) {
        String normalized = normalizeText(message);
        return normalized.contains("phim của")
                || normalized.contains("phim nào của")
                || normalized.contains("phim gì của")
                || normalized.matches(".*phim.{0,40}(?:tham gia|đóng).*")
                || normalized.matches(".*diễn viên.{0,40}(?:có phim|phim nào|phim gì).*")
                || normalized.matches(".*(?:đóng|tham gia|diễn xuất).{0,40}phim.*")
                || normalized.contains("movies by")
                || normalized.contains("movies of")
                || normalized.contains("films by")
                || normalized.contains("films of")
                || normalized.contains("filmography")
                || normalized.matches(".*actor.{0,40}(?:movies|films).*")
                || isDirectorFilmographyQuestion(normalized);
    }

    static boolean isDirectorFilmographyQuestion(String message) {
        String normalized = normalizeText(message)
                .replaceAll("\\bdạo diễn\\b", "đạo diễn")
                .replaceAll("\\bpphim\\b", "phim");
        boolean bareDirectorLookup = normalized.matches(
                "^(?:đạo diễn|director)\\s+(?!phim(?:\\s|$)|này(?:\\s|$)|đó(?:\\s|$)|ấy(?:\\s|$)|"
                        + "là(?:\\s|$)|ai(?:\\s|$)|nào(?:\\s|$)|gì(?:\\s|$)|của(?:\\s|$))"
                        + "[\\p{L}\\p{M}][\\p{L}\\p{M} .'-]{1,60}$");
        return bareDirectorLookup
                || normalized.contains("phim của đạo diễn")
                || normalized.contains("phim của director")
                || normalized.matches(".*phim\\s+do\\s+.{1,60}\\s+làm\\s+đạo\\s+diễn.*")
                || normalized.matches(".*(?:đạo diễn|director).{0,50}(?:phim nào|phim gì|những phim|các phim|tác phẩm).*")
                || normalized.matches(".*(?:phim nào|phim gì|những phim|các phim|tác phẩm).{0,50}(?:của|đạo diễn|director).*");
    }

    private static boolean asksAboutCast(String message) {
        return message.matches("(?iu).*(?:diễn viên|ai đóng|ai diễn|cast|đóng vai).*");
    }

    static boolean asksAboutDirector(String message) {
        String normalized = message.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ").trim();
        return normalized.matches(".*(?:đạo diễn|director).*(?:là ai|là người nào|tên gì).*")
                || normalized.matches(".*(?:ai là|ai làm|ai đạo diễn).*(?:đạo diễn|director|phim).*");
    }

    private static boolean isContextualFollowUp(String message) {
        String normalized = normalizeText(message);
        return normalized.matches("^(?:còn|vậy|thế|nó|diễn viên|đạo diễn|nội dung|thể loại|thời lượng|"
                + "kết thúc|nhân vật|tại sao|ai đóng|ai diễn)(?:\\s|$).*")
                || normalized.matches("^ai là (?:đạo diễn|diễn viên)(?:\\s|$).*")
                || normalized.matches("^có\\s+(?:những\\s+)?(?:diễn viên|đạo diễn)(?:\\s|$).*")
                || normalized.contains("phim này")
                || normalized.contains("phim đó")
                || normalized.contains("phim ấy")
                || normalized.contains("bộ phim này")
                || normalized.contains("bộ phim đó")
                || normalized.contains("bộ phim ấy");
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value == null ? "" : value;
        }
        return value.substring(0, maxLength) + "...";
    }

    private static String normalizeText(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC)
                .toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", " ")
                .trim();
    }

    static String formatFilmographyAnswer(
            String personName,
            TmdbMovieService.TmdbPersonCredits credits,
            boolean directorQuestion) {
        List<TmdbMovieService.TmdbMovieCredit> movies = credits.movies().stream()
                .filter(credit -> directorQuestion
                        ? credit.role().contains("đạo diễn")
                        : !credit.role().contains("đạo diễn"))
                .toList();
        if (movies.isEmpty()) {
            return "";
        }

        String heading = directorQuestion
                ? "Các phim mình tìm thấy trên TMDB do %s đạo diễn:"
                : "Một số phim mình tìm thấy trên TMDB có %s tham gia:";
        return heading.formatted(personName) + "\n"
                + movies.stream()
                        .map(credit -> "- " + credit.title()
                                + (credit.releaseDate().length() >= 4
                                        ? " (" + credit.releaseDate().substring(0, 4) + ")"
                                        : ""))
                        .reduce((left, right) -> left + "\n" + right)
                        .orElse("");
    }

    public record ConversationMessage(
            @NotBlank @Pattern(regexp = "user|assistant") String role,
            @NotBlank @Size(max = 1000) String text) {}

    public record AgentAnswer(
            String answer,
            Integer tmdbId,
            String movieTitle,
            String model,
            Integer personId,
            String personName) {}
}
