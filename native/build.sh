#!/usr/bin/env bash
# Builds lib/armeabi-v7a/libhodinyvosk.so (JNI bridge to Vosk) with plain clang + lld, no NDK needed.
# libvosk.so comes from https://github.com/alphacep/vosk-api/releases/download/v0.3.45/vosk-android-0.3.45.zip
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p stub && : > stub/stdio.h
JDK=/usr/lib/jvm/default-java/include
clang --target=armv7a-linux-androideabi23 -march=armv7-a -mfloat-abi=softfp -mthumb -O2 -fPIC -shared \
  -nostdlib -nostdlibinc -fno-stack-protector -fno-builtin -Istub -I$JDK -I$JDK/linux -I. voskjni.c \
  -fuse-ld=lld -Wl,-soname,libhodinyvosk.so -Wl,--no-undefined -Wl,-z,noexecstack \
  -L../lib/armeabi-v7a -lvosk -o ../lib/armeabi-v7a/libhodinyvosk.so
echo "OK: lib/armeabi-v7a/libhodinyvosk.so"
