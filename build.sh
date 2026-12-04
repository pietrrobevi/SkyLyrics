#!/usr/bin/env sh
# Builds Sky Lyrics. Needs JDK 25 or newer to run the build (Loom 1.18 needs it); the jar itself runs on Java 21, like Minecraft 1.21.11.
# Usage: ./build.sh            -> build/libs/skylyrics-<version>.jar (with MP3 support)
#        ./build.sh nomp3      -> same, without the bundled JLayer MP3 decoder
#        ./build.sh test       -> run the tests only
set -e
cd "$(dirname "$0")"
chmod +x ./gradlew 2>/dev/null || true
case "$1" in
  nomp3) ./gradlew clean build -Pwith_mp3=false ;;
  test)  ./gradlew test ;;
  *)     ./gradlew clean build ;;
esac
echo
echo "Done. The mod jar is in build/libs/ (use the one without -sources)."
