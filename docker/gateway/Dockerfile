# syntax=docker/dockerfile:1.7
#
# MegaMek dedicated server + web gateway (spectator spike), headless, on a JRE.
#
# MegaMek is a Gradle composite build: settings.gradle includes the sibling ../mm-data repository (the game data).
# The fork is the build context; mm-data is passed as a second, named build context, and only the slice the slim
# server needs is copied out of it (a handful of unit files, a few board packs, names, plus mm-data's build files so
# the composite build can configure).
#
# Build (from the root of this repository, with mm-data checked out next to it):
#   docker build -f docker/gateway/Dockerfile --build-context mmdata=../mm-data -t megamek-gateway .
# Run (self-playing bot duel, restarted after every game):
#   docker run --rm -p 2346:2346 -p 8080:8080 megamek-gateway
#   open http://localhost:8080/
# Run an empty dedicated server with the gateway (Java clients connect on 2346 and host a game):
#   docker run --rm -p 2346:2346 -p 8080:8080 megamek-gateway -port 2346
#
# Requires BuildKit (the default builder since Docker 23) for --build-context.

FROM eclipse-temurin:21-jdk AS build

# --- mm-data: build files (for the composite build) and the trimmed data slice ---
COPY --from=mmdata build.gradle.kts settings.gradle.kts gradle.properties /src/mm-data/
COPY --from=mmdata gradle /src/mm-data/gradle
COPY --from=mmdata config /src/mm-data/config
COPY --from=mmdata data/mekfiles/meks/3039u /src/mm-data/data/mekfiles/meks/3039u
COPY --from=mmdata data/mekfiles/*.txt data/mekfiles/*.xml /src/mm-data/data/mekfiles/
COPY --from=mmdata ["data/boards/AGoAC Maps", "/src/mm-data/data/boards/AGoAC Maps"]
COPY --from=mmdata ["data/boards/Solaris VII Maps", "/src/mm-data/data/boards/Solaris VII Maps"]
COPY --from=mmdata data/boards/solaris /src/mm-data/data/boards/solaris
COPY --from=mmdata data/names /src/mm-data/data/names

# --- the fork (filtered by Dockerfile.dockerignore) ---
COPY . /src/megamek
WORKDIR /src/megamek

RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon :megamek:gatewayServerDist -PgatewayMmData=/src/mm-data

FROM eclipse-temurin:21-jre

RUN groupadd --system megamek \
    && useradd --system --gid megamek --home-dir /opt/megamek --no-create-home megamek \
    && mkdir -p /opt/megamek \
    && chown megamek:megamek /opt/megamek

WORKDIR /opt/megamek
COPY --from=build --chown=megamek:megamek /src/megamek/megamek/build/gateway-server/ /opt/megamek/

USER megamek

# 2346: MegaMek's native client protocol (Java clients). 8080: web gateway (spectator page, /ws, /state, /health).
EXPOSE 2346 8080

# MegaMek writes logs/, savegames/ and mmconf/ relative to the working directory.
VOLUME ["/opt/megamek/logs"]

ENTRYPOINT ["java", "-Djava.awt.headless=true", "-XX:MaxRAMPercentage=75", \
            "--add-opens", "java.base/java.util=ALL-UNNAMED", \
            "--add-opens", "java.base/java.util.concurrent=ALL-UNNAMED", \
            "-jar", "MegaMekServer.jar"]
CMD ["--scenario", "scenarios/GatewaySpikeDuel.mms", "--bots", "--loop", "--pace", "1500", \
     "-port", "2346", "--ws-port", "8080"]
