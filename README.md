# Музей · тема №17

ДЗ 2 добавляет Redis к проекту ДЗ 1 на Java 17 и Spring Boot 3.5. PostgreSQL 17 хранит залы, экспонаты и маршруты. Redis 7.4.2 хранит кэш, временные просмотры и рейтинг.

## Запуск

Из корня проекта с установленным Docker Compose выполните

```bash
docker compose up -d --build
docker compose logs -f app
```

После «Демо завершено» нажмите Ctrl+C для выхода из логов. API продолжит работать. Для остановки используйте `docker compose down`. PostgreSQL сохраняет данные в томе.

Примеры рассчитаны на первый запуск с пустой базой. Если остались данные ДЗ 1, проверьте идентификаторы. Все команды ниже выполняются в одном терминале.

```bash
api=http://localhost:8080/api
docker compose exec redis redis-cli PING
docker compose exec db psql -U museum -c 'select id,name from exhibit order by id; select * from tour;'
```

## 1. Справочник залов

Выполните два GET подряд в пределах минуты. PUT меняет название зала в PostgreSQL и удаляет ключ кэша. В Redis попадает список DTO с полями id и name.

```bash
docker compose exec redis redis-cli DEL halls::all
curl -sS "$api/halls"
curl -sS "$api/halls"
docker compose exec redis redis-cli --scan --pattern 'halls::*'
docker compose exec redis redis-cli TTL halls::all
curl -i -X PUT "$api/halls/1?name=Ancient"
docker compose exec redis redis-cli EXISTS halls::all
curl -sS "$api/halls"
docker compose logs app | grep -E 'select h1_0.id,h1_0.name from hall|update hall set' | tail -3
```

При проверке ключ `halls::all` получил TTL 60 секунд. После PUT команда EXISTS возвращает 0. Сокращённый лог проверки

```text
GET  /halls    select h1_0.id,h1_0.name from hall h1_0 order by h1_0.id
GET  /halls    без SQL
PUT  /halls/1  update hall set name = ? where id = ?
GET  /halls    select h1_0.id,h1_0.name from hall h1_0 order by h1_0.id
```

Вернуть исходное название зала можно командой

```bash
curl -i -X PUT -G --data-urlencode 'name=Археология' "$api/halls/1"
```

## 2. Просмотры экспоната

Каждое открытие карточки увеличивает счётчик через INCR и продлевает срок хранения на сутки.

```bash
curl -sS "$api/exhibits/3"
curl -sS "$api/exhibits/3"
docker compose exec redis redis-cli GET museum:views:3
docker compose exec redis redis-cli TTL museum:views:3
```

При проверке с пустым Redis получены ответы

```json
{"id":3,"name":"Амфора","year":500,"views":1}
{"id":3,"name":"Амфора","year":500,"views":2}
```

GET вернул 2, TTL сразу после запроса — 86400 секунд. При повторной проверке счётчик продолжит расти.

## 3. Рейтинг экспонатов по числу маршрутов

В Sorted Set хранится идентификатор экспоната с баллом за каждый маршрут. Пара «маршрут, экспонат» уникальна. Названия для топа читаются одним запросом из PostgreSQL. При равных баллах Redis сортирует строковые идентификаторы в обратном лексикографическом порядке. Места начинаются с 1, допустимый размер топа от 1 до 100.

```bash
curl -sS "$api/ranking?limit=3"
curl -sS "$api/exhibits/5/rank"
docker compose exec redis redis-cli ZREVRANGE museum:routes 0 2 WITHSCORES
docker compose exec redis redis-cli ZREVRANK museum:routes 5
```

Добавим монету в конец обзорной экскурсии. Это изменение сохраняется в PostgreSQL. Первый запрос возвращает 204, повторный — 409.

```bash
curl -i -X POST "$api/tours/9/exhibits/5"
curl -sS "$api/ranking?limit=3"
curl -sS "$api/exhibits/5/rank"
docker compose exec redis redis-cli ZSCORE museum:routes 5
```

При проверке число маршрутов монеты выросло с 1 до 2, место изменилось с 3 на 1. Для проверки восстановления удалим только ключ рейтинга. При старте и при первом чтении после потери ключа приложение заново считает остановки в PostgreSQL.

```bash
docker compose exec redis redis-cli DEL museum:routes
curl -sS "$api/ranking?limit=3"
docker compose exec redis redis-cli ZREVRANGE museum:routes 0 2 WITHSCORES
```

До удаления и после восстановления результат одинаковый

```json
[{"id":5,"name":"Монета","routes":2},{"id":3,"name":"Амфора","routes":2},{"id":7,"name":"Пейзаж","routes":1}]
```

## Самопроверка ДЗ 2

| Пункт задания | Класс или метод |
|---|---|
| 1. Подключение | `compose.yaml`, `application.yaml`, `MuseumApplication` |
| 2. Кэш на 60 секунд | `HallDirectory.list`, `HallDirectory.rename`, `HallDto` |
| 3. Счётчик | `MuseumController.view` |
| 4. Обновление и восстановление рейтинга | `ExhibitRanking.addStop`, `ExhibitRanking.rebuild` |
| 4. Топ и место | `ExhibitRanking.top`, `ExhibitRanking.rank` |
| 5. Демонстрация | `DemoRunner.run`, `MuseumController`, команды выше |

## ДЗ 1. Проверка на исходных данных

1. **Тема:** №17 «Музей», в выданном Excel была свободна. Фамилию в общей таблице нужно вписать отдельно.
2. **Сущности:** `Hall`, `Exhibit`, `CatalogCard`, `Tour`, `TourStop`. Проверить блоки в консоли:
   - `1:N`: «Археология» — амфора и монета, «Живопись» — пейзаж. В коде — `Hall.exhibits` с `mappedBy` и `Exhibit.hall` с `@ManyToOne` и `@JoinColumn`.
   - `N:M`: две экскурсии по две остановки, амфора в обеих. `TourStop` содержит две `@ManyToOne` и номер остановки `position`.
   - `1:1`: три экспоната с разными карточками `M-001`, `M-002`, `M-003`. Связь — `Exhibit.card` с `@OneToOne`.
3. **Repository:** у каждой сущности свой `JpaRepository`. В `ExhibitRepository`:
   - `findByNameContainingIgnoreCaseOrderById` — запрос из имени метода, блок «Запрос из имени метода: мон» дает монету.
   - `findByHall` — JPQL, блок «JPQL: Археология» дает амфору и монету.
   - `findSince` — SQL с `nativeQuery = true`, блок «SQL: год от 1600» дает монету и пейзаж.
4. **Service:** транзакции на методах `MuseumService`. В `search` — Criteria API (`CriteriaBuilder`, `Root`, `Predicate`). Пустые фильтры пропускаются. В демо без фильтров будет три экспоната, с залом «Археология» и годом от 1000 — монета.
5. **Демонстрация:** все блоки запускает `DemoRunner`. Тесты находятся в `MuseumTest`.

Свои фильтры — любой можно убрать. В блоке `Criteria: свои фильтры` будет монета:

```bash
docker compose run --rm app --spring.main.web-application-type=none --name=мон --hall=Археология --year-from=1600
```

Тесты проверяют связи, запросы, пустые фильтры и звёздочку:

```bash
DB_PORT=25433 docker compose -p museum-tests run --build --rm tests
DB_PORT=25433 docker compose -p museum-tests down
```

Ожидается `Tests run: 8, Failures: 0, Errors: 0`.

## Звёздочка

Выполнена. В строке `Звёздочка: MappingCheck[...]` все значения должны быть `true`.
Проверка использует временные записи и удаляет их после завершения.

| Пункт | Где проверить |
| --- | --- |
| Все связи `LAZY` | `Hall`, `Exhibit`, `TourStop` |
| Загрузка связей | `@EntityGraph` в репозиториях, `fetch` в `search` |
| Каскады без `ALL` | `Exhibit.card`: `PERSIST`, `MERGE`; `cascade=true` в демо |
| `orphanRemoval` | `Exhibit.card`; `orphanRemoval=true` в демо |
| Обе стороны связи | `Hall.addExhibit`, тест `movingExhibit` |
| `SEQUENCE` | `BaseEntity`, `museum_seq`, тест `databaseSchema` |
| `@Version` | `Exhibit.version`, конфликт правок в тесте `optimisticLock` |
| `equals/hashCode` | `BaseEntity`: тип и id, стабильный хеш; `equality=true` в демо |
| DTO | `MuseumService` возвращает `ExhibitView`, `MappingCheck` и строки |
| `open-in-view: false` | `application.yaml` |
| `readOnly = true` | Методы чтения в `MuseumService` |
| Flyway | `db/migration/V1__museum.sql`, `ddl-auto: validate`, тест `databaseSchema` |

Остановить контейнеры: `docker compose down`.
