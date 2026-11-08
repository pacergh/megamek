#!/usr/bin/env bash
# Starts the slim MegaMek server + web gateway (MegaMekServer.jar) from this distribution directory, wherever it is
# called from. The engine reads data/, mmconf/ and logs/ relative to its working directory, and the Solaris VII
# campaign manager's local orchestrator starts its command in the bout's own work directory. So the scenario paths
# are made absolute first, then the script moves here. All arguments go to the gateway (see GatewayMain).
#
#   JAVA                     the java executable (default: java on the PATH)
#   MEGAMEK_SERVER_JVM_OPTS  JVM options (default: -Xmx1g)
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
args=()
absolute_next=false
for arg in "$@"; do
    if $absolute_next; then
        case "$arg" in
            /*) ;;
            *) arg="$PWD/$arg" ;;
        esac
        absolute_next=false
    else
        case "$arg" in
            --scenario | --scenario-input) absolute_next=true ;;
        esac
    fi
    args+=("$arg")
done

cd "$here"
# shellcheck disable=SC2086 # the JVM options are meant to split
exec "${JAVA:-java}" -Djava.awt.headless=true ${MEGAMEK_SERVER_JVM_OPTS:--Xmx1g} -jar MegaMekServer.jar \
    ${args[@]+"${args[@]}"}
