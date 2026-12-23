# Monitoring Platform

Платформа мониторинга доступности сайтов и SSL-сертификатов: пользователь заводит мониторы,
сервис периодически их проверяет, хранит историю и присылает уведомления о падении и
восстановлении в Telegram и на email. Каналы подключаются и выключаются самим пользователем.

Проект учебный и демонстрационный: цель — показать современный Java-стек и типовые
production-паттерны (OAuth2, transactional outbox, event-driven взаимодействие, очередь
доставки с повторами, идемпотентность, наблюдаемость), а не заменить готовые сервисы
вроде UptimeRobot.

## Статус

| Возможность | Состояние |
|---|---|
| Регистрация и вход через Keycloak (OAuth2 / OIDC) | ✅ |
| Создание, редактирование, пауза и удаление мониторов (лимит FREE: 5), проверка адреса при вводе | ✅ |
| HTTP-проверки (параллельно на virtual threads) и SSL-проверки (цепочка доверия, имя хоста, срок) | ✅ |
| Предупреждение «сертификат скоро истекает»: отдельный статус `WARNING`, не сбой | ✅ |
| DNS-проверки: существование домена, записи нужного типа, ожидаемое значение | ✅ |
| Подтверждение сбоя: N проверок подряд с быстрыми повторами | ✅ |
| Автообновление статусов в интерфейсе | ✅ |
| Transactional outbox → Kafka (Avro + Schema Registry) | ✅ |
| Каналы уведомлений: Telegram и email, переключатели «получать / не получать», подтверждение адреса | ✅ |
| Очередь доставки: повторы с нарастающей паузой, сохранение порядка, независимость каналов | ✅ |
| Метрики (Prometheus) и дашборды (Grafana) для всех сервисов | ✅ |
| Сквозная трассировка (Zipkin): браузер → web-ui → core-api и проверка → outbox → Kafka → доставка | ✅ |
| Оповещения оператора: Grafana → email (12 правил, включая рост памяти JVM) | ✅ |
| Политика хранения данных: очистка истории проверок и очереди доставки | ✅ |
| Unit- и интеграционные тесты (Testcontainers), CI в GitHub Actions | ✅ |
| История доставок в интерфейсе, выбор типов событий | ✅ |
| API Gateway | модуль добавлен; проверка сборки зависит от локального Maven/Helm окружения |

## Архитектура

```mermaid
flowchart LR
    Browser["Браузер"] --> WebUI["web-ui :8083 (Vaadin)"]
    WebUI -->|"OAuth2 login"| KC["Keycloak :8180"]
    External["Внешние REST-клиенты"] --> Gateway["api-gateway :8080"]
    Gateway -->|"/api/** + JWT validation"| Core["core-api :8082"]
    WebUI -->|"REST + JWT пользователя (существующий server-to-server вызов)"| Core
    WebUI -->|"REST + JWT пользователя"| Notif["notification-service :8085"]
    Core --> DB1[("Postgres: core_api")]
    Checker["checker-worker"] -->|"выборка задач, SKIP LOCKED"| DB1
    Checker -->|"outbox → Avro"| Kafka[("Kafka: monitor-status-events")]
    Kafka --> Notif
    Notif --> DB2[("Postgres: notification_service, очередь доставки")]
    Notif -->|"Bot API"| TG["Telegram"]
    Notif -->|"SMTP"| Mail["Mailpit :8025"]
    WebUI -->|"Admin API: регистрация"| KC
```

| Модуль | Назначение |
|---|---|
| `common-events` | Avro-схема события `MonitorStatusEvent`, общий контракт сервисов |
| `core-api` | REST API мониторов, OAuth2 Resource Server (stateless), владелец схемы БД `core_api` |
| `checker-worker` | Выполняет проверки, пишет результаты и outbox, публикует события в Kafka. HTTP-порт (8084) только для служебных эндпоинтов actuator |
| `notification-service` | Принимает события, ведёт каналы пользователей, ставит уведомления в очередь и доставляет их (Telegram-бот, SMTP). Своя БД, OAuth2 Resource Server |
| `web-ui` | Vaadin-интерфейс, OAuth2 Client (stateful-сессия), регистрация через Keycloak Admin API, страница настроек уведомлений |
| `api-gateway` | Единая HTTP-точка входа для внешних REST-клиентов; JWT Resource Server, маршрутизация `/api/**` в `core-api`, CORS, Correlation ID, rate limiting и наблюдаемость |
| `infra/` | Init-скрипт Postgres, realm Keycloak, конфигурации Prometheus и Grafana (дашборды, оповещения) |

## Как работает проверка и доставка

1. `checker-worker` раз в несколько секунд захватывает мониторы, которым пора проверяться
   (`SELECT ... FOR UPDATE SKIP LOCKED`), и сразу отодвигает им `next_check_at`.
2. Каждая проверка выполняется на отдельном virtual thread; результат пишется в `check_result`.
3. Сбой не меняет статус сразу: монитор перепроверяется через `retry-interval-seconds` (15 с),
   и DOWN наступает после `failure-threshold` сбоев подряд (3). Успех возвращает UP сразу.
4. При смене статуса в той же транзакции пишется событие в `outbox_event`. Первая успешная проверка
   нового монитора (`UNKNOWN` → `UP`) событие не создаёт: ничего не восстанавливалось.
5. Отдельный публикатор отправляет события в Kafka (at-least-once).
6. `notification-service` принимает событие и **только ставит его в очередь**: по строке на каждый
   включённый и исправный канал пользователя. Консьюмер сразу подтверждает сообщение, поэтому
   сбой внешнего канала не блокирует Kafka.
7. Воркер доставки берёт готовые строки (`SKIP LOCKED`, с арендой на время отправки) и отправляет их
   через канал. При временном сбое пауза растёт (10, 20, 40 ... до 600 секунд, до 10 попыток, около
   40 минут), затем строка получает статус `FAILED`. Постоянный сбой (бот заблокирован, адрес
   отклонён почтовым сервером) помечает канал сломанным, и пользователь видит причину.
8. Для одной пары «монитор + канал» новое уведомление не отправляется, пока есть более старое
   неотправленное: UP не обгонит DOWN. Другие мониторы и каналы при этом не блокируются.
9. Идемпотентность: уникальный ключ `(event_id, channel_type)` не даёт доставить одно событие дважды
   при повторной выдаче из Kafka.

Статусы строки очереди: `PENDING` (ждёт отправки или повтора), `SENT`, `FAILED`, `CANCELLED`
(пользователь выключил канал, пока строка ждала).

## Типы мониторов

| Тип | Что вводить | Что считается сбоем |
|---|---|---|
| `HTTP` | Полный адрес: `https://example.com/health` | Код вне 200–399, таймаут, ошибка соединения. Редиректы поддерживаются |
| `SSL` | `example.com` или `https://example.com` (порт всегда 443) | Недоверенный сертификат, несовпадение имени хоста, срок истёк. Сертификат, который истекает менее чем через 14 дней, даёт предупреждение (`WARNING`), а не сбой |
| `DNS` | `example.com`, `example.com MX` или `example.com MX mail.example.com` | Домена нет (NXDOMAIN), нет записей, DNS-сервер не отвечает или среди записей нет ожидаемого значения |

**DNS-монитор.** Цель записывается как в команде `dig`: `домен [тип [ожидаемое значение]]`. Без типа проверяется, что у домена есть адрес (A или AAAA). С типом (A, AAAA, CNAME, MX, NS, TXT) проверяется наличие записей этого типа, а с ожидаемым значением ещё и его присутствие среди них: так обнаруживают подмену записи. Адреса сравниваются как числа, имена без учёта регистра и завершающей точки, у MX приоритет не сравнивается, TXT проверяется на вхождение текста.

**Статусы монитора:** `UNKNOWN` (ещё не проверялся), `UP`, `WARNING`, `DOWN`. `WARNING` означает «работает, но нужно внимание» (сейчас так помечается сертификат, который скоро истечёт). Это не сбой: он не копит счётчик неудач. Уведомление приходит один раз при переходе: «Сертификат скоро истекает» при `UP → WARNING` и «Сертификат продлён» при `WARNING → UP`. Повторных напоминаний нет.

## Каналы уведомлений

Страница «Настройки» содержит по карточке на канал. У каждого канала три независимых свойства:
**привязан ли он**, **выбор пользователя** (переключатель «получать / не получать») и
**состояние системы** (`ACTIVE`, `BROKEN`, `PENDING_VERIFICATION`). Включены оба канала, и
уведомление уходит в оба.

**Telegram.** Пользователь не вводит `chat_id`: нажимает «Подключить», получает одноразовую ссылку
`t.me/<бот>?start=<токен>` и нажимает Start в боте. Токен действует 10 минут, срабатывает один раз,
в БД хранится только его SHA-256. Бот принимает сообщения через long polling.

**Email.** Пользователь вводит адрес, на него уходит письмо со ссылкой `/verify-email?token=...`
(действует 24 часа, не чаще одного письма в минуту). Страница подтверждения открывается без входа
и подтверждает адрес **по нажатию кнопки**, а не при открытии: почтовые сервисы часто сами открывают
ссылки из писем, и токен сгорал бы раньше, чем человек увидит письмо. До подтверждения письма
не отправляются; при смене адреса старый перестаёт получать письма сразу, новый начинает после
подтверждения.

## Требования

JDK 21, Maven 3.9+, Node.js 18+ (Vaadin в dev-режиме собирает фронтенд) и Docker Desktop.
Docker нужен для инфраструктуры и для интеграционных тестов. Версия Testcontainers (1.21.4)
зафиксирована в корневом `pom.xml`: более старые версии не работают с Docker 29 и новее.
В корневом `pom.xml` включён флаг компилятора `-parameters` (`maven.compiler.parameters`):
без него Spring не определяет имена параметров методов контроллеров.

Все команды ниже выполняются из корня Maven-проекта — каталога, где лежат корневой `pom.xml`
и `docker-compose.yml`.

## Быстрый старт

```powershell
# 1. Инфраструктура: Postgres, Keycloak (realm импортируется сам), Kafka, Schema Registry, Kafka UI,
#    Zipkin, Prometheus, Grafana, Mailpit
docker compose up -d

# 2. Сборка всех модулей (common-events должен собраться первым — Maven сам упорядочит)
mvn clean install

# 3. Сервисы — каждый в своём окне терминала, в таком порядке:
#    core-api первым (он создаёт схему БД), notification-service до web-ui
cd core-api;             mvn spring-boot:run
cd checker-worker;       mvn spring-boot:run
cd notification-service; mvn spring-boot:run
cd web-ui;               mvn spring-boot:run
```

Откройте http://localhost:8083. Первый запуск `web-ui` долгий: Vaadin ставит npm-зависимости.

**Telegram-бот.** Создайте бота у @BotFather, затем:
- имя бота впишите в `notification-service/src/main/resources/application.yml` (`telegram.bot-username`);
- токен передайте переменной окружения `TELEGRAM_BOT_TOKEN`. В репозиторий токен не попадает.

**Почта.** По умолчанию письма уходят в локальный Mailpit и наружу не отправляются: читайте их
в веб-интерфейсе http://localhost:8025. Чтобы отправлять настоящую почту, задайте переменные
окружения `SMTP_*` (см. таблицу ниже); пароль хранится только в окружении, не в репозитории.

## API Gateway

`api-gateway` — отдельный реактивный Spring Cloud Gateway (Spring Boot 3.3.4 / Spring Cloud 2023.0.3). Он предназначен для внешних HTTP-клиентов и не участвует во внутренних бизнес-процессах платформы. На первом этапе существует один бизнес-маршрут: `/api/**` → `core-api`; путь, query string, HTTP-метод, заголовки и тело запроса сохраняются. Префикс `/api` не удаляется. Вызовы `web-ui` к `core-api` и `notification-service` остаются прежними: UI — серверный Vaadin-клиент, а не внешний браузерный REST-клиент.

**Возможности:**
- Spring Security WebFlux OAuth2 Resource Server: проверка подписи JWT, `exp`, `nbf` и точного `iss`; при отсутствии явного JWKS URL используется OIDC Discovery. Бизнес-авторизация и проверка владельца ресурса остаются в `core-api`.
- Разделение внешнего issuer и внутреннего адреса JWKS. В Docker/Kubernetes `KEYCLOAK_ISSUER_URI` должен совпадать с `iss` токена, а `KEYCLOAK_JWKS_URI` может указывать на внутренний DNS Keycloak.
- Централизованный CORS; `X-Correlation-ID` валидируется/генерируется и передаётся downstream; логи содержат method/path/status/duration/correlation ID/trace ID и не содержат Authorization, cookies или body.
- Локальный token-bucket rate limit: ключ строится по аутентифицированному principal из Spring Security context; при отсутствии principal используется IP. Бизнес-маршруты при этом требуют JWT и без токена возвращают 401. Лимит действует на один экземпляр Gateway, не является глобальным распределённым лимитом.
- Connection/response timeout, безопасные ответы 503/504, Actuator health probes и Prometheus endpoint, Micrometer Tracing → Zipkin.

**Локальный запуск из Maven/IDEA** (Core API и Keycloak доступны на стандартных localhost-портах):

```bash
cd monitoring-platform
mvn -pl api-gateway -am test
mvn -pl api-gateway spring-boot:run
```

Gateway слушает `http://localhost:8080` при локальном запуске. В Kubernetes скрипт port-forward использует `http://localhost:8086`, чтобы не конфликтовать с Keycloak на локальном порту 8080. Основные настройки: `CORE_API_URL` (по умолчанию `http://localhost:8082`), `KEYCLOAK_ISSUER_URI` (по умолчанию `http://localhost:8180/realms/monitoring-platform`), `KEYCLOAK_JWKS_URI` (пусто = OIDC Discovery), `CORS_ALLOWED_ORIGINS`, `GATEWAY_CONNECTION_TIMEOUT`, `GATEWAY_RESPONSE_TIMEOUT`, `RATE_LIMIT_ENABLED`, `RATE_LIMIT_REQUESTS_PER_SECOND`, `RATE_LIMIT_BURST_CAPACITY`, `ZIPKIN_ENDPOINT`, `TRACING_SAMPLING_PROBABILITY`. Секреты Gateway не требуются.

**Запуск Gateway в Docker рядом с существующей инфраструктурой.** Обычная команда `docker compose up -d` по-прежнему поднимает только инфраструктуру. Gateway включается отдельным профилем `gateway`; по умолчанию он обращается к Core API, запущенному на хосте (например, из IntelliJ):

```bash
docker compose up -d
docker compose --profile gateway up -d api-gateway
```

Если Core API доступен по другому адресу, задайте `CORE_API_URL`. В текущем Compose-файле Java-сервисы, кроме Gateway, не контейнеризованы; поэтому профиль Gateway рассчитан на существующий сценарий «инфраструктура в Docker, приложения из IDE».

**Проверка:**

```bash
curl -i http://localhost:8080/actuator/health
curl -i http://localhost:8080/api/monitors
# Без токена ожидается 401; с валидным Keycloak access token запрос маршрутизируется в Core API.
curl -i -H "Authorization: Bearer not.a.jwt" http://localhost:8080/api/monitors
# С невалидным токеном ожидается 401.
curl -i -H "Authorization: Bearer $ACCESS_TOKEN" http://localhost:8080/api/monitors
```

**Kubernetes/Helm.** Gateway добавлен в существующий chart `deploy/helm/monitoring-platform` как Deployment и ClusterIP Service. Параметры находятся в `apiGateway` секции `values.yaml`; upstream по умолчанию `http://core-api:8082`, JWKS — внутренний `http://keycloak:8080/...`, issuer — внешний URL Keycloak, используемый в токенах. Сборка образа: `docker build --build-arg MODULE=api-gateway --build-arg PORT=8080 -t monitoring/api-gateway:v2 .`; затем `minikube image load monitoring/api-gateway:v2`.

```bash
helm lint deploy/helm/monitoring-platform
helm template monitoring-platform deploy/helm/monitoring-platform
```

Prometheus добавлен в конфигурацию локального scrape и в список targets Helm. Метрики доступны на `/actuator/prometheus`; технические endpoints не проксируются через бизнес-маршрут `/api/**`.

---

## Наблюдаемость

- **Zipkin** (http://localhost:9411): трассы запросов `web-ui` → `core-api` и сквозная цепочка
  `monitor.check` → `outbox.publish` → отправка в Kafka → приём → `alert.send`. Контекст трассировки
  проходит через outbox и очередь доставки (хранится в строках таблиц), поэтому цепочка не рвётся.
  Каждая строка лога содержит `[сервис,traceId,spanId]`, по `traceId` строку можно найти в Zipkin.
  Токен бота входит в адрес запроса к Telegram, поэтому этот клиент намеренно не трассируется
  автоматически (токен попал бы в трассы): отправка видна как ручной span `alert.send`.
- **Grafana** (http://localhost:3000): дашборды «Services overview» (HTTP, JVM, пул соединений) и
  «Monitoring business» (проверки, мониторы по статусам, очереди outbox и доставки, алерты,
  связь с Telegram, отставание Kafka). Источники данных (Prometheus, Zipkin) и дашборды
  настраиваются автоматически из `infra/grafana`.
- **Память JVM.** Дашборд «JVM memory» в Grafana показывает, как сервисы расходуют память, и помогает заметить утечку за часы до `OutOfMemoryError`; подробности в разделе «Память JVM» ниже.
- **Оповещения оператора.** Двенадцать правил в Grafana (`infra/grafana/provisioning/alerting`):
  сервис недоступен, проверки не выполняются, большинство проверок неуспешны, уведомления не
  доставлены, нет связи с Telegram, застряла очередь доставки или outbox, отставание Kafka,
  всплеск ошибок в логах, рост памяти JVM, большая доля времени в сборке мусора, рост числа потоков. Письма идут **напрямую из Grafana по SMTP**, а не через
  `notification-service`: если сломается именно он, об этом нужно узнать независимым путём.
  Правила из файлов нельзя править в интерфейсе: меняйте файл и перезапускайте Grafana.
- Метрики сервисов отдаются на `/actuator/prometheus`; Prometheus (http://localhost:9090)
  опрашивает их раз в 15 секунд.

## Память JVM

**Что показывает Grafana.** Дашборд «JVM memory» (http://localhost:3000) строится на метриках Micrometer, которые
сервисы уже отдают. Занятая куча сама по себе колеблется «пилой» между сборками мусора, поэтому утечку выдаёт
**нижняя точка пилы**: минимум занятой памяти за 30 минут. У здорового сервиса эта линия ровная; если она
растёт часами, часть объектов не освобождается. Рядом: старое поколение, прогноз заполнения кучи по тренду,
доля времени в паузах сборщика мусора (перед `OutOfMemoryError` она резко растёт), Metaspace и число классов,
прямые буферы, потоки.

**Что предупреждает.** Три правила (письмом): память растёт и по тренду заполнится в течение суток; JVM тратит
больше 10% времени на паузы сборщика мусора; число потоков выросло без возврата. Правило роста памяти сознательно
осторожное: оно требует, чтобы минимум уже превышал половину максимума, а сервис работал дольше 3 часов (прогрев
кэшей в первые часы выглядит как рост). Это не заменяет профайлер: метрики говорят **что** растёт и **когда**,
но не **какие объекты** и **кто их держит**.

**Если сработало предупреждение.** От дешёвого к дорогому:

1. Найдите процесс: `jcmd` (покажет запущенные JVM).
2. Дважды с интервалом 10–15 минут снимите гистограмму классов и сравните: класс, число экземпляров которого растёт,
   подозреваемый.
   `jcmd PID GC.class_histogram | Select-Object -First 25` (PID без угловых скобок, число из `jcmd`).
3. Запись Java Flight Recorder с путями до корней сборки мусора: `jcmd PID JFR.start name=leak settings=profile`,
   подождите, затем `jcmd PID JFR.dump name=leak path-to-gc-roots=true filename=leak.jfr`. Файл открывается в
   JDK Mission Control или IntelliJ. Событие `OldObjectSample` показывает, какие объекты живут долго и кто их держит.
4. Полный дамп кучи и разбор в Eclipse MAT: `jcmd PID GC.heap_dump heap.hprof`. В дампе есть пароли и токены, не
   передавайте его посторонним. Эндпоинт `/actuator/heapdump` намеренно не открыт.

**Флаги JVM, которые стоит включить заранее.** При запуске через Maven они передаются так:
`mvn spring-boot:run "-Dspring-boot.run.jvmArguments=-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=./dumps -XX:+ExitOnOutOfMemoryError"`.

| Флаг | Зачем |
|---|---|
| `-XX:+HeapDumpOnOutOfMemoryError` и `-XX:HeapDumpPath=./dumps` | При падении по памяти дамп сохраняется сам: не нужно снимать его вручную и надеяться, что процесс ещё жив |
| `-XX:+ExitOnOutOfMemoryError` | Процесс завершается, а не остаётся «полуживым»: оркестратор или supervisor его перезапустит |
| `-Xmx256m` (только для опытов) | Маленькая куча делает утечку заметной за минуты, а не за дни |

**Ограничения метрик.** Названия областей памяти зависят от сборщика мусора (запросы учитывают G1, Serial, Parallel,
ZGC). Утечки вне кучи (нативная память) куча не покажет: смотрите «Прямые буферы» и «Metaspace», для остального нужен
`-XX:NativeMemoryTracking`. История метрик Prometheus хранится в томе `prometheus-data`: он переживает пересоздание
контейнера, но `docker compose down -v` его удаляет.

## Ключевые решения

- **Keycloak — единственный источник идентичности.** Пользователь во всех сервисах определяется
  Keycloak `sub`. `web-ui` — OAuth2-клиент с сессией, `core-api` и `notification-service` —
  stateless Resource Server'ы, поэтому это отдельные модули.
- **Очередь задач поверх Postgres** (`SELECT ... FOR UPDATE SKIP LOCKED`): захват задачи (быстрая
  транзакция) отделён от её выполнения (медленный сетевой I/O), несколько воркеров не пересекаются.
  Тот же приём используется и для проверок мониторов, и для доставки уведомлений.
- **Transactional outbox.** Смена статуса и событие пишутся в одной транзакции, публикация в Kafka —
  отдельным шагом. Гарантия доставки at-least-once, обработка идемпотентна по `eventId`.
- **Консьюмер Kafka не отправляет уведомления сам.** Он только ставит их в очередь: сбой Telegram или
  почты не блокирует партицию Kafka и не задерживает другие каналы.
- **Политика хранения.** Старые данные удаляются ежедневными заданиями пачками (короткие транзакции,
  работа сервисов не прерывается): история проверок через 30 дней, успешные доставки через 30 дней,
  неудачные через 90 (по ним разбираются). Таблица `check_result` секционирована номинально (одна секция),
  поэтому удаление построчное; при росте до десятков миллионов строк в месяц стоит перейти на секции по
  месяцам и сбрасывать их целиком.
- **Подтверждение сбоя** защищает от ложных алертов при нестабильной сети, не откладывая
  уведомление на целые интервалы мониторинга.
- **Выбор пользователя и состояние системы хранятся раздельно** (`enabled` и `status`): интерфейс
  отличает «я выключил» от «сломалось».
- **Каналы подключаются реализацией интерфейса `ChannelSender`**: новый канал не требует
  менять планировщик и воркер доставки.
- **Привязка и подтверждение через одноразовые токены**: адресат от клиента без подтверждения
  не принимается, в БД хранится только SHA-256 токена.
- **Одна схема — один владелец.** Миграции `core_api` ведёт `core-api`; `checker-worker`
  использует ту же БД без собственных миграций (осознанное упрощение).
- **Адрес монитора проверяется дважды:** на сервере (источник истины) и в форме (быстрая обратная связь).

## Тесты

```powershell
mvn test -pl "!web-ui"
```

- **Unit-тесты** не требуют ни Docker, ни интернета: валидация адресов, форматирование сообщений,
  планировщик и воркер доставки (исходы, повторы, пауза), обработка команд бота, отправка почты и
  разбор её ошибок, HTTP- и SSL-проверки.
- **Интеграционные тесты** идут на настоящем Postgres в контейнере (Testcontainers) со схемой из
  миграций самих сервисов. `checker-worker`: захват задач (в том числе параллельными воркерами),
  порог неудач, outbox и его публикация. `notification-service`: очередь доставки (идемпотентность,
  аренда, порядок, параллельные воркеры), сквозной путь «планировщик → воркер», модель каналов,
  подтверждение email. Без Docker эти тесты пропускаются; с переменной окружения
  `REQUIRE_DOCKER=true` отсутствие Docker считается ошибкой (так настроен CI).
- `web-ui`: unit-тесты клиентов API (с подставным сервером), получения токена и проверки адреса в форме; они не требуют ни браузера, ни Docker. Сборка модуля запускает `npm install` (фронтенд Vaadin), поэтому в CI он пока не включён. Тестов экранов и сквозных тестов в браузере пока нет.

## CI

Файл `.github/workflows/ci.yml`: на каждый push в `main` и каждый Pull Request выполняется
`mvn verify` без `web-ui` под JDK 21. Если репозиторий хранит Maven-проект во вложенном каталоге,
он указан в `defaults.run.working-directory` этого файла.

## Развертывание в Kubernetes (minikube / Helm)

Проект содержит готовый Helm-чарт в каталоге `deploy/helm/monitoring-platform`. В нём описаны все
компоненты платформы: Postgres, Kafka (KRaft), Schema Registry, Keycloak, Zipkin, Prometheus,
Grafana, Mailpit и четыре основных сервиса (core-api, checker-worker, notification-service, web-ui).

### Предварительные требования

- [minikube](https://minikube.sigs.k8s.io/docs/) запущен
- [helm](https://helm.sh/docs/intro/install/) установлен
- [Docker Desktop](https://www.docker.com/products/docker-desktop/) работает
- Команды выполняются из корня Maven-проекта (каталога `monitoring-platform`, где лежат
  корневой `pom.xml` и `docker-compose.yml`)

### 1. Запуск minikube

```powershell
minikube start
```

После этого проверьте контекст:

```powershell
kubectl config current-context
# Ожидается: minikube
```

### 2. Сборка и загрузка Docker образов

Все пять Java-сервисов собираются одним Dockerfile (какой модуль собирать, задаёт аргумент `MODULE`):

```powershell
# Сборка всех образов
docker build -f Dockerfile --build-arg MODULE=core-api            --build-arg PORT=8082 -t monitoring/core-api:v2 .
docker build -f Dockerfile --build-arg MODULE=checker-worker      --build-arg PORT=8084 -t monitoring/checker-worker:v2 .
docker build -f Dockerfile --build-arg MODULE=notification-service --build-arg PORT=8085 -t monitoring/notification-service:v2 .
docker build -f Dockerfile --build-arg MODULE=web-ui              --build-arg PORT=8083 -t monitoring/web-ui:v2 .
docker build -f Dockerfile --build-arg MODULE=api-gateway        --build-arg PORT=8080 -t monitoring/api-gateway:v2 .

# Загрузка образов в minikube
minikube image load monitoring/core-api:v2
minikube image load monitoring/checker-worker:v2
minikube image load monitoring/notification-service:v2
minikube image load monitoring/web-ui:v2
minikube image load monitoring/api-gateway:v2
```

### 3. Установка/обновление Helm-чарта

```powershell
helm upgrade --install mp monitoring-platform/deploy/helm/monitoring-platform --namespace monitoring-platform --create-namespace
```

При успешном развертывании в выводе появятся команды port-forward для каждого компонента.

### 4. Настройка Telegram-бота (через Secret, не в values.yaml)

Токен бота хранится в Kubernetes Secret `notification-service-telegram`, чтобы не попадало в git.

Задайте токен при установке или обновлении релиза:

```powershell
helm upgrade mp monitoring-platform/deploy/helm/monitoring-platform --namespace monitoring-platform --set notificationService.telegram.botToken=ВАШ_ТОКЕН_ОТ_BOTFATHER
```

Имя бота (`botUsername`) уже задано в `values.yaml` (`petrov_monitoring_bot`) — измените при необходимости.

После смены токена перезапустите под, чтобы подхватился новый Secret:

```powershell
kubectl rollout restart deployment/notification-service -n monitoring-platform
```

Проверьте, что бот запустился (в логах должно быть `Telegram-бот запущен (long polling)`, а не `TELEGRAM_BOT_TOKEN не задан`):

```powershell
kubectl logs -n monitoring-platform deploy/notification-service --tail=10 | Select-String "Telegram-бот"
```

### 5. Проверка, что все поды готовы

Подождите 60–90 секунд, затем:

```powershell
kubectl get pods -n monitoring-platform
```

Все поды должны иметь статус `Running` и `READY 1/1` (или `1/1` для стейтфулсетов).

### 6. Доступ к компонентам из браузера (port-forward)

Сервисы доступны внутри кластера по DNS-именам. Для доступа с Windows запустите `kubectl port-forward`
в отдельном окне PowerShell для каждого нужного компонента:

| Компонент | Команда | Адрес в браузере |
|---|---|---|
| Keycloak | `kubectl port-forward -n monitoring-platform svc/keycloak 8080:8080` | http://keycloak.localhost:8080 |
| web-ui | `kubectl port-forward -n monitoring-platform svc/web-ui 8083:8083` | http://localhost:8083 |
| core-api | `kubectl port-forward -n monitoring-platform svc/core-api 8082:8082` | http://localhost:8082 (только API, внутренний Service) |
| api-gateway | `kubectl port-forward -n monitoring-platform svc/api-gateway 8086:8080` | http://localhost:8086 |
| checker-worker | `kubectl port-forward -n monitoring-platform svc/checker-worker 8084:8084` | http://localhost:8084/actuator/health |
| notification-service | `kubectl port-forward -n monitoring-platform svc/notification-service 8085:8085` | http://localhost:8085/actuator/health |
| Grafana | `kubectl port-forward -n monitoring-platform svc/grafana 3000:3000` | http://localhost:3000 |
| Prometheus | `kubectl port-forward -n monitoring-platform svc/prometheus 9090:9090` | http://localhost:9090 |
| Zipkin | `kubectl port-forward -n monitoring-platform svc/zipkin 9411:9411` | http://localhost:9411 |
| Mailpit | `kubectl port-forward -n monitoring-platform svc/mailpit 8025:8025` | http://localhost:8025 |

Пример скрипта, который запускает все port-forward разом (сохраните как `port-forward.ps1`):

```powershell
$services = @(
    @{name="keycloak"; local=8080; remote=8080},
    @{name="web-ui"; local=8083; remote=8083},
    @{name="core-api"; local=8082; remote=8082},
    @{name="api-gateway"; local=8086; remote=8080},
    @{name="prometheus"; local=9090; remote=9090},
    @{name="grafana"; local=3000; remote=3000},
    @{name="zipkin"; local=9411; remote=9411},
    @{name="mailpit"; local=8025; remote=8025}
)

foreach ($svc in $services) {
    Start-Process -FilePath "kubectl" -ArgumentList "port-forward","-n","monitoring-platform","svc/$($svc.name)","$($svc.local):$($svc.remote)" -WindowStyle Hidden
    Write-Host "$($svc.name): http://localhost:$($svc.local)"
}
```

**Вопрос: нужно ли毎 раз прокидывать порт для каждого сервиса?**

Да, на Windows с Docker driver minikube его IP недоступен напрямую из браузера, поэтому нужен `kubectl port-forward` для каждого сервиса с UI. Можно запустить все пробросы одним скриптом:

```powershell
.\monitoring-platform\deploy\scripts\port-forward.ps1
```

После этого все компоненты доступны на `localhost` (см. таблицу портов выше).

Если хотите избежать port-forward, переключите minikube на драйвер `hyperv` или `virtualbox` — тогда NodePort (уже настроен вチャрт) будет доступен по `http://<ip-minikube>:<nodeport>`.

### 7. Проверка функции целиком

1. Откройте http://localhost:8083 (web-ui).
2. Войдите как `testuser` / `test1234` через Keycloak.
3. Создайте монитор (HTTP, SSL или DNS).
4. В «Настройках» подключите email (убедитесь, что Mailpit открыт на http://localhost:8025) и/или Telegram (нажмите Start в боте по ссылке).
5. Подождите, пока checker-worker пометит монитор как DOWN (в логах checker-worker появится `HTTP check failed`).
6. Убедитесь, что уведомление пришло в Mailpit / Telegram, и статус отобразился в UI.
7. В Prometheus (http://localhost:9090 → /targets) все 4 сервиса должны иметь статус `UP`.

### 8. Управление релизом

```powershell
# Посмотреть статус релиза
helm status mp -n monitoring-platform

# Удалить все компоненты
helm uninstall mp -n monitoring-platform

# Пересобрать и перезапустить после изменения кода
docker build -f Dockerfile --build-arg MODULE=core-api --build-arg PORT=8082 -t monitoring/core-api:v2 .
minikube image load monitoring/core-api:v2
kubectl rollout restart deployment/core-api -n monitoring-platform
```

### 9. Учётные данные для разработки (все только для minikube)

| Компонент | Логин | Пароль |
|---|---|---|
| Keycloak Admin Console | `admin` | `admin` |
| Тестовый пользователь | `testuser` | `test1234` |
| Grafana | `admin` | `admin` |

## Конфигурация

| Параметр | По умолчанию | Назначение |
|---|---|---|
| `checker.poll-interval-ms` | 5000 | Как часто воркер опрашивает БД |
| `checker.batch-size` | 50 | Сколько мониторов захватывается за раз |
| `checker.http-timeout-seconds` | 10 | Таймаут одной проверки |
| `checker.failure-threshold` | 3 | Сбоев подряд до статуса DOWN |
| `checker.retry-interval-seconds` | 15 | Пауза между повторными проверками при неподтверждённом сбое |
| `checker.ssl.warning-days` | 14 | За сколько дней до истечения сертификата монитор получает статус `WARNING` |
| `checker.dns.server` | пусто (DNS-серверы системы) | DNS-сервер для проверок, например `1.1.1.1` |
| `checker.dns.timeout-ms` / `checker.dns.retries` | 2000 / 2 | Ожидание ответа DNS-сервера и число повторов (пауза удваивается при каждом) |
| `outbox.poll-interval-ms` / `outbox.batch-size` | 1000 / 100 | Публикация outbox в Kafka |
| `delivery.poll-interval-ms` | 2000 | Как часто воркер доставки берёт готовые строки очереди |
| `delivery.batch-size` | 20 | Сколько уведомлений берётся за раз |
| `delivery.max-attempts` | 10 | Попыток доставки до статуса `FAILED` |
| `delivery.initial-backoff-seconds` / `delivery.max-backoff-seconds` | 10 / 600 | Начальная и предельная пауза между попытками |
| `retention.check-result.days` / `batch-size` | 30 / 10000 | Срок хранения истории проверок и размер пачки удаления (`core-api`) |
| `retention.check-result.cron` | `0 15 3 * * *` | Когда запускается очистка истории проверок (ежедневно в 03:15) |
| `retention.delivery.sent-days` / `failed-days` | 30 / 90 | Срок хранения успешных и отменённых / неудачных доставок (`notification-service`) |
| `retention.delivery.cron` | `0 30 3 * * *` | Когда запускается очистка очереди доставки (ежедневно в 03:30) |
| `delivery.lease-seconds` | 120 | «Аренда» строки на время отправки (если воркер упал, строка вернётся в работу) |
| `notification.mail.from` (`MAIL_FROM`) | `no-reply@monitoring.local` | Адрес отправителя. Для настоящей почты замените на адрес своего домена |
| `notification.mail.web-base-url` (`WEB_UI_BASE_URL`) | `http://localhost:8083` | На этот адрес ведут ссылки в письмах |
| `notification.mail.verification-ttl-hours` | 24 | Срок действия ссылки подтверждения email |
| `notification.mail.resend-cooldown-seconds` | 60 | Пауза между письмами подтверждения |
| `telegram.bot-username` | `petrov_monitoring_bot` | Имя бота для ссылки привязки |

Переменные окружения:

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `TELEGRAM_BOT_TOKEN` | — | Токен бота. Без него приём сообщений бота и доставка в Telegram отключены. В K8s хранится в Secret `notification-service-telegram` |
| `SMTP_HOST` / `SMTP_PORT` | `localhost` / `1025` | SMTP-сервер (по умолчанию Mailpit) |
| `SMTP_USERNAME` / `SMTP_PASSWORD` | — | Учётные данные SMTP |
| `SMTP_AUTH` / `SMTP_STARTTLS` | `false` / `false` | Нужны ли вход и шифрование |
| `MAIL_FROM`, `WEB_UI_BASE_URL` | см. выше | Отправитель писем и адрес ссылок |

## Порты

| Что | Порт (внутри кластера) | NodePort (minikube) | Порт (через port-forward) |
|---|---|---|---|
| Postgres | 5432 | — | — |
| Keycloak | 8080 | 30080 | 8080 |
| Kafka (внутри кластера) | 9092 | — | — |
| Schema Registry | 8081 | — | — |
| Zipkin | 9411 | 30941 | 9411 |
| Prometheus | 9090 | 30090 | 9090 |
| Grafana | 3000 | 30000 | 3000 |
| Mailpit: SMTP / веб | 1025 / 8025 | 31025 / 30025 | 8025 |
| core-api | 8082 | — | 8082 |
| checker-worker | 8084 | 30084 | 8084 |
| notification-service | 8085 | 30085 | 8085 |
| web-ui | 8083 | 30083 | 8083 |
| api-gateway | 8080 | — | 8086 |

### Доступ через NodePort (без port-forward)

Компоненты, которым нужен прямой внешний доступ, публикуются через `NodePort`; внутренние API (`core-api` и `api-gateway`) остаются `ClusterIP`. Узнать IP minikube:

```powershell
minikube ip
# Пример вывода: 192.168.49.2
```

Затем открыть в браузере:

| Компонент | URL |
|---|---|
| web-ui | `http://<ip-minikube>:30083` |
| Keycloak | `http://<ip-minikube>:30080` (браузер резолвит `keycloak.localhost` только на localhost, поэтому для NodePort используйте IP minikube) |
| Grafana | `http://<ip-minikube>:30000` |
| Prometheus | `http://<ip-minikube>:30090` |
| Zipkin | `http://<ip-minikube>:30941` |
| Mailpit | `http://<ip-minikube>:30025` |
| checker-worker | `http://<ip-minikube>:30084/actuator/health` |
| notification-service | `http://<ip-minikube>:30085/actuator/health` |

> **Важно:** Keycloak внутри кластера настроен на `KC_HOSTNAME=http://keycloak.localhost:8080`, поэтому при входе через NodePort (`http://<ip>:30080`) браузер будет перенаправлен на `keycloak.localhost:8080`, который на Windows резолвится в `127.0.0.1` только если запущен `kubectl port-forward svc/keycloak 8080:8080`. Для полной работы входа через браузер рекомендуется оставить port-forward на Keycloak: `kubectl port-forward -n monitoring-platform svc/keycloak 8080:8080` и открывать `http://keycloak.localhost:8080`.

### Доступ через port-forward (скрипт)

Если предпочитаете `kubectl port-forward`, в репозитории есть скрипт, который запускает все пробросы разом:

```powershell
# Запуск всех port-forward в фоне
.\monitoring-platform\deploy\scripts\port-forward.ps1
```

После этого все компоненты доступны на `localhost` (см. таблицу портов выше, столбец «Через port-forward»).

Остановить все пробросы:

```powershell
Get-Process kubectl | Stop-Process -Force
```


## Структура репозитория

```
.
├── pom.xml                  родительский pom
├── Dockerfile               один на все сервисы (аргумент MODULE)
├── docker-compose.yml       локальный запуск через Docker Compose
├── deploy/
│   └── helm/
│       └── monitoring-platform/   Helm-чарт для Kubernetes
│           ├── Chart.yaml
│           ├── values.yaml
│           └── templates/
│               ├── _helpers.tpl
│               ├── postgres/
│               ├── kafka/
│               ├── keycloak/
│               ├── schema-registry/
│               ├── prometheus/
│               ├── grafana/
│               ├── zipkin/
│               ├── mailpit/
│               ├── coreapi/
│               ├── checkerworker/
│               ├── notificationservice/
│               └── webui/
│   └── scripts/
│       └── port-forward.ps1       запуск всех kubectl port-forward разом
├── infra/
│   ├── postgres-init/       создание баз данных
│   ├── keycloak/            realm-export.json
│   ├── prometheus/          prometheus.yml
│   └── grafana/             источники данных, дашборды, оповещения
├── common-events/           Avro-контракт
├── core-api/
├── checker-worker/
├── notification-service/
└── web-ui/
```

## Тесты

```powershell
mvn test -pl "!web-ui"
```

- **Unit-тесты** не требуют ни Docker, ни интернета: валидация адресов, форматирование сообщений,
  планировщик и воркер доставки (исходы, повторы, пауза), обработка команд бота, отправка почты и
  разбор её ошибок, HTTP- и SSL-проверки.
- **Интеграционные тесты** идут на настоящем Postgres в контейнере (Testcontainers) со схемой из
  миграций самих сервисов. `checker-worker`: захват задач (в том числе параллельными воркерами),
  порог неудач, outbox и его публикация. `notification-service`: очередь доставки (идемпотентность,
  аренда, порядок, параллельные воркеры), сквозной путь «планировщик → воркер», модель каналов,
  подтверждение email. Без Docker эти тесты пропускаются; с переменной окружения
  `REQUIRE_DOCKER=true` отсутствие Docker считается ошибкой (так настроен CI).
- `web-ui`: unit-тесты клиентов API (с подставным сервером), получения токена и проверки адреса в форме; они не требуют ни браузера, ни Docker. Сборка модуля запускает `npm install` (фронтенд Vaadin), поэтому в CI он пока не включён. Тестов экранов и сквозных тестов в браузере пока нет.

## Типичные проблемы

- **Порт занят** (5432, 8081, 8080): измените публикуемый порт в `docker-compose.yml` и URL в `application.yml`.
- **`docker compose down -v` удаляет данные ВСЕХ сервисов**, а не одного: том Postgres общий.
  После него realm Keycloak и базы пересоздаются автоматически, пользователи и мониторы — нет.
- **Realm не обновился после правки `realm-export.json`**: импорт срабатывает только на пустой БД Keycloak.
- **`Account is not fully set up` при входе**: у пользователя в Keycloak должны быть заполнены имя и фамилия.
- **Ошибка в `*.sh` на Windows**: проверьте, что в файле переводы строк LF (за это отвечает `.gitattributes`).
- **`Name for argument of type ... not specified`** в контроллере: не включён флаг `-parameters`
  (`maven.compiler.parameters` в корневом `pom.xml`) либо IDE собрала модуль без него.
- **Алерты не приходят**: проверьте, что канал подключён под тем же пользователем, которому принадлежит
  монитор, переключатель включён, а для Telegram `TELEGRAM_BOT_TOKEN` передан процессу
  `notification-service` (в K8s — через Secret `notification-service-telegram`). Статус доставки виден в таблице `notification_delivery`.
- **Письма не приходят в настоящую почту**: по умолчанию они остаются в Mailpit (http://localhost:8025).
- **Ссылка из письма ведёт не туда**: задайте `WEB_UI_BASE_URL`.
- **Тесты падают с `Could not find a valid Docker environment` или `client version 1.32 is too old`**:
  Docker 29+ поднял минимальную версию API, нужен Testcontainers 1.21.4 или новее
  (проверьте импорт `testcontainers-bom` в корневом `pom.xml`: он должен стоять до `spring-boot-dependencies`).
- **Интеграционные тесты показывают `Skipped`**: Docker не найден.
- **В CI ошибка `Could not find the selected project in the reactor`**: в рабочем каталоге нет корневого `pom.xml`;
  проверьте `working-directory` в `ci.yml`.
- **Grafana не стартует после правки оповещений**: смотрите `docker logs monitoring-grafana`; формат файлов
  правил зависит от версии Grafana.
- **`web-ui` на запросе метрик возвращает HTML**: в `pom.xml` нет `micrometer-registry-prometheus`.

## Известные ограничения

- В интерфейсе нет истории доставок: данные есть в таблице `notification_delivery`, но не показаны.
- Email: поддерживаются только адреса из ASCII-символов, письма — простой текст без оформления.
  Работа с настоящим SMTP-сервером не проверялась, разработка идёт на Mailpit.
- SSL проверяется только на порту 443, дата истечения в интерфейсе не показывается; предупреждение об
  истечении приходит один раз при переходе, повторных напоминаний (за 7, 3, 1 день) нет.
- DNS-проверка использует DNS-серверы системы (или `checker.dns.server`) и не проверяет DNSSEC. Тип записи и
  ожидаемое значение записываются в одну строку цели; если появятся другие параметры, лучше завести
  отдельное поле настроек. Результат зависит от того, откуда выполняется проверка (DNS-кэши, split-horizon).
- Время в уведомлениях — в UTC.
- Правило оповещения «Проверки не выполняются» предполагает, что интервал мониторов меньше 20 минут.
  Пороги остальных правил подобраны по смыслу и требуют подстройки на реальной нагрузке.
- Оповещения живут внутри Grafana: если упадёт она сама, никто об этом не узнает.
- Отправка в Telegram не повторяется для постоянных сбоев; для канала это означает, что пользователю
  нужно подключить его заново.
- В `web-ui` нет аккуратного перехода на повторный вход при истечении сессии Keycloak;
  он покрыт только unit-тестами клиентов и проверки адреса и не собирается в CI.
- В Kubernetes-развёртывании все сервисы имеют тип `ClusterIP`, поэтому для доступа из браузера
  нужен `kubectl port-forward` (см. раздел «Доступ к компонентам из браузера»).

## Работа с Git

- `main` — всегда собирающаяся рабочая версия. Напрямую в неё не коммитим.
- Каждое изменение — в своей ветке `feature/<что-делаем>`, `fix/<что-чиним>`, `test/<что-тестируем>`
  или `docs/<что-описываем>`, затем Pull Request в `main`.
- Сообщения коммитов в стиле Conventional Commits: `feat: ...`, `fix: ...`, `test: ...`, `docs: ...`,
  `refactor: ...`, `chore: ...`.
- Один PR — одна законченная мысль.

## Учётные данные для разработки

Всё ниже предназначено **только для локальной разработки** и лежит в репозитории осознанно.
В реальном проекте такие значения в git не хранят.

- Keycloak Admin Console: `admin` / `admin`, realm `monitoring-platform`
- Тестовый пользователь: `testuser` / `test1234`
- Grafana: `admin` / `admin` (http://localhost:3000)
- Клиенты (секреты в `infra/keycloak/realm-export.json`): `core-api-client`, `web-ui-client`, `web-ui-admin-client`

## Структура репозитория

```
.
├── pom.xml                  родительский pom
├── docker-compose.yml
├── infra/
│   ├── postgres-init/       создание баз данных
│   ├── keycloak/            realm-export.json
│   ├── prometheus/          prometheus.yml
│   └── grafana/             источники данных, дашборды, оповещения
├── common-events/           Avro-контракт
├── core-api/
├── checker-worker/
├── notification-service/
└── web-ui/
```

## Типичные проблемы

- **Порт занят** (5432, 8081, 8080): измените публикуемый порт в `docker-compose.yml` и URL в `application.yml`.
- **`docker compose down -v` удаляет данные ВСЕХ сервисов**, а не одного: том Postgres общий.
  После него realm Keycloak и базы пересоздаются автоматически, пользователи и мониторы — нет.
- **Realm не обновился после правки `realm-export.json`**: импорт срабатывает только на пустой БД Keycloak.
- **`Account is not fully set up` при входе**: у пользователя в Keycloak должны быть заполнены имя и фамилия.
- **Ошибка в `*.sh` на Windows**: проверьте, что в файле переводы строк LF (за это отвечает `.gitattributes`).
- **`Name for argument of type ... not specified`** в контроллере: не включён флаг `-parameters`
  (`maven.compiler.parameters` в корневом `pom.xml`) либо IDE собрала модуль без него.
- **Алерты не приходят**: проверьте, что канал подключён под тем же пользователем, которому принадлежит
  монитор, переключатель включён, а для Telegram `TELEGRAM_BOT_TOKEN` передан процессу
  `notification-service`. Статус доставки виден в таблице `notification_delivery`.
- **Письма не приходят в настоящую почту**: по умолчанию они остаются в Mailpit (http://localhost:8025).
- **Ссылка из письма ведёт не туда**: задайте `WEB_UI_BASE_URL`.
- **Тесты падают с `Could not find a valid Docker environment` или `client version 1.32 is too old`**:
  Docker 29+ поднял минимальную версию API, нужен Testcontainers 1.21.4 или новее
  (проверьте импорт `testcontainers-bom` в корневом `pom.xml`: он должен стоять до `spring-boot-dependencies`).
- **Интеграционные тесты показывают `Skipped`**: Docker не найден.
- **В CI ошибка `Could not find the selected project in the reactor`**: в рабочем каталоге нет корневого `pom.xml`;
  проверьте `working-directory` в `ci.yml`.
- **Grafana не стартует после правки оповещений**: смотрите `docker logs monitoring-grafana`; формат файлов
  правил зависит от версии Grafana.
- **`web-ui` на запросе метрик возвращает HTML**: в `pom.xml` нет `micrometer-registry-prometheus`.

## Известные ограничения

- В интерфейсе нет истории доставок: данные есть в таблице `notification_delivery`, но не показаны.
- Email: поддерживаются только адреса из ASCII-символов, письма — простой текст без оформления.
  Работа с настоящим SMTP-сервером не проверялась, разработка идёт на Mailpit.
- SSL проверяется только на порту 443, дата истечения в интерфейсе не показывается; предупреждение об
  истечении приходит один раз при переходе, повторных напоминаний (за 7, 3, 1 день) нет.
- DNS-проверка использует DNS-серверы системы (или `checker.dns.server`) и не проверяет DNSSEC. Тип записи и
  ожидаемое значение записываются в одну строку цели; если появятся другие параметры, лучше завести
  отдельное поле настроек. Результат зависит от того, откуда выполняется проверка (DNS-кэши, split-horizon).
- Время в уведомлениях — в UTC.
- Правило оповещения «Проверки не выполняются» предполагает, что интервал мониторов меньше 20 минут.
  Пороги остальных правил подобраны по смыслу и требуют подстройки на реальной нагрузке.
- Оповещения живут внутри Grafana: если упадёт она сама, никто об этом не узнает.
- Отправка в Telegram не повторяется для постоянных сбоев; для канала это означает, что пользователю
  нужно подключить его заново.
- В `web-ui` нет аккуратного перехода на повторный вход при истечении сессии Keycloak;
  он покрыт только unit-тестами клиентов и проверки адреса и не собирается в CI.

## Работа с Git

- `main` — всегда собирающаяся рабочая версия. Напрямую в неё не коммитим.
- Каждое изменение — в своей ветке `feature/<что-делаем>`, `fix/<что-чиним>`, `test/<что-тестируем>`
  или `docs/<что-описываем>`, затем Pull Request в `main`.
- Сообщения коммитов в стиле Conventional Commits: `feat: ...`, `fix: ...`, `test: ...`, `docs: ...`,
  `refactor: ...`, `chore: ...`.
- Один PR — одна законченная мысль.
