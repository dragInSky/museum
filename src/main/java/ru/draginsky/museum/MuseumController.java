package ru.draginsky.museum;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MuseumController {
    private final HallDirectory halls;
    private final ExhibitRepository exhibits;
    private final StringRedisTemplate redis;
    private final ExhibitRanking ranking;

    @GetMapping("/halls")
    public List<HallDirectory.HallDto> halls() {
        return halls.list();
    }

    @PutMapping("/halls/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rename(@PathVariable long id, @RequestParam String name) {
        halls.rename(id, name);
    }

    public record ExhibitDto(long id, String name, int year, long views) {}

    @GetMapping("/exhibits/{id}")
    public ExhibitDto view(@PathVariable long id) {
        var exhibit = exhibits.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String key = "museum:views:" + id;
        long views = redis.opsForValue().increment(key);
        redis.expire(key, Duration.ofDays(1));
        return new ExhibitDto(id, exhibit.getName(), exhibit.getYear(), views);
    }

    @GetMapping("/ranking")
    public List<ExhibitRanking.Entry> top(@RequestParam(defaultValue = "10") int limit) {
        return ranking.top(limit);
    }

    @GetMapping("/exhibits/{id}/rank")
    public long rank(@PathVariable long id) {
        return ranking.rank(id);
    }

    @PostMapping("/tours/{tour}/exhibits/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addStop(@PathVariable long tour, @PathVariable long id) {
        ranking.addStop(tour, id);
    }
}
