# OSS Scanner sandbox image for Suramadu (audit only - not a distribution artifact).
# Network is available during this build and removed afterwards: everything Gradle,
# Node and the tests need is fetched here.
FROM eclipse-temurin:17-jdk AS jdk17
FROM eclipse-temurin:27-jdk AS jdk27
FROM eclipse-temurin:21-jdk

ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
      ca-certificates git python3 fontconfig fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/*

# Toolchains: 17 (conventions), 27 (suramadu-app-toolkit-java27), 21 runs Gradle
COPY --from=jdk17 /opt/java/openjdk /opt/jdk17
COPY --from=jdk27 /opt/java/openjdk /opt/jdk27
ENV GRADLE_TOOLCHAINS="-Porg.gradle.java.installations.paths=/opt/jdk17,/opt/jdk27 -Porg.gradle.java.installations.auto-download=false"

# scanner contract: checkout at /src
COPY . /src
WORKDIR /src
RUN chmod +x gradlew

# Build as CI does (downloads Gradle dist, Maven deps, Node 24 + npm packages into the image)
RUN ./gradlew clean assemble -x spotlessJava --no-daemon $GRADLE_TOOLCHAINS

# Warm the test classpath and run tests; failures must not abort the image
RUN ./gradlew test --no-daemon --continue $GRADLE_TOOLCHAINS \
    || echo "WARNING: gradle test reported failures"

# Offline from here on: agents should call
#   ./gradlew --offline <task> $GRADLE_TOOLCHAINS
