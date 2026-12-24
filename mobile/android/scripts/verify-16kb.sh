#!/usr/bin/env bash
# Verify Android 15+ / Google Play 16 KB ELF page-size alignment (0x4000) and
# unversioned SONAME / DT_NEEDED invariants across all packaged .so libraries.
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 <jniLibs-abi-dir>" >&2
  exit 2
fi

ABI_DIR="$1"
if [[ ! -d "$ABI_DIR" ]]; then
  echo "ERROR: Directory does not exist: $ABI_DIR" >&2
  exit 1
fi

find_readelf() {
  local cand
  if [[ -n "${ANDROID_NDK_HOME:-}" ]]; then
    for cand in "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-readelf; do
      if [[ -x "$cand" ]]; then
        echo "$cand"
        return 0
      fi
    done
  fi
  local sdk_root="${ANDROID_HOME:-$HOME/android-sdk}"
  if [[ -d "$sdk_root/ndk" ]]; then
    for cand in "$sdk_root"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf; do
      if [[ -x "$cand" ]]; then
        echo "$cand"
        return 0
      fi
    done
  fi
  if command -v llvm-readelf >/dev/null 2>&1; then
    command -v llvm-readelf
    return 0
  fi
  if command -v readelf >/dev/null 2>&1; then
    command -v readelf
    return 0
  fi
  return 1
}

READELF_BIN="$(find_readelf || true)"
if [[ -z "$READELF_BIN" ]]; then
  echo "ERROR: Neither llvm-readelf nor readelf found." >&2
  exit 1
fi

REQUIRED_LIBS=(
  "libeqho_mobile_ffi.so"
  "libwhisper.so"
  "libggml.so"
  "libggml-base.so"
)

FAILED=0

for req in "${REQUIRED_LIBS[@]}"; do
  if [[ ! -e "$ABI_DIR/$req" ]]; then
    echo "ERROR: Missing required native library: $ABI_DIR/$req" >&2
    FAILED=1
  elif [[ -L "$ABI_DIR/$req" ]]; then
    echo "ERROR: $ABI_DIR/$req is a symlink (APK packaging requires concrete unversioned .so files)" >&2
    FAILED=1
  fi
done

# At least one concrete (non-symlink) CPU backend must exist: either the static
# baseline libggml-cpu.so or a dynamic-dispatch variant (libggml-cpu-*.so).
CPU_BACKEND_FOUND=0
for cand in "$ABI_DIR/libggml-cpu.so" "$ABI_DIR"/libggml-cpu-*.so; do
  if [[ -e "$cand" ]]; then
    if [[ -L "$cand" ]]; then
      echo "ERROR: $cand is a symlink (APK packaging requires concrete unversioned .so files)" >&2
      FAILED=1
    else
      CPU_BACKEND_FOUND=1
    fi
  fi
done
if (( CPU_BACKEND_FOUND == 0 )); then
  echo "ERROR: No concrete CPU backend found (expected libggml-cpu.so or libggml-cpu-*.so)" >&2
  FAILED=1
fi

shopt -s nullglob
SO_FILES=("$ABI_DIR"/*.so)
shopt -u nullglob

if [[ ${#SO_FILES[@]} -eq 0 ]]; then
  echo "ERROR: No .so files found in $ABI_DIR" >&2
  exit 1
fi

printf "\n16 KB ELF Page-Size & SONAME Verification (%s)\n" "$ABI_DIR"
printf "Using readelf: %s\n\n" "$READELF_BIN"
printf "%-26s %-16s %-24s %-18s %s\n" "LIBRARY" "MIN_LOAD_ALIGN" "DT_SONAME" "VERSIONED_DEPS" "STATUS"
printf "%-26s %-16s %-24s %-18s %s\n" "-------" "--------------" "---------" "--------------" "------"

for so in "${SO_FILES[@]}"; do
  lib_name="$(basename "$so")"
  row_ok=1
  reasons=()

  if [[ -L "$so" ]]; then
    row_ok=0
    reasons+=("symlink")
  fi

  # Extract LOAD segment alignments using wide (-W) single-line output.
  mapfile -t load_aligns < <("$READELF_BIN" -W -l "$so" | awk '$1 == "LOAD" { print $NF }')
  min_align_hex="none"
  if [[ ${#load_aligns[@]} -eq 0 ]]; then
    row_ok=0
    reasons+=("no-LOAD-segments")
  else
    min_align_dec=""
    for align_tok in "${load_aligns[@]}"; do
      if [[ ! "$align_tok" =~ ^0x[0-9a-fA-F]+$ ]]; then
        row_ok=0
        reasons+=("bad-align:$align_tok")
        continue
      fi
      align_val=$((align_tok))
      if [[ -z "$min_align_dec" || $align_val -lt $min_align_dec ]]; then
        min_align_dec=$align_val
        min_align_hex="$align_tok"
      fi
      if (( align_val < 16384 || (align_val % 16384) != 0 )); then
        row_ok=0
        reasons+=("align=$align_tok<0x4000")
      fi
    done
  fi

  dyn_out="$("$READELF_BIN" -W -d "$so")"
  soname="$(echo "$dyn_out" | awk -F'[][]' '/SONAME/ { print $2; exit }')"
  if [[ -z "$soname" ]]; then
    soname="(none)"
  fi

  if [[ "$soname" =~ \.so\.[0-9] ]]; then
    row_ok=0
    reasons+=("versioned-soname:$soname")
  fi

  mapfile -t versioned_needed < <(
    echo "$dyn_out" \
      | awk -F'[][]' '/NEEDED/ { print $2 }' \
      | grep -E '\.so\.[0-9]' || true
  )
  ver_deps_label="none"
  if [[ ${#versioned_needed[@]} -gt 0 ]]; then
    ver_deps_label="${versioned_needed[*]}"
    row_ok=0
    reasons+=("versioned-needed:${versioned_needed[*]}")
  fi

  if (( row_ok == 1 )); then
    status_str="PASS"
  else
    status_str="FAIL (${reasons[*]})"
    FAILED=1
  fi

  printf "%-26s %-16s %-24s %-18s %s\n" "$lib_name" "$min_align_hex" "$soname" "$ver_deps_label" "$status_str"
done

echo ""
if (( FAILED != 0 )); then
  echo "VERIFICATION FAILED: One or more libraries failed 16 KB alignment or SONAME checks." >&2
  exit 1
fi

echo "VERIFICATION PASSED: All ${#SO_FILES[@]} libraries satisfy 16 KB (0x4000) LOAD alignment and unversioned SONAME rules."
