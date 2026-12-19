#!/usr/bin/env bash
# Build one of the apps in Docker (no JDK or Android SDK needed on this computer) and install it.
# Usage: ./build-and-install.sh <ask-app|support-app> [adb serial or 100.x.y.z:5555]
#   SKIP_INSTALL=1   build only
#   IMAGE, GRADLE_VOLUME   another build image or Gradle volume (or set them in build.local.env)
set -euo pipefail
cd "$(dirname "$0")"
[ -f build.local.env ] && . ./build.local.env
APP="${1:-}"
APP="${APP%/}"
if [ -z "$APP" ] || [ ! -f "$APP/settings.gradle" ]; then
  echo "Usage: $0 <ask-app|support-app> [adb serial]" >&2
  exit 1
fi
IMAGE="${IMAGE:-tvbox-android-build}"
# The debug signing key is kept in this volume. Lose it and the next build cannot be installed
# over the app already on the box (uninstall the app first, then install).
GRADLE_VOLUME="${GRADLE_VOLUME:-tvbox-gradle}"

if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  echo "Building the $IMAGE image (once, a few minutes)…"
  docker build --platform linux/amd64 -t "$IMAGE" docker
fi
docker run --rm --platform linux/amd64 --user "$(id -u):$(id -g)" \
  -v "$PWD/$APP:/repo" -v "$GRADLE_VOLUME:/gradle" -w /repo \
  -e ANDROID_USER_HOME=/gradle/.android "$IMAGE" \
  sh ./gradlew --no-daemon --console=plain -q assembleRelease
APK="$APP/app/build/outputs/apk/release/app-release.apk"
echo "Built $APK"
[ -n "${SKIP_INSTALL:-}" ] || adb ${2:+-s "$2"} install -r "$APK"
