# Музей · тема №17

## Инкремент ДЗ 2 относительно ДЗ 1

На базе ДЗ 1 добавлены Redis и REST API. Схема PostgreSQL, сущности и репозитории сохранены.

| Пункт задания | Что добавлено в ДЗ 2 | Класс, метод или файл |
|---|---|---|
| 1. Подключить Redis | В Compose добавлен Redis 7.4.2. Приложение ждёт готовности PostgreSQL и Redis. В Spring Boot включено кэширование. | `compose.yaml`, `application.yaml`, `MuseumApplication` |
| 2. Кэшировать DTO на 60 секунд | `@Cacheable` сохраняет справочник залов в `halls::all`. При переименовании зала `@CacheEvict` удаляет запись. | `HallDirectory.list`, `HallDirectory.rename`, `HallDirectory.HallDto` |
| 3. Реализовать счётчик или лимит | При открытии карточки `StringRedisTemplate` выполняет `INCR` для `museum:views:<id>`. Через сутки без просмотров ключ исчезает. | `MuseumController.view` |
| 4. Обновлять и восстанавливать рейтинг | При добавлении остановки `ZADD` обновляет число маршрутов экспоната в `museum:routes`. При старте и потере ключа рейтинг пересчитывается по данным PostgreSQL. | `ExhibitRanking.addStop`, `ExhibitRanking.rebuild` |
| 4. Выводить топ и место через REST | `ZREVRANGE WITHSCORES` возвращает топ по числу маршрутов, `ZREVRANK` определяет место. Названия загружаются из PostgreSQL. | `ExhibitRanking.top`, `ExhibitRanking.rank` |
| 5. Показать работу приложения | Добавлены REST-методы и примеры проверки через `curl`, SQL-логи и `redis-cli`. | `MuseumController`, разделы ниже |

## Запуск ДЗ 2

Запуск из корня проекта в ветке `hw2-redis`

```bash
docker compose up -d --build
docker compose logs -f app
```

После «Демо завершено» выйдите из логов через Ctrl+C. Примеры ниже используют ID из чистой базы. Остановить проект можно через `docker compose down`.

```bash
api=http://localhost:${APP_PORT:-8080}/api
docker compose exec redis redis-cli PING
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

TTL ключа — до 60 секунд. Первый GET и GET после PUT дают `SELECT` в логах. Между ними второй GET использует кэш. После PUT команда EXISTS возвращает 0.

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

На чистом Redis ответы содержат `views: 1` и `views: 2`. Значение ключа — 2, TTL — до 86400 секунд.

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

Проверка исходного проекта описана в [README ДЗ 1](https://github.com/dragInSky/museum/tree/8319fa740f5341099035315b9ef652bdd2b5ebec#readme).
