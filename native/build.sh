#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
revision=$(cat native/codex-revision)
target=${1:-aarch64-linux-android}
case "$target" in
    aarch64-linux-android) abi=arm64-v8a; target_key=AARCH64_LINUX_ANDROID ;;
    x86_64-linux-android) abi=x86_64; target_key=X86_64_LINUX_ANDROID ;;
    *) echo "Unknown Android target: $target" >&2; exit 2 ;;
esac
ndk=${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 28.2.13676358}
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="$toolchain:$PATH"
export CARGO_TARGET_DIR=${CARGO_TARGET_DIR:-"$root/.native-build/target"}
export CARGO_NET_GIT_FETCH_WITH_CLI=true
export "CARGO_TARGET_${target_key}_LINKER=$toolchain/${target}29-clang"
export "CARGO_TARGET_${target_key}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
export "CC_${target//-/_}=$toolchain/${target}29-clang"
export "CXX_${target//-/_}=$toolchain/${target}29-clang++"
export "AR_${target//-/_}=$toolchain/llvm-ar"
build="$root/.native-build"
mkdir -p "$build"
archive="$build/$revision.tar.gz"
if [[ ! -f "$archive" ]]; then
    curl --fail --silent --show-error --location --retry 3 \
        "https://codeload.github.com/openai/codex/tar.gz/$revision" -o "$archive.tmp"
    mv "$archive.tmp" "$archive"
fi
printf '%s  %s\n' "$(cat native/codex-source.sha256)" "$archive" | sha256sum --check
source_dir=$(mktemp -d "$build/src.XXXXXX")
trap 'rm -rf "$source_dir"' EXIT
tar -xf "$archive" --strip-components=1 -C "$source_dir"
for patch in "$root"/native/patches/*.patch; do patch --batch -d "$source_dir" -p1 < "$patch"; done
install -m 0644 "$root/native/android_chat.rs" "$source_dir/codex-rs/codex-api/src/endpoint/android_chat.rs"
cd "$source_dir/codex-rs"
cargo +1.98.0 build --locked --target "$target" --release -p codex-app-server --bin codex-app-server
destination="$root/app/src/main/jniLibs/$abi"
mkdir -p "$destination"
"$toolchain/llvm-strip" -o "$destination/libcodex_app_server.so" "$CARGO_TARGET_DIR/$target/release/codex-app-server"
"$toolchain/llvm-readelf" --file-header --program-headers --dynamic "$destination/libcodex_app_server.so"
