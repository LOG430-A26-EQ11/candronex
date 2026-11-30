# Un conteneur : MCP sur 8090 et 8443, REST sur 8091.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/* \
    && arch="$(dpkg --print-architecture)" \
    && case "$arch" in amd64) darch=x86_64 ;; arm64) darch=aarch64 ;; *) echo "architecture $arch" && exit 1 ;; esac \
    && curl -fsSL -o /tmp/docker.tgz \
        "https://download.docker.com/linux/static/stable/${darch}/docker-27.5.1.tgz" \
    && tar -xzf /tmp/docker.tgz -C /tmp \
    && mv /tmp/docker/docker /usr/local/bin/docker \
    && rm -rf /tmp/docker /tmp/docker.tgz

WORKDIR /app
COPY --from=build /src/target/candronex-open5gs-slices-0.1.0.jar app.jar
EXPOSE 8090 8091 8443
ENTRYPOINT ["java", "-jar", "app.jar"]
