# JDK 17 and the Android SDK pieces the two apps need, so the host needs only Docker.
FROM eclipse-temurin:17-jdk

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_USER_HOME=/gradle \
    HOME=/gradle \
    ANDROID_USER_HOME=/gradle/.android

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl unzip \
    && rm -rf /var/lib/apt/lists/*

# sdkmanager only works from cmdline-tools/latest.
RUN mkdir -p "$ANDROID_HOME/cmdline-tools" \
    && curl -fsSL -o /tmp/tools.zip \
       https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip \
    && unzip -q /tmp/tools.zip -d "$ANDROID_HOME/cmdline-tools" \
    && mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest" \
    && rm /tmp/tools.zip

RUN yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses > /dev/null \
    && "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install \
       "platform-tools" "platforms;android-34" "build-tools;34.0.0" \
    && chmod -R a+rX "$ANDROID_HOME"

# The build runs as the caller's user, with the Gradle home and the debug signing key in a volume
# mounted here. sdkmanager left a root-owned .android behind (HOME is /gradle), so start again.
RUN rm -rf /gradle && mkdir -p /gradle/.android && chmod -R 777 /gradle
