package com.dts.content_builder.guide;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Supplier;
import static com.dts.content_builder.guide.GuideModel.*;

@Repository
public class GuideRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    public GuideRepository(JdbcTemplate jdbc,ObjectMapper mapper,PlatformTransactionManager manager) {
        this.jdbc=jdbc;this.mapper=mapper;write=new TransactionTemplate(manager);read=new TransactionTemplate(manager);
        read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    public <T>T consistentRead(Supplier<T> operation) { return read.execute(s->operation.get()); }
    private Revision page(boolean lock) {
        return jdbc.query("SELECT *, 'DRAFT' AS status, NULL::timestamptz AS published_at, NULL::varchar AS published_by FROM simulation_guides WHERE page_key=? AND status='DRAFT'"+(lock?" FOR UPDATE":""),this::row,PAGE_KEY).stream().findFirst().orElseThrow(()->new GuideException(503,"GUIDE-503","Guide schema or seed is unavailable"));
    }
    public State state() { return new State(page(false),current().orElse(null)); }
    public Optional<Revision> current() { return jdbc.query("SELECT * FROM simulation_guides WHERE page_key=? AND status='PUBLISHED'",this::row,PAGE_KEY).stream().findFirst(); }
    public List<Revision> history() { return jdbc.query("SELECT * FROM simulation_guides WHERE page_key=? AND status IN ('PUBLISHED','ARCHIVED') ORDER BY revision DESC LIMIT 100",this::row,PAGE_KEY); }
    public Optional<Revision> version(long revision) { return jdbc.query("SELECT * FROM simulation_guides WHERE page_key=? AND revision=? AND status IN ('PUBLISHED','ARCHIVED')",this::row,PAGE_KEY,revision).stream().findFirst(); }
    public State save(Save request,UUID actor) {
        return write.execute(s->{
            var old=page(true);if (old.revision()!=request.expectedRevision() || old.revision()>=9007199254740991L) throw GuideException.conflict();
            String json;
            try { json=mapper.writeValueAsString(request.content()); } catch (java.io.IOException e) { throw GuideException.invalid("Guide text cannot be saved"); }
            jdbc.update("UPDATE simulation_guides SET revision=revision+1, content=?::jsonb, updated_at=clock_timestamp(),updated_by=? WHERE page_key=? AND status='DRAFT'",json,actor.toString(),PAGE_KEY);
            return state();
        });
    }
    public State publish(long expectedRevision,UUID actor,GuideContent content) {
        return write.execute(s->{
            var draft=page(true);if (draft.revision()!=expectedRevision) throw GuideException.conflict();
            content.validate(draft.content(),true);
            var published=current();
            if (published.isPresent() && published.get().revision()==expectedRevision) return state();
            jdbc.update("UPDATE simulation_guides SET status='ARCHIVED' WHERE page_key=? AND status='PUBLISHED'",PAGE_KEY);
            jdbc.update("INSERT INTO simulation_guides(page_key,revision,schema_version,content,status,updated_at,updated_by,published_by,published_at) SELECT page_key,revision,schema_version,content,'PUBLISHED',updated_at,updated_by,?,clock_timestamp() FROM simulation_guides WHERE page_key=? AND status='DRAFT'",actor.toString(),PAGE_KEY);
            return state();
        });
    }
    private Revision row(ResultSet rs,int index)throws SQLException {
        try {
            var published=rs.getTimestamp("published_at");
            return new Revision(PAGE_KEY,rs.getInt("schema_version"),rs.getLong("revision"),rs.getString("status"),mapper.readTree(rs.getString("content")),rs.getTimestamp("updated_at").toInstant(),rs.getString("updated_by"),published==null?null:published.toInstant(),rs.getString("published_by"),SECTIONS);
        } catch (java.io.IOException e) { throw new SQLException("Stored guide content is invalid"); }
    }
}
