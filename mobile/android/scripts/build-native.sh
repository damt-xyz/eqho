#!/usr/bin/env bash
# Cross-compile whisper.cpp v1.8.4 + eqho-mobile-ffi (UniFFI) for Android with
# 16 KB ELF page-size alignment (-Wl,-z,max-page-size=16384), dynamic GGML
# backend dispatch (GGML_BACKEND_DL + ARMv8 CPU variants + optional Vulkan GPU
# on arm64-v8a), generate Kotlin UniFFI bindings, and verify ELF alignment &
# unversioned SONAMEs.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"

if [[ -d "$HOME/.cargo/bin" ]]; then
  export PATH="$HOME/.cargo/bin:$PATH"
fi

ABIS_CSV="arm64-v8a"
OUT_JNI_DIR="$REPO_ROOT/mobile/android/app/src/main/jniLibs"
OUT_KOTLIN_DIR="$REPO_ROOT/mobile/android/app/src/main/java"
WHISPER_SRC="${WHISPER_SRC_DIR:-$HOME/.cache/eqho-android/whisper.cpp-v1.8.4}"
BUILD_ROOT="${EQHO_ANDROID_BUILD_ROOT:-$HOME/.cache/eqho-android/native-build}"
SKIP_BINDGEN=0
VULKAN_ENABLED=1
SHERPA_ENABLED=1
SHERPA_SRC=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --abis)
      ABIS_CSV="${2:?missing value for --abis}"
      shift 2
      ;;
    --out-jni-dir)
      OUT_JNI_DIR="${2:?missing value for --out-jni-dir}"
      shift 2
      ;;
    --out-kotlin-dir)
      OUT_KOTLIN_DIR="${2:?missing value for --out-kotlin-dir}"
      shift 2
      ;;
    --whisper-src)
      WHISPER_SRC="${2:?missing value for --whisper-src}"
      shift 2
      ;;
    --build-root)
      BUILD_ROOT="${2:?missing value for --build-root}"
      shift 2
      ;;
    --skip-bindgen)
      SKIP_BINDGEN=1
      shift
      ;;
    --no-vulkan)
      VULKAN_ENABLED=0
      shift
      ;;
    --sherpa-src)
      SHERPA_SRC="${2:?missing value for --sherpa-src}"
      shift 2
      ;;
    --no-sherpa)
      SHERPA_ENABLED=0
      shift
      ;;
    -h|--help)
      cat <<EOF
Usage: $(basename "$0") [options]
  --abis <csv>             Comma-separated ABIs: arm64-v8a,x86_64 (default: arm64-v8a)
  --out-jni-dir <dir>      Output jniLibs directory (default: mobile/android/app/src/main/jniLibs)
  --out-kotlin-dir <dir>   Output Kotlin bindings directory (default: mobile/android/app/src/main/java)
  --whisper-src <dir>      whisper.cpp v1.8.4 checkout path
  --build-root <dir>       Scratch CMake & Cargo target directory (keep off /mnt/d!)
  --skip-bindgen           Skip UniFFI Kotlin binding generation
  --no-vulkan              Disable the Vulkan GPU backend (default: enabled on arm64-v8a)
  --no-sherpa              Do not fetch/package the sherpa-onnx runtime (libsherpa-onnx-jni.so,
                           libonnxruntime.so); the app then hides the sherpa speech models.
  --sherpa-src <dir>       Build libsherpa-onnx-jni.so from this sherpa-onnx v2.0.4 checkout
                           instead of downloading the release. F-Droid builds use this.
EOF
      exit 0
      ;;
    *)
      echo "ERROR: Unknown argument: $1" >&2
      exit 2
      ;;
  esac
done

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"

discover_ndk() {
  if [[ -n "${ANDROID_NDK_HOME:-}" && -d "$ANDROID_NDK_HOME" ]]; then
    echo "$ANDROID_NDK_HOME"
    return 0
  fi
  if [[ -n "${ANDROID_NDK_ROOT:-}" && -d "$ANDROID_NDK_ROOT" ]]; then
    echo "$ANDROID_NDK_ROOT"
    return 0
  fi
  if [[ -d "$SDK_ROOT/ndk" ]]; then
    local latest
    latest="$(find "$SDK_ROOT/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
    if [[ -n "$latest" ]]; then
      echo "$latest"
      return 0
    fi
  fi
  return 1
}

find_sdk_tool() {
  local tool="$1"
  if command -v "$tool" >/dev/null 2>&1; then
    command -v "$tool"
    return 0
  fi
  if [[ -d "$SDK_ROOT/cmake" ]]; then
    local found
    found="$(find "$SDK_ROOT/cmake" -path "*/bin/$tool" -type f | sort -V | tail -n 1)"
    if [[ -n "$found" && -x "$found" ]]; then
      echo "$found"
      return 0
    fi
  fi
  return 1
}

ANDROID_NDK_HOME="$(discover_ndk || true)"
if [[ -z "$ANDROID_NDK_HOME" || ! -f "$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" ]]; then
  echo "ERROR: Could not locate Android NDK (set ANDROID_NDK_HOME or install under $SDK_ROOT/ndk)." >&2
  exit 1
fi
export ANDROID_NDK_HOME

CMAKE_BIN="$(find_sdk_tool cmake || true)"
NINJA_BIN="$(find_sdk_tool ninja || true)"
if [[ -z "$CMAKE_BIN" || -z "$NINJA_BIN" ]]; then
  echo "ERROR: Could not locate cmake and ninja (checked PATH and $SDK_ROOT/cmake/*/bin)." >&2
  exit 1
fi

# ggml-vulkan's vulkan-shaders-gen ExternalProject builds on the HOST, so make
# sure its nested CMake/ninja invocations always find ninja on PATH.
export PATH="$(dirname "$NINJA_BIN"):$(dirname "$CMAKE_BIN"):$PATH"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "ERROR: cargo-ndk is not installed (expected in PATH or $HOME/.cargo/bin)." >&2
  exit 1
fi

# Locate the NDK's llvm-strip for stripping debug bloat from the built .so files
# (keeps 0x4000 / 16 KB ELF LOAD alignment intact).
find_llvm_strip() {
  local cand
  for cand in "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip; do
    if [[ -x "$cand" ]]; then
      echo "$cand"
      return 0
    fi
  done
  return 1
}

# Download the official sherpa-onnx v2.0.4 Android release (verified by SHA-256) and copy
# libonnxruntime.so + libsherpa-onnx-jni.so into jniLibs per requested ABI. These are the
# sherpa-onnx runtime libraries used by the offline ONNX speech models (Parakeet/Moonshine);
# they need no libc++_shared and ship 16 KB aligned from the official release.
fetch_sherpa_onnx_android() {
  local sherpa_version="v2.0.4"
  local sherpa_sha256="f173fd0253aba5a2258816a72dc2789e34f9a7ac27d29994e347adb9bdfe7305"
  local sherpa_url="https://github.com/k2-fsa/sherpa-onnx/releases/download/${sherpa_version}/sherpa-onnx-${sherpa_version}-android.tar.bz2"
  local cache_root="${EQHO_SHERPA_ONNX_DIR:-$HOME/.cache/eqho-android}/sherpa-onnx-${sherpa_version}-android"
  local tarball="$cache_root/sherpa-onnx-${sherpa_version}-android.tar.bz2"
  local extracted="$cache_root/src"

  if [[ ! -s "$tarball" ]]; then
    mkdir -p "$cache_root"
    echo "==> [sherpa-onnx] Downloading ${sherpa_url}" >&2
    curl -fsSL --retry 3 -o "$tarball" "$sherpa_url" || {
      echo "ERROR: Failed to download $sherpa_url" >&2
      rm -f "$tarball"
      exit 1
    }
  fi

  echo "==> [sherpa-onnx] Verifying SHA-256 of $(basename "$tarball")" >&2
  local actual_sha256
  actual_sha256="$(sha256sum "$tarball" | awk '{print $1}')"
  if [[ "$actual_sha256" != "$sherpa_sha256" ]]; then
    echo "ERROR: sha256 mismatch for $tarball" >&2
    echo "  expected: $sherpa_sha256" >&2
    echo "  actual:   $actual_sha256" >&2
    rm -f "$tarball"
    exit 1
  fi

  if [[ ! -d "$extracted" ]]; then
    rm -rf "$extracted"
    mkdir -p "$extracted"
    echo "==> [sherpa-onnx] Extracting $(basename "$tarball")" >&2
    tar -xjf "$tarball" -C "$extracted" || {
      echo "ERROR: Failed to extract $tarball" >&2
      exit 1
    }
  fi

  local abi
  for abi in "${ABIS[@]}"; do
    abi="$(echo "$abi" | xargs)"
    [[ -z "$abi" ]] && continue
    local abi_out_dir="$OUT_JNI_DIR/$abi"
    local abi_src_dir
    abi_src_dir="$(find "$extracted" -type d -name "$abi" | head -n 1)"
    if [[ -z "$abi_src_dir" ]]; then
      echo "ERROR: sherpa-onnx android release has no '$abi' directory under $extracted" >&2
      exit 1
    fi
    mkdir -p "$abi_out_dir"
    local lib
    for lib in libonnxruntime.so libsherpa-onnx-jni.so; do
      local found
      found="$(find "$abi_src_dir" -name "$lib" -type f | head -n 1)"
      if [[ -z "$found" ]]; then
        echo "ERROR: $lib not found for ABI $abi in the sherpa-onnx release" >&2
        exit 1
      fi
      rm -f "$abi_out_dir/$lib"
      cp -Lf "$found" "$abi_out_dir/$lib"
      echo "    copied $abi/$lib" >&2
    done
  done
}

LLVM_STRIP_BIN="$(find_llvm_strip || true)"
if [[ -z "$LLVM_STRIP_BIN" ]]; then
  echo "ERROR: Could not locate llvm-strip under $ANDROID_NDK_HOME/toolchains/llvm/prebuilt/*/bin." >&2
  exit 1
fi

# Copy a built shared library into the ABI output dir and strip debug bloat
# while keeping the 0x4000 (16 KB) ELF LOAD alignment.
copy_stripped_lib() {
  local build_dir="$1" out_dir="$2" lib_name="$3"
  local found
  found="$(find "$build_dir" -name "$lib_name" \( -type f -o -type l \) | head -n 1)"
  if [[ -z "$found" ]]; then
    echo "ERROR: Expected built library $lib_name not found under $build_dir" >&2
    exit 1
  fi
  rm -f "$out_dir/$lib_name"
  cp -Lf "$found" "$out_dir/$lib_name"
  "$LLVM_STRIP_BIN" --strip-unneeded "$out_dir/$lib_name"
}

# Cache Khronos Vulkan-Hpp v1.3.275 headers (matching NDK r27's VK_HEADER_VERSION
# 275) into ${EQHO_VULKAN_HEADERS_DIR:-$HOME/.cache/eqho-android/vulkan-headers-1.3.275},
# downloading missing .hpp files (plus any transitively #include'd vulkan_*.hpp)
# and copying the NDK sysroot's C *.h headers alongside them. Echoes the root dir.
ensure_vulkan_hpp_headers() {
  local vk_root="${EQHO_VULKAN_HEADERS_DIR:-$HOME/.cache/eqho-android/vulkan-headers-1.3.275}"
  local inc_dir="$vk_root/include/vulkan"
  local base_url="https://raw.githubusercontent.com/KhronosGroup/Vulkan-Hpp/v1.3.275/vulkan/"
  local -a core_hpps=(
    vulkan.hpp
    vulkan_hpp_macros.hpp
    vulkan_enums.hpp
    vulkan_handles.hpp
    vulkan_funcs.hpp
    vulkan_structs.hpp
    vulkan_raii.hpp
    vulkan_to_string.hpp
    vulkan_format_traits.hpp
    vulkan_extension_inspection.hpp
    vulkan_hash.hpp
    vulkan_shared.hpp
    vulkan_static_assertions.hpp
  )

  mkdir -p "$inc_dir"

  local f missing=0
  for f in "${core_hpps[@]}"; do
    if [[ ! -s "$inc_dir/$f" ]]; then
      missing=1
    fi
  done
  if (( missing == 1 )); then
    if ! command -v curl >/dev/null 2>&1; then
      echo "ERROR: curl is required to fetch Vulkan-Hpp headers (or pre-populate $inc_dir manually)." >&2
      exit 1
    fi
    echo "==> [vulkan-headers] Fetching Khronos Vulkan-Hpp v1.3.275 headers into $inc_dir" >&2
    for f in "${core_hpps[@]}"; do
      if [[ ! -s "$inc_dir/$f" ]]; then
        echo "    downloading $f" >&2
        curl -fsSL --retry 3 -o "$inc_dir/$f" "$base_url$f" || {
          echo "ERROR: Failed to download $base_url$f" >&2
          rm -f "$inc_dir/$f"
          exit 1
        }
      fi
    done
    # Pull in any transitively #include'd vulkan_*.hpp until the set is closed.
    local changed=1
    local -a deps
    while (( changed == 1 )); do
      changed=0
      mapfile -t deps < <(
        grep -hoE 'vulkan_[a-zA-Z0-9_]+\.hpp' "$inc_dir"/vulkan*.hpp 2>/dev/null \
          | sort -u || true
      )
      for f in "${deps[@]}"; do
        if [[ ! -s "$inc_dir/$f" ]]; then
          echo "    downloading $f (transitive include)" >&2
          curl -fsSL --retry 3 -o "$inc_dir/$f" "$base_url$f" || {
            echo "ERROR: Failed to download $base_url$f" >&2
            rm -f "$inc_dir/$f"
            exit 1
          }
          changed=1
        fi
      done
    done
  fi

  # Copy the NDK sysroot's Vulkan C headers alongside the C++ ones.
  local ndk_sysroot_vk
  ndk_sysroot_vk="$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -path "*/sysroot/usr/include/vulkan" -type d | head -n 1)"
  if [[ -z "$ndk_sysroot_vk" ]]; then
    echo "ERROR: Could not find Vulkan C headers under the NDK sysroot." >&2
    exit 1
  fi
  cp -f "$ndk_sysroot_vk/"*.h "$inc_dir/"

  echo "$vk_root"
}

if [[ ! -f "$WHISPER_SRC/CMakeLists.txt" ]]; then
  echo "==> Cloning whisper.cpp v1.8.4 into $WHISPER_SRC"
  mkdir -p "$(dirname "$WHISPER_SRC")"
  git clone --depth 1 --branch v1.8.4 https://github.com/ggml-org/whisper.cpp.git "$WHISPER_SRC"
fi

mkdir -p "$BUILD_ROOT" "$OUT_JNI_DIR"
BUILD_ROOT="$(cd "$BUILD_ROOT" && pwd)"
OUT_JNI_DIR="$(cd "$OUT_JNI_DIR" && pwd)"
mkdir -p "$OUT_KOTLIN_DIR"
OUT_KOTLIN_DIR="$(cd "$OUT_KOTLIN_DIR" && pwd)"

IFS=',' read -r -a ABIS <<< "$ABIS_CSV"
if [[ ${#ABIS[@]} -eq 0 ]]; then
  echo "ERROR: --abis must specify at least one ABI." >&2
  exit 2
fi

# Build libsherpa-onnx-jni.so from source for F-Droid, which does not accept the ready-made
# release. ONNX Runtime itself is Microsoft's official package from Maven Central (1.28.0 is the
# closest version published there). Speech output and speaker detection are left out: Eqho uses
# neither, and leaving them out also avoids their extra dependencies.
build_sherpa_onnx_from_source() {
  local ort_version="1.28.0"
  local ort_sha256="f351a0638696f54b35184290dbc001d66daae17281ad0b548d2c70347d53b8a9"
  local ort_url="https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/${ort_version}/onnxruntime-android-${ort_version}.aar"
  local ort_root="$BUILD_ROOT/onnxruntime-android-${ort_version}"
  local src
  src="$(cd "$SHERPA_SRC" && pwd)"

  mkdir -p "$ort_root"
  if [[ ! -s "$ort_root/ort.aar" ]]; then
    echo "==> [sherpa-onnx] Downloading ${ort_url}" >&2
    curl -fsSL --retry 3 -o "$ort_root/ort.aar" "$ort_url"
  fi
  if ! echo "$ort_sha256  $ort_root/ort.aar" | sha256sum -c - >/dev/null; then
    echo "ERROR: sha256 mismatch for $ort_url" >&2
    rm -f "$ort_root/ort.aar"
    exit 1
  fi
  unzip -qo "$ort_root/ort.aar" -d "$ort_root/aar"

  local abi script lib
  for abi in "${ABIS[@]}"; do
    abi="$(echo "$abi" | xargs)"
    [[ -z "$abi" ]] && continue
    case "$abi" in
      arm64-v8a) script="arm64-v8a" ;;
      x86_64) script="x86-64" ;;
      *) echo "ERROR: Unsupported ABI '$abi' for --sherpa-src" >&2; exit 1 ;;
    esac
    echo "==> [sherpa-onnx] Building $abi from $src" >&2
    (
      cd "$src"
      export ANDROID_NDK="$ANDROID_NDK_HOME"
      export SHERPA_ONNX_ENABLE_JNI=ON SHERPA_ONNX_ENABLE_C_API=OFF
      export SHERPA_ONNX_ENABLE_TTS=OFF SHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF
      export SHERPA_ONNXRUNTIME_LIB_DIR="$ort_root/aar/jni/$abi"
      export SHERPA_ONNXRUNTIME_INCLUDE_DIR="$ort_root/aar/headers"
      bash "./build-android-$script.sh"
    )
    mkdir -p "$OUT_JNI_DIR/$abi"
    for lib in libonnxruntime.so libsherpa-onnx-jni.so; do
      cp -Lf "$src/build-android-$script/install/lib/$lib" "$OUT_JNI_DIR/$abi/$lib"
      echo "    built $abi/$lib" >&2
    done
  done
}

if [[ -n "$SHERPA_SRC" ]]; then
  build_sherpa_onnx_from_source
elif (( SHERPA_ENABLED == 1 )); then
  fetch_sherpa_onnx_android
fi

FFI_MANIFEST="$REPO_ROOT/rust/apps/eqho/eqho-mobile-ffi/Cargo.toml"
UNIFFI_CONFIG="$REPO_ROOT/rust/apps/eqho/eqho-mobile-ffi/uniffi.toml"
BUILT_ARM64=0
FIRST_ABI=""

abi_to_sysroot_triple() {
  case "$1" in
    arm64-v8a) echo "aarch64-linux-android" ;;
    x86_64) echo "x86_64-linux-android" ;;
    *)
      echo "ERROR: Unsupported ABI '$1' (supported: arm64-v8a, x86_64)" >&2
      return 1
      ;;
  esac
}

for ABI in "${ABIS[@]}"; do
  ABI="$(echo "$ABI" | xargs)"
  [[ -z "$ABI" ]] && continue
  SYSROOT_TRIPLE="$(abi_to_sysroot_triple "$ABI")"
  [[ -z "$FIRST_ABI" ]] && FIRST_ABI="$ABI"
  [[ "$ABI" == "arm64-v8a" ]] && BUILT_ARM64=1

  CMAKE_BUILD_DIR="$BUILD_ROOT/whisper-cmake-$ABI"
  ABI_OUT_DIR="$OUT_JNI_DIR/$ABI"
  mkdir -p "$CMAKE_BUILD_DIR" "$ABI_OUT_DIR"
  if (( SHERPA_ENABLED == 0 )); then
    # --no-sherpa builds must not ship a stale sherpa runtime from an earlier build
    rm -f "$ABI_OUT_DIR/libsherpa-onnx-jni.so" "$ABI_OUT_DIR/libonnxruntime.so"
  fi

  # Per-ABI GGML backend configuration:
  # - arm64-v8a: dynamic backend dispatch (GGML_BACKEND_DL) with all ARMv8 CPU
  #   variants and (by default) the Vulkan GPU backend, runtime-dispatched from
  #   libggml.so via ggml_backend_load.
  # - x86_64: static baseline backend (emulator simplicity).
  EXTRA_CMAKE_FLAGS=( -DGGML_OPENMP=OFF -DGGML_NATIVE=OFF -DGGML_CPU_KLEIDIAI=OFF )
  if [[ "$ABI" == "arm64-v8a" ]]; then
    if (( VULKAN_ENABLED == 1 )); then
      VK_HEADERS_ROOT="$(ensure_vulkan_hpp_headers)"
      NDK_PREBUILT_DIR="$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
      NDK_SYSROOT="$NDK_PREBUILT_DIR/sysroot"
      VULKAN_LIB="$NDK_SYSROOT/usr/lib/$SYSROOT_TRIPLE/29/libvulkan.so"
      if [[ ! -f "$VULKAN_LIB" ]]; then
        echo "ERROR: Vulkan stub library not found at $VULKAN_LIB" >&2
        exit 1
      fi
      GLSLC_BIN="$(find "$ANDROID_NDK_HOME/shader-tools" -name glslc -type f | sort -V | tail -n 1)"
      if [[ -z "$GLSLC_BIN" ]]; then
        echo "ERROR: glslc not found under $ANDROID_NDK_HOME/shader-tools (pass --no-vulkan to skip Vulkan)." >&2
        exit 1
      fi
      EXTRA_CMAKE_FLAGS+=(
        -DGGML_VULKAN=ON
        -DVulkan_INCLUDE_DIR="$VK_HEADERS_ROOT/include"
        -DVulkan_LIBRARY="$VULKAN_LIB"
        -DVulkan_GLSLC_EXECUTABLE="$GLSLC_BIN"
      )
    else
      EXTRA_CMAKE_FLAGS+=(-DGGML_VULKAN=OFF)
    fi
    EXTRA_CMAKE_FLAGS+=(-DGGML_BACKEND_DL=ON -DGGML_CPU_ALL_VARIANTS=ON)
  else
    EXTRA_CMAKE_FLAGS+=(
      -DGGML_VULKAN=OFF
      -DGGML_BACKEND_DL=OFF
      -DGGML_CPU_ALL_VARIANTS=OFF
    )
  fi

  echo "==> [whisper.cpp v1.8.4] Configuring CMake for $ABI"
  "$CMAKE_BIN" -S "$WHISPER_SRC" -B "$CMAKE_BUILD_DIR" \
    -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$NINJA_BIN" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" \
    -DANDROID_PLATFORM=android-29 \
    -DANDROID_STL=c++_shared \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_PLATFORM_NO_VERSIONED_SONAME=ON \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=ON \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    "${EXTRA_CMAKE_FLAGS[@]}" \
    -DWHISPER_BUILD_EXAMPLES=OFF \
    -DWHISPER_BUILD_TESTS=OFF \
    -DWHISPER_BUILD_SERVER=OFF

  echo "==> [whisper.cpp v1.8.4] Building shared libraries for $ABI"
  "$CMAKE_BIN" --build "$CMAKE_BUILD_DIR" --config Release -j "${CARGO_BUILD_JOBS:-4}"

  if [[ "$ABI" == "arm64-v8a" ]]; then
    for LIB_NAME in libwhisper.so libggml.so libggml-base.so; do
      copy_stripped_lib "$CMAKE_BUILD_DIR" "$ABI_OUT_DIR" "$LIB_NAME"
    done
    if (( VULKAN_ENABLED == 1 )); then
      copy_stripped_lib "$CMAKE_BUILD_DIR" "$ABI_OUT_DIR" libggml-vulkan.so
    fi
    for LIB_NAME in \
      libggml-cpu-android_armv8.0_1.so \
      libggml-cpu-android_armv8.2_1.so \
      libggml-cpu-android_armv8.2_2.so \
      libggml-cpu-android_armv8.6_1.so; do
      copy_stripped_lib "$CMAKE_BUILD_DIR" "$ABI_OUT_DIR" "$LIB_NAME"
    done
    # GGML_BACKEND_DL=ON dispatches dynamically; drop any stale baseline
    # libggml-cpu.so so no unused .so lingers in the APK.
    rm -f "$ABI_OUT_DIR/libggml-cpu.so"
  else
    for LIB_NAME in libwhisper.so libggml.so libggml-base.so libggml-cpu.so; do
      copy_stripped_lib "$CMAKE_BUILD_DIR" "$ABI_OUT_DIR" "$LIB_NAME"
    done
  fi

  LIBCXX_SHARED="$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -path "*/sysroot/usr/lib/$SYSROOT_TRIPLE/libc++_shared.so" -type f | head -n 1)"
  if [[ -z "$LIBCXX_SHARED" ]]; then
    echo "ERROR: Could not find libc++_shared.so for $SYSROOT_TRIPLE under $ANDROID_NDK_HOME" >&2
    exit 1
  fi
  rm -f "$ABI_OUT_DIR/libc++_shared.so"
  cp -Lf "$LIBCXX_SHARED" "$ABI_OUT_DIR/libc++_shared.so"

  echo "==> [eqho-mobile-ffi] Cross-compiling Rust cdylib for $ABI"
  (
    cd "$REPO_ROOT/rust/apps/eqho/eqho-mobile-ffi"
    CARGO_TARGET_DIR="$BUILD_ROOT/cargo-target" \
    RUSTFLAGS="${RUSTFLAGS:+$RUSTFLAGS }-C link-arg=-Wl,-z,max-page-size=16384" \
    cargo ndk --platform 29 -t "$ABI" -o "$OUT_JNI_DIR" build \
      --lib \
      --release \
      --locked
  )
done

if (( SKIP_BINDGEN == 0 )); then
  BINDGEN_SO="$OUT_JNI_DIR/arm64-v8a/libeqho_mobile_ffi.so"
  if [[ ! -f "$BINDGEN_SO" ]]; then
    BINDGEN_SO="$OUT_JNI_DIR/$FIRST_ABI/libeqho_mobile_ffi.so"
  fi
  mkdir -p "$OUT_KOTLIN_DIR"
  echo "==> [uniffi-bindgen] Generating Kotlin bindings into $OUT_KOTLIN_DIR"
  (
    cd "$REPO_ROOT/rust/apps/eqho/eqho-mobile-ffi"
    CARGO_TARGET_DIR="$BUILD_ROOT/cargo-target-host" \
    cargo run --bin uniffi-bindgen --features bindgen --locked -- \
      generate \
      --no-format \
      --library "$BINDGEN_SO" \
      --language kotlin \
      --out-dir "$OUT_KOTLIN_DIR"
  )
fi

if (( BUILT_ARM64 == 1 )); then
  "$SCRIPT_DIR/verify-16kb.sh" "$OUT_JNI_DIR/arm64-v8a"
fi
