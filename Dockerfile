# Uma imagem por módulo:
#   docker build --build-arg MODULE=catalog-service -t catalog-service .
#   docker build --build-arg MODULE=order-service   -t order-service .
#   docker build --build-arg MODULE=chaos-lab       -t chaos-lab .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY catalog-service/pom.xml catalog-service/
COPY order-service/pom.xml order-service/
COPY chaos-lab/pom.xml chaos-lab/
RUN ./mvnw -q -B dependency:go-offline -DexcludeReactor=true
COPY catalog-service/src catalog-service/src
COPY order-service/src order-service/src
COPY chaos-lab/src chaos-lab/src
ARG MODULE
RUN test -n "$MODULE" && ./mvnw -q -B -o -pl "$MODULE" -DskipTests package

FROM eclipse-temurin:25-jre
ARG MODULE
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}.jar app.jar
USER 10001
# A JVM usa até 75 % da memória do container (a réplica de 1 GB fica com ~750 MB de heap).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
