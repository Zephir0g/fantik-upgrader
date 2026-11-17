# Образ для хостинга (Render, Koyeb, Fly.io и любой другой, который умеет собирать Dockerfile).
# Локально Docker не нужен: достаточно `gradlew bootRun`.

# ---------- сборка ----------
FROM eclipse-temurin:17-jdk AS build
WORKDIR /app

# Сначала только то, что нужно для скачивания зависимостей: этот слой кэшируется,
# пока не изменится build.gradle.kts
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN sh gradlew --no-daemon --quiet dependencies > /dev/null

COPY src src
# Тесты гоняет CI (.github/workflows/ci.yml), здесь только сборка jar
RUN sh gradlew --no-daemon bootJar -x test

# ---------- запуск ----------
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/build/libs/*.jar app.jar

# Бесплатные тарифы дают около 512 МБ памяти: куче отдаём 60%, остальное — метаданным и потокам JVM
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC" \
    FANTIK_TEMPLATE_CACHE=true

# Порт задаёт хостинг через переменную PORT; локально — 8080
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
