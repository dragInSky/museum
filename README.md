# Музей · тема №17

## Инкремент ДЗ 2 относительно ДЗ 1

В [ДЗ 1](https://github.com/dragInSky/museum/tree/8319fa740f5341099035315b9ef652bdd2b5ebec) приложение выводило в консоль данные музея из PostgreSQL и завершало работу. В ДЗ 2 после демонстрации остаётся доступен REST API. Схема PostgreSQL, миграция Flyway, сущности и JPA-репозитории остались без изменений. PostgreSQL хранит исходные данные, Redis — их копии и временные счётчики.

Выполнены все пять обязательных пунктов без исключений. Для пункта 3 выбран счётчик просмотров. [Сравнить код двух работ](https://github.com/dragInSky/museum/compare/8319fa7...hw2-redis).

### Самопроверка

| Пункт задания | Что добавлено в ДЗ 2 | Класс, метод или файл |
|---|---|---|
| 1. Подключить Redis | В Compose добавлен Redis 7.4.2. Приложение ждёт готовности PostgreSQL и Redis. В Spring Boot включено кэширование. | `compose.yaml`, `application.yaml`, `MuseumApplication` |
| 2. Кэшировать DTO на 60 секунд | `@Cacheable` сохраняет справочник залов в `halls::all`. При переименовании зала `@CacheEvict` удаляет запись. | `HallDirectory.list`, `HallDirectory.rename`, `HallDirectory.HallDto` |
| 3. Реализовать счётчик или лимит | При открытии карточки `StringRedisTemplate` выполняет `INCR` для `museum:views:<id>`. Через сутки без просмотров ключ исчезает. | `MuseumController.view` |
| 4. Обновлять и восстанавливать рейтинг | При добавлении остановки `ZADD` обновляет число маршрутов экспоната в `museum:routes`. При старте и потере ключа рейтинг пересчитывается по данным PostgreSQL. | `ExhibitRanking.addStop`, `ExhibitRanking.rebuild` |
| 4. Выводить топ и место через REST | `ZREVRANGE WITHSCORES` возвращает топ по числу маршрутов, `ZREVRANK` определяет место. Названия загружаются из PostgreSQL. | `ExhibitRanking.top`, `ExhibitRanking.rank` |
| 5. Показать работу приложения | Добавлены REST-методы и примеры проверки через `curl`, SQL-логи и `redis-cli`. | `MuseumController`, разделы ниже |

## Запуск ДЗ 2

Для отдельной копии проекта с чистой базой выполните

```bash
git clone --branch hw2-redis https://github.com/dragInSky/museum.git museum-hw2
cd museum-hw2
```

Имя каталога определяет имя проекта Compose и его тома. Если ДЗ 1 уже запущено, освободите порты 15432 и 8080 или задайте `DB_PORT` и `APP_PORT` в окружении.

Из корня проекта с установленным Docker Compose выполните

```bash
docker compose up -d --build
docker compose logs -f app
```

После «Демо завершено» нажмите Ctrl+C для выхода из логов. API продолжит работать. Для остановки используйте `docker compose down`. PostgreSQL сохраняет данные в томе.

Примеры рассчитаны на первый запуск с пустой базой. Если остались данные ДЗ 1, проверьте идентификаторы. Все команды ниже выполняются в одном терминале.

```bash
api=http://localhost:${APP_PORT:-8080}/api
docker compose exec redis redis-cli PING
docker compose exec db psql -U museum -c 'select id,name from exhibit order by id; select * from tour;'
```

## Пункт 2. Справочник залов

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

## Пункт 3. Просмотры экспоната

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

## Пункт 4. Рейтинг экспонатов по числу маршрутов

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
