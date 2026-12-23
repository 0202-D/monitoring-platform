# Установка API Gateway в Monitoring Platform

Архив содержит модуль `api-gateway` и минимальные изменения интеграции с существующим проектом.

## Как перенести файлы

1. Распакуйте архив **в корень Maven-проекта** — в каталог, где находятся корневой `pom.xml` и `docker-compose.yml`.
2. Согласитесь на замену файлов с теми же путями.
3. Откройте/обновите Maven-проект в IntelliJ IDEA.

Архив намеренно не содержит остальные модули, базы данных, `.idea`, `.git`, Docker volumes и локальные пользовательские данные.

## Что входит в архив

- `api-gateway/` — приложение, конфигурации и тесты.
- `pom.xml` — подключение Spring Cloud BOM 2023.0.3, совместимого со Spring Boot 3.3.4.
- `Dockerfile`, `docker-compose.yml` — сборка и профиль Gateway; обычный `docker compose up -d` по-прежнему запускает только инфраструктуру.
- `infra/prometheus/prometheus.yml` — scrape target Gateway.
- `deploy/helm/monitoring-platform/` — values, Deployment и ClusterIP Service Gateway, scrape target в существующем Helm chart; Service `core-api` переведён с NodePort на ClusterIP, чтобы REST API не обходил Gateway. Внутренние вызовы web-ui продолжают работать по DNS `core-api`, а локальный port-forward для диагностики сохранён.
- `README.md` — описание архитектуры и запуска.

## Локальный запуск

Из корня Maven-проекта:

```bash
mvn -pl api-gateway test
mvn -pl api-gateway spring-boot:run
```

По умолчанию ожидаются Core API на `localhost:8082`, Keycloak на `localhost:8180`, Zipkin на `localhost:9411`. Gateway слушает `localhost:8080`.

Если issuer в access token отличается от значения по умолчанию, задайте `KEYCLOAK_ISSUER_URI` точно равным claim `iss`. При обычном запуске на хосте `KEYCLOAK_JWKS_URI` можно не задавать: используется OIDC Discovery. В Docker/Kubernetes можно указать внутренний JWKS URL, сохранив внешний issuer:

```text
KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/monitoring-platform
KEYCLOAK_JWKS_URI=http://keycloak:8080/realms/monitoring-platform/protocol/openid-connect/certs
```

Не заменяйте issuer на внутреннее DNS-имя, если именно такой issuer не содержится в токене.

## Docker Compose

Текущий Compose-файл запускает инфраструктуру, а Java-модули в обычном сценарии запускаются из IDE. Поэтому Gateway добавлен в отдельный профиль:

```bash
docker compose up -d
docker compose --profile gateway up -d api-gateway
```

В этом сценарии Gateway-контейнер обращается к Core API на хосте через `host.docker.internal:8082`. Для другого расположения Core API задайте `CORE_API_URL`. Профиль не контейнеризует остальные Java-модули.

## Kubernetes / Helm

Перед установкой соберите и загрузите образ в доступный кластеру registry или локальный registry minikube:

```bash
docker build --build-arg MODULE=api-gateway --build-arg PORT=8080 -t monitoring/api-gateway:v2 .
helm lint deploy/helm/monitoring-platform
helm template monitoring-platform deploy/helm/monitoring-platform
```

Настройки Gateway находятся в `apiGateway` секции `deploy/helm/monitoring-platform/values.yaml`. Сервис по умолчанию `ClusterIP`; внешний ingress/load balancer намеренно не создаётся.

## Проверки и известные границы

- JWT проверяется стандартным Spring Security Resource Server. Без `KEYCLOAK_JWKS_URI` применяется OIDC Discovery; при заданном внутреннем JWKS URL валидируется подпись по полученным ключам и точный issuer claim.
- Gateway маршрутизирует только `/api/**` в Core API и сохраняет `/api` prefix. Вызовы Vaadin `web-ui` к Core API и Notification Service не перенаправляются через Gateway: это существующие server-to-server вызовы, которые остаются без изменений.
- Rate limit — локальный token bucket на один экземпляр Gateway, без Redis и без глобальной координации между репликами.
- Liveness не зависит от Core API/Keycloak; readiness — стандартная Spring Boot probe готовности самого приложения.
- В среде подготовки архива Maven, Docker CLI и Helm CLI отсутствовали. XML и YAML файлы прошли синтаксический разбор, но Maven tests/build, `docker compose config`, `helm lint` и `helm template` здесь не запускались. Не считайте их пройденными до выполнения локально.
