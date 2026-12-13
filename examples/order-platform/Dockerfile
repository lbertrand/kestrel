FROM amazoncorretto:25-alpine
ARG SERVICE
WORKDIR /app
COPY ${SERVICE}/target/${SERVICE}-*-all.jar app.jar
RUN apk add --no-cache curl
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "-jar", "/app/app.jar"]
