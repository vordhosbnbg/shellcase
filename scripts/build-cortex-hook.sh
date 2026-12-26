#!/usr/bin/env bash
# Build the Ubuntu hook and device clients with the NDK's LLVM tools and the
# same glibc and headers that Shellcase installs in the guest.
set -euo pipefail

ndk=$1
assets=$2
output=$3
clients=$4
scripts=$(cd "$(dirname "$0")" && pwd)
cortex=$scripts/../vendor/cortex
cpp=$cortex/app/src/main/cpp
tools=("$ndk"/toolchains/llvm/prebuilt/*/bin)
llvm=${tools[0]}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

lib=usr/lib/aarch64-linux-gnu
tar -xf "$assets/devpkgs-arm64.tar" -C "$work" usr/include "$lib/libc_nonshared.a" "$lib/Scrt1.o"
tar --zstd -xf "$assets/bootstrap-arm64.tar.zst" -C "$work" "$lib/libc.so.6"

# build-gosys prefers a host cross-GCC when present. Give it only the pinned
# LLVM tools and its shell utilities so the generated code is reproducible.
mkdir -p "$work/bin" "$work/gosys"
for tool in bash dirname mktemp rm grep awk head tail stat od sed mv tr; do
    ln -s "$(command -v "$tool")" "$work/bin/$tool"
done
PATH="$llvm:$work/bin" bash "$cortex/scripts/build-gosys.sh" "$work/gosys/gosys_blob.h"

# Patch only the temporary source tree. Cortex 1.40.1's larger Go handler
# needs the appended-segment fallback even when GNU_STACK precedes a LOAD.
cp "$cpp/cortex-hook.c" "$cpp"/*.h "$work/"
cp -R "$cpp/hook" "$work/"
git -C "$work" apply -p5 "$scripts/patches/cortex-go-stack.patch"
builtins=$("$llvm/clang" --target=aarch64-linux-android29 --print-libgcc-file-name)
"$llvm/clang" --target=aarch64-linux-gnu --sysroot="$work" -fuse-ld=lld \
    -std=gnu11 -shared -fPIC -O3 -fno-delete-null-pointer-checks -mno-outline-atomics \
    -Wno-pointer-bool-conversion -Wno-tautological-pointer-compare -I"$cpp" \
    -Wl,-z,max-page-size=16384 -Wl,-Bsymbolic-functions -Wl,-z,defs -nostdlib \
    -o "$work/hook.so" "$work/cortex-hook.c" "$work/$lib/libc_nonshared.a" \
    "$work/$lib/libc.so.6" "$builtins"

# Cortex can also compile without Go support. Require the embedded syscall handler.
"$llvm/llvm-nm" "$work/hook.so" | grep -w gosys_blob >/dev/null
mkdir -p "$(dirname "$output")"
mv "$work/hook.so" "$output"

for client in shellcase-usb shellcase-bt shellcase-wifi shellcase-cell shellcase-nfc shellcase-gps shellcase-sensors shellcase-camera shellcase-mic shellcase-access shellcase-open; do
    "$llvm/clang" --target=aarch64-linux-gnu --sysroot="$work" -fuse-ld=lld \
        -std=gnu11 -Wall -Wextra -Werror -O2 -fPIE -pie -nostdlib -mno-outline-atomics \
        -Wl,-z,max-page-size=16384 -Wl,--dynamic-linker=/lib/ld-linux-aarch64.so.1 \
        "$work/$lib/Scrt1.o" "$clients/$client.c" "$work/$lib/libc_nonshared.a" \
        "$work/$lib/libc.so.6" "$builtins" -o "$(dirname "$output")/$client"
done
