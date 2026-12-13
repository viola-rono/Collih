FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY . .
RUN chmod +x ./gradlew && ./gradlew -p backend installDist --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /workspace/backend/build/install/telefam-backend/ /app/
ENV PORT=8080
EXPOSE 8080
CMD ["/app/bin/telefam-backend"]
