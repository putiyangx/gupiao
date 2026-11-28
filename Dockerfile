FROM gradle:9.3.1-jdk21 AS build
WORKDIR /home/gradle/project
COPY --chown=gradle:gradle backend backend
COPY --chown=gradle:gradle shared shared
USER gradle
RUN gradle --no-daemon -p backend test installDist

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 terminal && useradd --uid 10001 --gid terminal --no-create-home terminal \
    && mkdir -p /data && chown terminal:terminal /data
COPY --from=build /home/gradle/project/backend/build/install/ashare-server/ /opt/terminal/
USER terminal
ENV DB_PATH=/data/terminal.db PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=4s --start-period=20s CMD curl --fail --silent http://127.0.0.1:8080/healthz || exit 1
ENTRYPOINT ["/opt/terminal/bin/ashare-server"]
