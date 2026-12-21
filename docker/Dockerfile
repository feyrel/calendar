# Pinned Android build & test environment (non-root, reproducible)
FROM eclipse-temurin:17-jdk-noble@sha256:a509a85db01c94124e075109a33119a2e6a65428381cde1fe2cb234cda58eb67

ARG ANDROID_CMDLINE_TOOLS_BUILD=15859902
ARG ANDROID_COMPILE_SDK=35
ARG ANDROID_BUILD_TOOLS=35.0.0
ARG HOST_UID=1000
ARG HOST_GID=1000

ENV DEBIAN_FRONTEND=noninteractive \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_USER_HOME=/home/builder/.gradle \
    PATH="/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:${PATH}"

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        git \
        unzip \
    && rm -rf /var/lib/apt/lists/*

RUN mkdir -p "${ANDROID_HOME}/cmdline-tools" \
    && curl -fsSL "https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMDLINE_TOOLS_BUILD}_latest.zip" -o /tmp/cmdline-tools.zip \
    && unzip -q /tmp/cmdline-tools.zip -d "${ANDROID_HOME}/cmdline-tools" \
    && mv "${ANDROID_HOME}/cmdline-tools/cmdline-tools" "${ANDROID_HOME}/cmdline-tools/latest" \
    && rm -f /tmp/cmdline-tools.zip

RUN yes | sdkmanager --licenses >/dev/null \
    && sdkmanager \
        "platform-tools" \
        "platforms;android-${ANDROID_COMPILE_SDK}" \
        "build-tools;34.0.0" \
        "build-tools;${ANDROID_BUILD_TOOLS}"

# Map non-root builder user to host UID/GID so bind-mounted files stay host-writable
RUN existing_user="$(getent passwd "${HOST_UID}" | cut -d: -f1 || true)" \
    && if [ -n "${existing_user}" ]; then userdel -r "${existing_user}" 2>/dev/null || userdel "${existing_user}"; fi \
    && existing_group="$(getent group "${HOST_GID}" | cut -d: -f1 || true)" \
    && if [ -z "${existing_group}" ]; then groupadd -g "${HOST_GID}" builder; fi \
    && useradd -m -u "${HOST_UID}" -g "${HOST_GID}" -s /bin/bash builder \
    && mkdir -p /home/builder/.gradle /home/builder/.android /workspace \
    && chown -R "${HOST_UID}:${HOST_GID}" /home/builder /workspace "${ANDROID_HOME}"

USER builder
WORKDIR /workspace
