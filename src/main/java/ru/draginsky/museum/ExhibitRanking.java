package ru.draginsky.museum;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

@Service
@RequiredArgsConstructor
public class ExhibitRanking {
    private static final String KEY = "museum:routes";
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final JdbcClient client;

    public record Entry(long id, String name, int routes) {}

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void rebuild() {
        var counts = jdbc.query("""
            select e.id, e.name, count(s.id) as routes
            from exhibit e left join tour_stop s on s.exhibit_id = e.id
            group by e.id
            """, (rs, i) -> new Entry(rs.getLong("id"), rs.getString("name"), rs.getInt("routes")));
        redis.delete(KEY);
        for (var entry : counts) {
            redis.opsForZSet().add(KEY, Long.toString(entry.id()), entry.routes());
        }
    }

    public synchronized List<Entry> top(int limit) {
        if (limit < 1 || limit > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!redis.hasKey(KEY)) rebuild();
        var scores = redis.opsForZSet().reverseRangeWithScores(KEY, 0, limit - 1);
        if (scores.isEmpty()) return List.of();

        var ids = scores.stream().map(t -> Long.valueOf(t.getValue())).toList();
        var names = client.sql("select id, name from exhibit where id in (:ids)")
            .param("ids", ids)
            .query((rs, i) -> Map.entry(rs.getLong("id"), rs.getString("name")))
            .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return scores.stream().map(t -> {
            long id = Long.parseLong(t.getValue());
            return new Entry(id, names.get(id), t.getScore().intValue());
        }).toList();
    }

    public synchronized long rank(long id) {
        if (!redis.hasKey(KEY)) rebuild();
        Long index = redis.opsForZSet().reverseRank(KEY, Long.toString(id));
        if (index == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return index + 1;
    }

    public synchronized void addStop(long tour, long id) {
        int added = jdbc.update("""
            insert into tour_stop (id, tour_id, exhibit_id, position)
            select nextval('museum_seq'), t.id, e.id,
                   (select coalesce(max(position), 0) + 1 from tour_stop where tour_id = t.id)
            from tour t cross join exhibit e where t.id = ? and e.id = ?
            on conflict (tour_id, exhibit_id) do nothing
            """, tour, id);
        if (added == 0) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (!redis.hasKey(KEY)) {
            rebuild();
        } else {
            int count = jdbc.queryForObject("select count(*) from tour_stop where exhibit_id = ?", Integer.class, id);
            redis.opsForZSet().add(KEY, Long.toString(id), count);
        }
    }
}
