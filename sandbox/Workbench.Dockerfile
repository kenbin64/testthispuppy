FROM eclipse-temurin:21-jre
WORKDIR /opt/testthispuppy
COPY classes ./classes
COPY lib ./lib
RUN mkdir /data && chown 10001:10001 /data
USER 10001:10001
EXPOSE 7780
ENTRYPOINT ["java", "-cp", "/opt/testthispuppy/classes:/opt/testthispuppy/lib/*", "com.testthispuppy.PuppyRun"]
CMD ["evidence", "--container-bind", "--port", "7780", "--db", "/data/evidence"]
