package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import javax.sql.DataSource;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import java.util.logging.Logger;

/** Explicit V7 -> V8 preset upgrade for full or legacy history. No Spring/ORM/history repair. */
public class PresetMigrationTool {
    public static final String SCRIPT="V8__add_simulation_preset_versions.sql";
    public static final String SHA="81d39ce54dedbf6c295769fea30508ea263e15646d9b2f304bf389c970fef67b";
    static final String V6="V6__add_simulation_banks.sql";
    static final String V6_SHA="7acab75ef73cc05cfe2231c7767babf3625e3f678fb38e2f5ec10559726d85db";
    static final String V7="V7__add_simulation_guide.sql";
    static final String V7_SHA="a39432ad4fdec4d102a64d4050a9225fdb71a492a569ae902dcd3ddbef77e204";
    static final List<String> LEGACY=List.of("questions","question_options","chapters","question_blocks","learning_programs","chapter_blocks","traffic_signs","memory_tips");
    static final List<String> NEW_TABLES=List.of("simulation_preset_sets","simulation_preset_versions","simulation_preset_items");
    static final List<String> NEW_FUNCTIONS=List.of("guard_simulation_preset_set","guard_simulation_preset_item","guard_simulation_preset_version");
    record History(String version,String type,String script,Integer checksum,boolean success) { }
    record TableProof(long rows,String rowHash,String schemaHash) { }
    record State(List<History> history,List<String> historyRows,Map<String,TableProof> legacy,boolean version8) { }
    static String hash(byte[] b) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
    static void source(Path dir)throws Exception {
        Map<String,String> expected=Map.of(V6,V6_SHA,V7,V7_SHA,SCRIPT,SHA);
        try(var files=Files.list(dir)) {
            List<Path> paths=files.toList();
            if(paths.size()!=3)throw new IllegalStateException("Only reviewed V6, V7 and V8 migration files may be resolved");
            for(Path path:paths)if(Files.isSymbolicLink(path)||!Files.isRegularFile(path)||!expected.containsKey(path.getFileName().toString())
                    ||!expected.get(path.getFileName().toString()).equals(hash(Files.readAllBytes(path))))throw new IllegalStateException("Preset migration source differs from reviewed V6/V7/V8");
        }
    }
    static int checksum(String script)throws Exception {
        var crc=new java.util.zip.CRC32();
        try(var in=PresetMigrationTool.class.getResourceAsStream("/db/migration/"+script)) {
            if(in==null)throw new IllegalStateException("Historical migration resource is missing");
            try(var reader=new java.io.BufferedReader(new java.io.InputStreamReader(in,StandardCharsets.UTF_8))) {
                String line;boolean first=true;while((line=reader.readLine())!=null){if(first&&line.startsWith("\uFEFF"))line=line.substring(1);first=false;crc.update(line.getBytes(StandardCharsets.UTF_8));}
            }
        }return (int)crc.getValue();
    }
    public static final class ConnectionSource implements DataSource {
        private final String url,user,password; private final boolean readonly;
        public ConnectionSource(String url,String user,String password,boolean readonly) { this.url=url;this.user=user;this.password=password;this.readonly=readonly; }
        public Connection getConnection()throws SQLException {
            Connection c=DriverManager.getConnection(url,user,password);
            try {
                c.setReadOnly(readonly);
                try(var s=c.createStatement()) {
                    s.execute("SET TIME ZONE 'UTC'");
                    if(readonly)s.execute("SET default_transaction_read_only=on");
                    s.execute("SET lock_timeout='15s'");s.execute("SET statement_timeout='60s'");
                }return c;
            }catch(SQLException e){c.close();throw e;}
        }
        public Connection getConnection(String u,String p)throws SQLException { throw new SQLException("Credential override is not supported"); }
        public PrintWriter getLogWriter(){return null;} public void setLogWriter(PrintWriter w) { }
        public void setLoginTimeout(int n){DriverManager.setLoginTimeout(n);} public int getLoginTimeout(){return DriverManager.getLoginTimeout();}
        public Logger getParentLogger(){return Logger.getLogger("dts.simulation.upgrade");}
        public <T>T unwrap(Class<T> t)throws SQLException{throw new SQLException("Not a wrapper");} public boolean isWrapperFor(Class<?> t){return false;}
    }
    static boolean exists(Connection c,String relation)throws Exception {
        try(var s=c.prepareStatement("SELECT to_regclass(?)")){s.setString(1,"public."+relation);try(var r=s.executeQuery()){r.next();return r.getString(1)!=null;}}
    }
    static String columnSnapshot(Connection c,String table)throws Exception {
        List<String> parts=new ArrayList<>();
        try(var s=c.prepareStatement("SELECT a.attname,format_type(a.atttypid,a.atttypmod),a.attnotnull,coalesce(pg_get_expr(d.adbin,d.adrelid),'') FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum WHERE a.attrelid=to_regclass(?) AND a.attnum>0 AND NOT a.attisdropped ORDER BY a.attnum")) {
            s.setString(1,"public."+table);try(var r=s.executeQuery()){while(r.next())parts.add(r.getString(1)+"|"+r.getString(2)+"|"+r.getBoolean(3)+"|"+r.getString(4));}
        }
        for(String sql:List.of("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid=to_regclass(?) ORDER BY conname",
                "SELECT pg_get_indexdef(indexrelid) FROM pg_index WHERE indrelid=to_regclass(?) ORDER BY indexrelid::regclass::text",
                "SELECT pg_get_triggerdef(oid) FROM pg_trigger WHERE tgrelid=to_regclass(?) AND NOT tgisinternal ORDER BY tgname")) {
            try(var s=c.prepareStatement(sql)){s.setString(1,"public."+table);try(var r=s.executeQuery()){while(r.next())parts.add(r.getString(1));}}
        }
        return hash(new ObjectMapper().writeValueAsBytes(parts));
    }
    static State inspect(DataSource read,String expected)throws Exception {
        try(Connection c=read.getConnection()) {
            try(var s=c.createStatement();var r=s.executeQuery("SELECT current_database()")){r.next();if(!expected.equals(r.getString(1)))throw new IllegalStateException("Wrong database; expected content-builder target");}
            if(!exists(c,"flyway_schema_history"))throw new IllegalStateException("Existing V7 history is required; no baseline was created");
            List<History> entries=new ArrayList<>();List<String> historyRows=new ArrayList<>();
            try(var s=c.createStatement();var r=s.executeQuery("SELECT version,type,script,checksum,success,to_jsonb(h)::text FROM public.flyway_schema_history h ORDER BY installed_rank")) {
                while(r.next()) { entries.add(new History(r.getString(1),r.getString(2),r.getString(3),r.getObject(4,Integer.class),r.getBoolean(5)));historyRows.add(r.getString(6)); }
            }
            boolean v8=entries.stream().anyMatch(e->"8".equals(e.version()));
            boolean baseline=!entries.isEmpty()&&"BASELINE".equals(entries.get(0).type());
            List<String> expectedVersions=baseline?(v8?List.of("1","6","7","8"):List.of("1","6","7")):(v8?List.of("2","3","4","5","6","7","8"):List.of("2","3","4","5","6","7"));
            if(!entries.stream().map(History::version).toList().equals(expectedVersions))throw new IllegalStateException("Expected full V2-V7 or baseline1+V6+V7 history, optionally followed by V8");
            Map<String,String> scripts=new LinkedHashMap<>();scripts.put("2","V2__init_question_schema.sql");scripts.put("3","V3__init_chapter_schema.sql");scripts.put("4","V4__init_learning_program_schema.sql");scripts.put("5","V5__add_reference_content_tables.sql");scripts.put("6",V6);scripts.put("7",V7);scripts.put("8",SCRIPT);
            for(History entry:entries) {
                if(!entry.success())throw new IllegalStateException("An unsuccessful migration was found");
                if(baseline&&entry.version().equals("1")) {if(!entry.type().equals("BASELINE")||entry.checksum()!=null)throw new IllegalStateException("Unexpected baseline metadata");continue;}
                String expectedScript=scripts.get(entry.version());
                if(!"SQL".equals(entry.type())||!Objects.equals(expectedScript,entry.script())||!Objects.equals(checksum(expectedScript),entry.checksum()))throw new IllegalStateException("Applied historical migration does not match repository source");
            }
            for(String table:List.of("questions","simulation_banks","simulation_chapters","simulation_scenarios","simulation_guide_page","simulation_guide_versions"))if(!exists(c,table))throw new IllegalStateException("Required pre-guide relation is missing: "+table);
            Map<String,TableProof> legacy=new TreeMap<>();
            List<String> preservedTables=new ArrayList<>();
            try(var st=c.createStatement();var r=st.executeQuery("SELECT tablename FROM pg_tables WHERE schemaname='public' AND tablename <> 'flyway_schema_history' ORDER BY tablename")){while(r.next())if(!NEW_TABLES.contains(r.getString(1)))preservedTables.add(r.getString(1));}
            for(String table:preservedTables) {
                if(!table.matches("[a-z_]+"))throw new IllegalStateException("Unsupported existing relation name");
                if(!exists(c,table))throw new IllegalStateException("Required existing theory table missing: "+table);
                try(var s=c.createStatement();var r=s.executeQuery("SELECT count(*),coalesce(md5(string_agg(h,'' ORDER BY h)),md5('')) FROM (SELECT md5(to_jsonb(t)::text) h FROM public.\""+table+"\" t) x")) {
                    r.next();legacy.put(table,new TableProof(r.getLong(1),r.getString(2),columnSnapshot(c,table)));
                }
            }
            int tables=0,functions=0;
            for(String t:NEW_TABLES)if(exists(c,t))tables++;
            for(String f:NEW_FUNCTIONS)try(var s=c.prepareStatement("SELECT to_regprocedure(?)")) {
                s.setString(1,"public."+f+"()");try(var r=s.executeQuery()){r.next();if(r.getString(1)!=null)functions++;}
            }
            if(v8 && (tables!=3 || functions!=3))throw new IllegalStateException("V8 history/schema mismatch; automatic repair is disabled");
            if(!v8 && (tables!=0 || functions!=0))throw new IllegalStateException("Partial/untracked preset schema; no automatic repair performed");
            return new State(List.copyOf(entries),List.copyOf(historyRows),Map.copyOf(legacy),v8);
        }
    }
    static Flyway flyway(DataSource data,Path dir) {
        return Flyway.configure().dataSource(data).locations("filesystem:"+dir.toAbsolutePath()).schemas("public").defaultSchema("public")
                .createSchemas(false).baselineOnMigrate(false).validateOnMigrate(true).outOfOrder(false).cleanDisabled(true)
                .target("8").ignoreMigrationPatterns("*:pending","*:missing").load();
    }
    public static Map<String,Object> execute(String mode,String expected,Path dir,DataSource read,DataSource write)throws Exception {
        source(dir);
        // Separate from Flyway's history lock: serialize this tool's inspection and migration as one operation.
        try(Connection lock=read.getConnection();Statement statement=lock.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(1146377027,8)");
            try { return executeLocked(mode,expected,dir,read,write); }
            finally { statement.execute("SELECT pg_advisory_unlock(1146377027,8)"); }
        }
    }
    private static Map<String,Object> executeLocked(String mode,String expected,Path dir,DataSource read,DataSource write)throws Exception {
        if(!Set.of("check","migrate").contains(mode))throw new IllegalArgumentException("Mode must be check or migrate");source(dir);
        State before=inspect(read,expected);flyway(read,dir).validate();int executed=0;
        if(mode.equals("migrate"))executed=flyway(write,dir).migrate().migrationsExecuted;
        if(executed>1)throw new IllegalStateException("Unexpected migration count");
        State after=inspect(read,expected);flyway(read,dir).validate();
        boolean oldHistory=after.historyRows().containsAll(before.historyRows()),legacy=before.legacy().equals(after.legacy());
        Map<String,Object> out=new LinkedHashMap<>();out.put("Mode",mode);out.put("Passed",oldHistory && legacy && (!mode.equals("migrate") || after.version8()));
        out.put("DatabaseName",expected);out.put("Schema","public");out.put("HistoryBefore",before.history());out.put("HistoryAfter",after.history());
        out.put("ScopedMigrationFiles",List.of(V6,V7,SCRIPT));out.put("MigrationFileSha256",SHA);out.put("SourceChecksumValidated",true);
        out.put("MigrationsExecuted",executed);out.put("Version8Recorded",after.version8());out.put("ExistingHistoryRowsUnchanged",oldHistory);
        out.put("ExistingTheoryBankAndGuideRowsAndSchemaUnchanged",legacy);out.put("ReadOnlyCheckConnection",true);out.put("OlderMigrationsExecuted",false);
        out.put("BaselineOrRepairRun",false);out.put("SpringApplicationStarted",false);return out;
    }
    public static void main(String[] args) {
        String mode=args.length>0?args[0]:"unknown";
        try {
            if(args.length!=3)throw new IllegalArgumentException("Expected mode, database and scoped migration directory");
            String url=System.getenv("DTS_CONTENT_JDBC_URL"),user=System.getenv("DTS_CONTENT_DB_USER"),password=System.getenv("DTS_CONTENT_DB_PASSWORD");
            if(url==null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:5435/content-builder") || user==null || password==null)
                throw new IllegalArgumentException("Explicit verified local database credentials are required");
            DriverManager.setLoginTimeout(15);
            Map<String,Object> result=execute(mode,args[1],Path.of(args[2]),new ConnectionSource(url,user,password,true),new ConnectionSource(url,user,password,false));
            System.out.println("DTS_PRESET_V8_RESULT:"+new ObjectMapper().writeValueAsString(result));
            if(!Boolean.TRUE.equals(result.get("Passed")))System.exit(1);
        }catch(Exception e){
            System.err.println("DTS_PRESET_V8_ERROR: "+e.getClass().getSimpleName());
            // Include only tool-owned validation messages, never JDBC/Flyway exception text or credentials.
            if(e instanceof IllegalStateException || e instanceof IllegalArgumentException)System.err.println("DTS_PRESET_V8_GUARD: "+e.getMessage());
            System.exit(1);
        }
    }
}
