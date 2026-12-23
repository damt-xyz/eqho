//! GGML backend device discovery shared by the `whisper.cpp` and `llama.cpp` hosts.
//!
//! Hybrid laptops expose the integrated GPU first (`Vulkan0` = AMD/Intel iGPU, `Vulkan1` = NVIDIA
//! dGPU), and both upstream libraries default to device `0`. This module picks the fastest GPU
//! explicitly so inference never lands on a slow iGPU while a discrete GPU sits idle.

use std::ffi::{CStr, c_char, c_int, c_void};

use libloading::Library;

const GGML_BACKEND_DEVICE_TYPE_GPU: c_int = 1;
const GGML_BACKEND_DEVICE_TYPE_IGPU: c_int = 2;

/// Opaque `ggml_backend_dev_t`.
pub(crate) type GgmlDevice = *mut c_void;

type DevCountFn = unsafe extern "C" fn() -> usize;
type DevGetFn = unsafe extern "C" fn(usize) -> GgmlDevice;
type DevTypeFn = unsafe extern "C" fn(GgmlDevice) -> c_int;
type DevMemoryFn = unsafe extern "C" fn(GgmlDevice, *mut usize, *mut usize);
type DevDescriptionFn = unsafe extern "C" fn(GgmlDevice) -> *const c_char;

/// Plain description of one registered GGML device, independent of the C ABI.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct DeviceSummary {
    kind: c_int,
    total_bytes: usize,
}

/// The GPU selected for inference.
#[derive(Debug, Clone)]
pub(crate) struct SelectedGpu {
    /// Position among GPU + iGPU devices only, matching `whisper_context_params.gpu_device`.
    pub gpu_ordinal: c_int,
    /// Raw device handle for `llama_model_params.devices`.
    pub device: GgmlDevice,
    /// Human-readable adapter name, e.g. `NVIDIA GeForce RTX 3060 Laptop GPU`.
    pub description: String,
}

/// Return `(gpu_ordinal, device_index)` of the best GPU: discrete before integrated, then most
/// total memory, then lowest index. `gpu_ordinal` counts exactly like `whisper_backend_init_gpu`.
fn pick_best_gpu(devices: &[DeviceSummary]) -> Option<(usize, usize)> {
    devices
        .iter()
        .enumerate()
        .filter(|(_, d)| {
            d.kind == GGML_BACKEND_DEVICE_TYPE_GPU || d.kind == GGML_BACKEND_DEVICE_TYPE_IGPU
        })
        .enumerate()
        .max_by_key(|(ordinal, (_, d))| {
            (
                d.kind == GGML_BACKEND_DEVICE_TYPE_GPU,
                d.total_bytes,
                std::cmp::Reverse(*ordinal),
            )
        })
        .map(|(ordinal, (index, _))| (ordinal, index))
}

/// Look `name` up in each library. On Windows the registry (`ggml_backend_dev_count`) is exported
/// by `ggml.dll` while device queries (`ggml_backend_dev_type`) are exported by `ggml-base.dll`.
unsafe fn find_symbol<T: Copy>(libs: &[&Library], name: &[u8]) -> Option<T> {
    libs.iter().find_map(|lib| {
        // SAFETY: Caller guarantees `T` matches the C signature of `name` in `ggml-backend.h`.
        unsafe { lib.get::<T>(name) }.ok().map(|sym| *sym)
    })
}

/// Pick the best registered GPU. Call after the GGML backends have been loaded.
///
/// Returns `None` when no GPU backend is registered or the runtime lacks the device API, in which
/// case callers keep the upstream default.
pub(crate) fn select_best_gpu(
    ggml: Option<&Library>,
    ggml_base: Option<&Library>,
) -> Option<SelectedGpu> {
    let libs: Vec<&Library> = ggml.into_iter().chain(ggml_base).collect();
    // SAFETY: Every signature matches `ggml-backend.h` (identical in whisper.cpp 1.8.4 / 1.9.6 and
    // llama.cpp b12894).
    let (count, get, kind_of, memory, description) = unsafe {
        (
            find_symbol::<DevCountFn>(&libs, b"ggml_backend_dev_count\0")?,
            find_symbol::<DevGetFn>(&libs, b"ggml_backend_dev_get\0")?,
            find_symbol::<DevTypeFn>(&libs, b"ggml_backend_dev_type\0")?,
            find_symbol::<DevMemoryFn>(&libs, b"ggml_backend_dev_memory\0")?,
            find_symbol::<DevDescriptionFn>(&libs, b"ggml_backend_dev_description\0")?,
        )
    };

    // SAFETY: Indices stay below `ggml_backend_dev_count()`, so each handle is a valid device.
    let handles: Vec<GgmlDevice> = unsafe { (0..count()).map(|i| get(i)).collect() };
    let summaries: Vec<DeviceSummary> = handles
        .iter()
        .map(|&dev| {
            // SAFETY: `dev` is a valid registered device handle.
            let kind = unsafe { kind_of(dev) };
            let (mut free, mut total) = (0usize, 0usize);
            if kind == GGML_BACKEND_DEVICE_TYPE_GPU || kind == GGML_BACKEND_DEVICE_TYPE_IGPU {
                // SAFETY: Both out-pointers reference live `usize` locals.
                unsafe { memory(dev, &mut free, &mut total) };
            }
            DeviceSummary {
                kind,
                total_bytes: total,
            }
        })
        .collect();

    let (ordinal, index) = pick_best_gpu(&summaries)?;
    let device = *handles.get(index)?;
    // SAFETY: `device` is valid and the description is a NUL-terminated string it owns.
    let description = unsafe {
        let ptr = description(device);
        if ptr.is_null() {
            "GPU".to_owned()
        } else {
            CStr::from_ptr(ptr).to_string_lossy().into_owned()
        }
    };
    Some(SelectedGpu {
        gpu_ordinal: c_int::try_from(ordinal).ok()?,
        device,
        description,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const GB: usize = 1 << 30;

    fn dev(kind: c_int, gb: usize) -> DeviceSummary {
        DeviceSummary {
            kind,
            total_bytes: gb * GB,
        }
    }

    #[test]
    fn discrete_gpu_wins_over_integrated_gpu_with_more_shared_memory() {
        // Hybrid laptop: AMD iGPU (16 GB shared) enumerates before RTX 3060 (6 GB dedicated).
        assert_eq!(pick_best_gpu(&[dev(2, 16), dev(1, 6), dev(0, 32)]), Some((1, 1)));
        // Ordinal skips the CPU device, matching `whisper_backend_init_gpu`.
        assert_eq!(pick_best_gpu(&[dev(0, 32), dev(2, 16), dev(1, 6)]), Some((1, 2)));
    }

    #[test]
    fn largest_discrete_gpu_wins_and_ties_keep_first() {
        assert_eq!(pick_best_gpu(&[dev(1, 6), dev(1, 24)]), Some((1, 1)));
        assert_eq!(pick_best_gpu(&[dev(1, 8), dev(1, 8)]), Some((0, 0)));
    }

    #[test]
    fn integrated_only_and_cpu_only_machines() {
        assert_eq!(pick_best_gpu(&[dev(2, 16), dev(0, 32)]), Some((0, 0)));
        assert_eq!(pick_best_gpu(&[dev(0, 32), dev(3, 0)]), None);
        assert_eq!(pick_best_gpu(&[]), None);
    }
}
