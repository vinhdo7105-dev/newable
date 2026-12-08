package vn.cinemaclub.booking;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class BookingSchemaMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;

    public BookingSchemaMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        Integer statusColumnCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'tickets' "
                        + "AND column_name = 'ticket_status'",
                Integer.class);
        if (statusColumnCount == null || statusColumnCount == 0) {
            jdbc.execute("ALTER TABLE tickets ADD COLUMN ticket_status VARCHAR(16) NOT NULL DEFAULT 'VALID'");
        }

        Integer seatIndexCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'tickets' "
                        + "AND column_name = 'screening_seat_id' AND non_unique = 1",
                Integer.class);
        if (seatIndexCount == null || seatIndexCount == 0) {
            jdbc.execute("CREATE INDEX idx_tickets_screening_seat ON tickets (screening_seat_id)");
        }

        List<String> singleColumnUniqueIndexes = jdbc.queryForList(
                "SELECT index_name FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'tickets' "
                        + "AND column_name = 'screening_seat_id' AND non_unique = 0 "
                        + "GROUP BY index_name HAVING COUNT(*) = 1",
                String.class);
        for (String indexName : singleColumnUniqueIndexes) {
            if (!"PRIMARY".equalsIgnoreCase(indexName)) {
                jdbc.execute("ALTER TABLE tickets DROP INDEX `" + indexName.replace("`", "``") + "`");
            }
        }
    }
}
