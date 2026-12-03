# Étape 1 : compilation (image avec Maven + JDK)
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app

# D'abord les POM seuls : Docker met en cache le téléchargement des dépendances
# tant que les POM ne changent pas (les builds suivants sont beaucoup plus rapides)
COPY pom.xml .
COPY fleet-management-service/pom.xml fleet-management-service/
RUN mvn -q -f fleet-management-service/pom.xml dependency:go-offline

# Ensuite le code, puis le jar
COPY fleet-management-service/src fleet-management-service/src
RUN mvn -q -f fleet-management-service/pom.xml package -DskipTests

# Étape 2 : exécution (image légère, JRE seulement, sans Maven ni code source)
FROM eclipse-temurin:21-jre
WORKDIR /app
# Agent OpenTelemetry (traces + métriques HTTP/JVM), sans changer le code du service.
# Inactif par défaut : activé par JAVA_TOOL_OPTIONS dans docker-compose.yml.
ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.10.0/opentelemetry-javaagent.jar /otel/opentelemetry-javaagent.jar
COPY --from=build /app/fleet-management-service/target/fleet-management-service-*.jar app.jar
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "app.jar"]
