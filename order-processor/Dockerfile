# Build: dependencias en una capa propia (cache) y luego el código.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY src/ src/
# Los tests corren fuera de la imagen (los IT necesitan Docker y ../contracts).
RUN ./mvnw -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/order-processor-*.jar extract --layers --launcher --destination /out

# Runtime: solo JRE, usuario sin privilegios y capas de Spring Boot (dependencias primero, cambian poco).
FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
COPY --from=build /out/dependencies/ ./
COPY --from=build /out/spring-boot-loader/ ./
COPY --from=build /out/snapshot-dependencies/ ./
COPY --from=build /out/application/ ./
USER app
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
