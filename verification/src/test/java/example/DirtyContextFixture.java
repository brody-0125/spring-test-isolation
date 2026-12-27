package example;

import io.github.brody0125.springtestisolation.ClassBoundary;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(classes = DirtyContextFixture.App.class)
abstract class DirtyContextFixture {
    static final AtomicInteger created = new AtomicInteger();
    static Hook replacement;
    @Autowired Hook hook;
    @Autowired JdbcTemplate jdbc;

    @Configuration
    @EnableAutoConfiguration
    static class App {
        @Bean Hook dirtyBoundaryHook(JdbcTemplate jdbc) { return new Hook(jdbc); }
    }

    static final class Hook implements ClassBoundary {
        final int id = created.incrementAndGet();
        final JdbcTemplate jdbc;
        int resumes;
        Hook(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
            jdbc.execute("CREATE TABLE IF NOT EXISTS dirty_hook_marker (id integer primary key)");
            System.out.println("DIRTY_HOOK_CREATED id=" + id);
        }
        int marker() { return jdbc.queryForObject("SELECT count(*) FROM dirty_hook_marker", Integer.class); }
        @Override public void resume() {
            System.out.println("DIRTY_HOOK_RESUME id=" + id + " count=" + (++resumes));
        }
        @Override public void quiesce() {
            System.out.println("DIRTY_HOOK_QUIESCE id=" + id + " marker=" + marker());
        }
        @Override public void reset() {
            System.out.println("DIRTY_HOOK_RESET id=" + id + " marker=" + marker());
        }
    }
}
