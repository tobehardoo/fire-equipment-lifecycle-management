FROM eclipse-temurin:17-jre-alpine

RUN addgroup -S app && adduser -S -G app app

WORKDIR /app
COPY deploy/artifacts/*.jar /app/app.jar
RUN chown -R app:app /app

ENV TZ=Asia/Shanghai \
    JAVA_TOOL_OPTIONS="-Xms384m -Xmx384m -XX:MaxMetaspaceSize=160m -Xss512k -XX:+UseSerialGC -Duser.timezone=Asia/Shanghai -Dfile.encoding=UTF-8"

USER app
EXPOSE 18080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
