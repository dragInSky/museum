package ru.draginsky.museum;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.Serializable;
import java.util.List;

@Service
@RequiredArgsConstructor
public class HallDirectory {
    private final HallRepository halls;
    private final JdbcTemplate jdbc;

    public record HallDto(long id, String name) implements Serializable {}

    @Cacheable(value = "halls", key = "'all'")
    public List<HallDto> list() {
        return halls.findAll(org.springframework.data.domain.Sort.by("id")).stream()
            .map(h -> new HallDto(h.getId(), h.getName())).toList();
    }

    @CacheEvict(value = "halls", key = "'all'")
    public void rename(long id, String name) {
        if (name.isBlank() || name.length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            if (jdbc.update("update hall set name = ? where id = ?", name.strip(), id) == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }
}
