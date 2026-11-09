package com.dts.content_builder.simulation;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;

/** Guarded, schema-only V18 operator. Supports both documented historical DB lineages.
 * No baseline/repair/clean/out-of-order, no replay of V2-V5 on BASELINE1 databases.
 */
public final class SimulationAdminV18SchemaCli {
    private static final Pattern SCRIPT = Pattern.compile("V([0-9]+)__.+\\.sql");
    private SimulationAdminV18SchemaCli() {}

    record History(int version, String type, boolean success) {}
    record Plan(boolean baselineOne, int current, List<Integer> sourceVersions) {}

    /** Fail closed if any applied migration is missing, unsuccessful, duplicated or unexpected. */
    static Plan plan(List<History> rows) {
        if (rows == null || rows.isEmpty()) throw new IllegalStateException("Missing Flyway schema history");
        boolean baseline = rows.getFirst().version() == 1;
        int first = baseline ? 6 : 2;
        int current = rows.getLast().version();
        if (current != 17 && current != 18)
            throw new IllegalStateException("Expected Content Builder V17/V18, got " + current);
        int index = 0;
        if (baseline) {
            History row = rows.getFirst();
            if (!row.success() || !"BASELINE".equals(row.type()))
                throw new IllegalStateException("Invalid historical BASELINE1");
            index++;
        }
        if (rows.size() != index + current - first + 1)
            throw new IllegalStateException("Incomplete or unexpected Flyway history");
        for (int v = first; v <= current; v++) {
            History row = rows.get(index++);
            if (row.version() != v || !row.success() || !"SQL".equals(row.type()))
                throw new IllegalStateException("Unexpected or unsuccessful Flyway version " + v);
        }
        return new Plan(baseline, current,
            IntStream.rangeClosed(first, 18).boxed().toList());
    }

    private static List<History> readHistory(String url, String user, String pass) throws SQLException {
        List<History> history = new ArrayList<>();
        try (var conn = DriverManager.getConnection(url, user, pass)) {
            conn.setReadOnly(true);
            try (var statement = conn.createStatement();
                 var rs = statement.executeQuery(
                     "SELECT version, type, success FROM public.flyway_schema_history ORDER BY installed_rank")) {
                while (rs.next()) {
                    String version = rs.getString(1);
                    if (version == null || !version.matches("[0-9]{1,2}"))
                        throw new IllegalStateException("Unexpected unversioned Flyway history row");
                    history.add(new History(Integer.parseInt(version), rs.getString(2), rs.getBoolean(3)));
                }
            }
        }
        return history;
    }

    private static Path scope(Plan plan) throws IOException, URISyntaxException {
        var url = SimulationAdminV18SchemaCli.class.getClassLoader().getResource("db/migration");
        if (url == null || !"file".equals(url.getProtocol()))
            throw new IllegalStateException("Reviewed migration resources must be available as local files");
        Path original = Path.of(url.toURI());
        Map<Integer, Path> scripts = new TreeMap<>();
        try (Stream<Path> files = Files.list(original)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                var match = SCRIPT.matcher(file.getFileName().toString());
                if (!match.matches()) continue;
                int version = Integer.parseInt(match.group(1));
                if (version > 18) throw new IllegalStateException("Unexpected future migration V" + version);
                if (plan.sourceVersions().contains(version)
                    && scripts.putIfAbsent(version, file) != null)
                    throw new IllegalStateException("Duplicate migration V" + version);
            }
        }
        if (!scripts.keySet().equals(Set.copyOf(plan.sourceVersions())))
            throw new IllegalStateException("Migration sources missing or duplicated: " + scripts.keySet());
        Path folder = Files.createTempDirectory("dts-reviewed-v18-");
        try {
            for (Path file : scripts.values())
                Files.copy(file, folder.resolve(file.getFileName().toString()));
            return folder;
        } catch (IOException | RuntimeException failure) {
            deleteScope(folder);
            throw failure;
        }
    }

    private static void deleteScope(Path folder) throws IOException {
        try (var paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void assertOnlyV18Pending(Flyway flyway, int current) {
        MigrationInfo[] pending = flyway.info().pending();
        if (pending.length != (current == 17 ? 1 : 0))
            throw new IllegalStateException("Unexpected pending migration count: " + pending.length);
        if (current == 17 && (pending[0].getVersion() == null
            || !"18".equals(pending[0].getVersion().getVersion())))
            throw new IllegalStateException("Only V18 may be pending");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !Set.of("check", "migrate", "verify").contains(args[0]))
            throw new IllegalArgumentException("Expected check, migrate or verify");
        String mode = args[0];
        String url = required("DTS_ADMIN_CB_JDBC_URL");
        String user = required("DTS_ADMIN_CB_DB_USER");
        String pass = required("DTS_ADMIN_CB_DB_PASSWORD");
        if (!url.matches("jdbc:postgresql://localhost:[0-9]{1,5}/content-builder"))
            throw new IllegalStateException("Content Builder operator requires local verified database");
        Plan plan = plan(readHistory(url, user, pass));
        if (mode.equals("verify") && plan.current() != 18)
            throw new IllegalStateException("Content Builder V18 not yet applied");
        Path reviewed = scope(plan);
        try {
            var builder = Flyway.configure().dataSource(url, user, pass)
                .locations("filesystem:" + reviewed.toAbsolutePath().toString().replace('\\', '/'))
                .baselineOnMigrate(false).outOfOrder(false).cleanDisabled(true)
                .validateOnMigrate(true);
            // Precheck tolerates ONLY a *known* pending V18, checked explicitly below.
            // Migration/verify still strictly validate all applied old checksums.
            if (!mode.equals("verify")) builder.ignoreMigrationPatterns("*:pending");
            Flyway flyway = builder.load();
            assertOnlyV18Pending(flyway, plan.current());
            flyway.validate();
            if (mode.equals("check")) {
                System.out.println("CONTENT_BUILDER_SCHEMA_PRECHECK=" + plan.current()
                    + "; HISTORY=" + (plan.baselineOne() ? "BASELINE1_PLUS_V6" : "FULL_V2")
                    + "; ONLY_PENDING_V18_ALLOWED=True");
                return;
            }
            if (mode.equals("migrate")) {
                var outcome = flyway.migrate();
                if (outcome.migrationsExecuted > (plan.current() == 17 ? 1 : 0))
                    throw new IllegalStateException("Unexpected migrations executed");
                if (outcome.migrationsExecuted != (plan.current() == 17 ? 1 : 0))
                    throw new IllegalStateException("V18 migration did not execute exactly once");
            }
            // Final strict validation uses no ignore patterns and requires the entire reviewed chain.
            if (plan(readHistory(url, user, pass)).current() != 18)
                throw new IllegalStateException("Content Builder did not reach V18");
            Flyway.configure().dataSource(url, user, pass)
                .locations("filesystem:" + reviewed.toAbsolutePath().toString().replace('\\','/'))
                .baselineOnMigrate(false).outOfOrder(false).cleanDisabled(true).load().validate();
            System.out.println("CONTENT_BUILDER_SCHEMA=V18; "
                + (mode.equals("verify") ? "STRICT_VALIDATE=PASS" : "MIGRATION_VERIFIED"));
        } finally {
            deleteScope(reviewed);
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " not configured");
        return value;
    }
}
