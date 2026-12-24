# syntax=docker/dockerfile:1.7

# Один Dockerfile для всех Java-модулей: какой собирать, задаёт аргумент MODULE.
# Контекст сборки: корень Maven-проекта (где лежит родительский pom.xml).
#
#   docker build --build-arg MODULE=core-api            --build-arg PORT=8082 -t monitoring/core-api:dev .
#   docker build --build-arg MODULE=checker-worker      --build-arg PORT=8084 -t monitoring/checker-worker:dev .
#   docker build --build-arg MODULE=notification-service --build-arg PORT=8085 -t monitoring/notification-service:dev .
#   docker build --build-arg MODULE=web-ui --build-arg PORT=8083 --build-arg MAVEN_ARGS=-Pproduction -t monitoring/web-ui:dev .
#   docker build --build-arg MODULE=api-gateway --build-arg PORT=8080 -t monitoring/api-gateway:dev .

# ---------- этап 1: сборка ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY . .

ARG MODULE
# Для web-ui: -Pproduction (боевая сборка фронтенда Vaadin вместо режима разработки)
ARG MAVEN_ARGS=""

# Кэши Maven и Vaadin живут между сборками (BuildKit): без них каждая сборка заново скачивала бы все
# зависимости и npm-пакеты. -am собирает и модули, от которых зависит сервис (common-events).
# Тесты не компилируются и не запускаются: их место в CI, а образ должен собираться быстро.
RUN --mount=type=cache,target=/root/.m2 \
    --mount=type=cache,target=/root/.vaadin \
    --mount=type=cache,target=/root/.npm \
    mvn -B -pl ${MODULE} -am -Dmaven.test.skip=true ${MAVEN_ARGS} package

# Без шага repackage Spring Boot получается обычный jar без точки входа, и контейнер не запустится.
# Проверяем это при сборке, чтобы ошибка была понятной, а не "no main manifest attribute" при запуске.
RUN test -n "$(ls ${MODULE}/target/*.jar.original 2>/dev/null)" || { \
      echo "ОШИБКА: в ${MODULE}/target нет *.jar.original: шаг repackage плагина spring-boot-maven-plugin не выполнился."; \
      echo "Добавьте execution с целью repackage (см. инструкцию) в pom.xml."; \
      exit 1; }

RUN mkdir -p /out && cp "$(ls ${MODULE}/target/*.jar | grep -v '\.original$' | head -n 1)" /out/app.jar

# ---------- этап 2: образ для запуска ----------
FROM eclipse-temurin:21-jre AS runtime

ARG PORT
# Для API Gateway Compose healthcheck использует curl; остальные образы его не устанавливают.
ARG INSTALL_CURL=false

# Процесс работает не от root: уязвимость в приложении не даёт сразу полный доступ к контейнеру
RUN groupadd --system --gid 10001 app \
 && useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin app \
 && if [ "$INSTALL_CURL" = "true" ]; then apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*; fi

WORKDIR /app
COPY --from=build /out/app.jar /app/app.jar
USER 10001:10001

# MaxRAMPercentage: JVM берёт долю памяти КОНТЕЙНЕРА (по умолчанию 25%), а не всей машины.
# ExitOnOutOfMemoryError: при нехватке памяти процесс завершается и его перезапускает Docker,
# а не остаётся "полуживым". Параметры переопределяются переменной JAVA_OPTS.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

EXPOSE ${PORT}

# exec: Java становится главным процессом (PID 1) и получает сигнал остановки от Docker напрямую,
# поэтому Spring успевает завершиться аккуратно
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
