FROM eclipse-temurin:17-jre

WORKDIR /app

ARG JAR_FILE=build/libs/app.jar

ENV SERVER_PORT=8080

COPY ${JAR_FILE} app.jar

ENTRYPOINT ["java", "-jar", "app.jar"]
