# Builds one Spring Boot module; context is the repository root.
FROM registry.access.redhat.com/ubi9/openjdk-25 AS build
ARG MODULE
USER root
WORKDIR /build
COPY . .
RUN mvn -B -ntp -Dmaven.repo.local=/tmp/m2 -DskipTests package -pl ${MODULE} -am \
 && cp ${MODULE}/target/*-SNAPSHOT.jar /app.jar

FROM registry.access.redhat.com/ubi9/openjdk-25-runtime
COPY --from=build /app.jar /deployments/app.jar
