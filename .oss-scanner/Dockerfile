# OSS Scanner sandbox image for Suramadu (audit only - not a distribution artifact).
# Network is available during this build and removed afterwards: everything Gradle,
# Node and the tests need is fetched here.
#
# Base images are pinned to immutable digests (tag kept for readability).
# Refresh after upstream releases:
#   for t in 17 21 27; docker pull eclipse-temurin:$t-jdk-noble; end
#   docker inspect eclipse-temurin:<N>-jdk-noble --format='{{index .RepoDigests 0}}'
FROM eclipse-temurin:17-jdk-noble@sha256:1f007816337aa8825999d48a14f2891baee0a52fafe572c17d0b88ddb4163158 AS jdk17
FROM eclipse-temurin:27-jdk@sha256:aa7488aba88894cbf34bd8f278353741e7382aaa8e53599a21b74dde45bf5351 AS jdk27
FROM eclipse-temurin:21-jdk-noble@sha256:43151467884a80872f6b3683c08969a8d07188ce3d0c357da52bb7e931c350c1

# Fail RUN steps on any error in a pipeline
SHELL ["/bin/bash", "-eo", "pipefail", "-c"]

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
