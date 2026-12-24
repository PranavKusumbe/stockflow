FROM eclipse-temurin:21-jre
COPY target/stockflow-*.jar /app.jar
USER 10001
ENTRYPOINT ["java","-jar","/app.jar"]
