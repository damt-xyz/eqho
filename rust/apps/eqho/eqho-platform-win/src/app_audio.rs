//! Records what one single app plays (Windows 10 version 2004 and later).
//!
//! Windows takes the sound before it reaches the speakers, so other apps are not mixed in and
//! nothing has to be audible. The microphone is not used.

use std::mem::ManuallyDrop;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, mpsc};
use std::thread;
use std::time::Duration;

use eqho_platform::resample::StreamingResampler;
use eqho_platform::{AudioBlockCallback, AudioStreamHandle, PlatformError};
use windows::Win32::Media::Audio::{
    AUDCLNT_BUFFERFLAGS_SILENT, AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK,
    AUDIOCLIENT_ACTIVATION_PARAMS, AUDIOCLIENT_ACTIVATION_PARAMS_0,
    AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK, AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS,
    ActivateAudioInterfaceAsync, IActivateAudioInterfaceAsyncOperation,
    IActivateAudioInterfaceCompletionHandler, IActivateAudioInterfaceCompletionHandler_Impl,
    IAudioCaptureClient, IAudioClient, PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE,
    VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK, WAVEFORMATEX,
};
use windows::Win32::System::Com::BLOB;
use windows::Win32::System::Com::StructuredStorage::{
    PROPVARIANT, PROPVARIANT_0, PROPVARIANT_0_0, PROPVARIANT_0_0_0,
};
use windows::Win32::System::Variant::VT_BLOB;
use windows::core::{HRESULT, Interface, Ref, implement};

use crate::audio::WinAudioStreamHandle;
use crate::com::ComGuard;
use crate::pure::downmix_f32_to_mono;

const CAPTURE_RATE: u32 = 48_000;
const CHANNELS: u16 = 2;
const TARGET_RATE: u32 = 16_000;
const BLOCK_SAMPLES: usize = 800; // 50 ms at 16 kHz
const BUFFER_100NS: i64 = 2_000_000; // 200 ms
const WAVE_FORMAT_IEEE_FLOAT: u16 = 3;
const ACTIVATION_TIME_LIMIT: Duration = Duration::from_secs(3);

/// Wakes the waiting thread when Windows has prepared the recording.
#[implement(IActivateAudioInterfaceCompletionHandler)]
struct Ready(mpsc::SyncSender<()>);

impl IActivateAudioInterfaceCompletionHandler_Impl for Ready_Impl {
    fn ActivateCompleted(
        &self,
        _: Ref<IActivateAudioInterfaceAsyncOperation>,
    ) -> windows::core::Result<()> {
        let _ = self.0.send(());
        Ok(())
    }
}

/// Record everything `process_id` and the processes it started play, as 16 kHz mono blocks.
/// Dropping the handle ends the recording.
pub fn capture_app_audio(
    process_id: u32,
    on_block: AudioBlockCallback,
) -> Result<Box<dyn AudioStreamHandle>, PlatformError> {
    let stop = Arc::new(AtomicBool::new(false));
    let stop_thread = Arc::clone(&stop);
    let (tx, rx) = mpsc::sync_channel::<Result<(), PlatformError>>(1);
    let join_handle = thread::Builder::new()
        .name("eqho-app-audio".to_owned())
        .spawn(move || {
            if let Err(e) = record(process_id, &stop_thread, &on_block, &tx) {
                let _ = tx.send(Err(PlatformError(format!("recording an app failed: {e}"))));
            }
        })
        .map_err(|e| PlatformError(format!("failed to spawn capture thread: {e}")))?;
    rx.recv()
        .map_err(|_| PlatformError("capture thread exited before startup".to_owned()))??;
    Ok(Box::new(WinAudioStreamHandle {
        stop,
        join_handle: Some(join_handle),
    }))
}

fn activate(process_id: u32) -> windows::core::Result<IAudioClient> {
    let mut params = AUDIOCLIENT_ACTIVATION_PARAMS {
        ActivationType: AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK,
        Anonymous: AUDIOCLIENT_ACTIVATION_PARAMS_0 {
            ProcessLoopbackParams: AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS {
                TargetProcessId: process_id,
                ProcessLoopbackMode: PROCESS_LOOPBACK_MODE_INCLUDE_TARGET_PROCESS_TREE,
            },
        },
    };
    // Never dropped: it only points to `params`, which Windows must not free.
    let wrapped = ManuallyDrop::new(PROPVARIANT {
        Anonymous: PROPVARIANT_0 {
            Anonymous: ManuallyDrop::new(PROPVARIANT_0_0 {
                vt: VT_BLOB,
                wReserved1: 0,
                wReserved2: 0,
                wReserved3: 0,
                Anonymous: PROPVARIANT_0_0_0 {
                    blob: BLOB {
                        cbSize: size_of::<AUDIOCLIENT_ACTIVATION_PARAMS>() as u32,
                        pBlobData: (&raw mut params).cast(),
                    },
                },
            }),
        },
    });
    let (tx, rx) = mpsc::sync_channel(1);
    let handler: IActivateAudioInterfaceCompletionHandler = Ready(tx).into();
    // SAFETY: `wrapped` and `params` outlive the call, which copies them, and `handler` is kept
    // alive by Windows until it has been called.
    let operation = unsafe {
        ActivateAudioInterfaceAsync(
            VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK,
            &IAudioClient::IID,
            Some(&raw const *wrapped),
            &handler,
        )
    }?;
    // On a timeout `GetActivateResult` reports the error.
    let _ = rx.recv_timeout(ACTIVATION_TIME_LIMIT);
    let mut result = HRESULT(0);
    let mut client = None;
    // SAFETY: both out-pointers are valid for the call.
    unsafe { operation.GetActivateResult(&mut result, &mut client) }?;
    result.ok()?;
    client
        .ok_or_else(|| windows::core::Error::from(windows::Win32::Foundation::E_POINTER))?
        .cast()
}

fn record(
    process_id: u32,
    stop: &AtomicBool,
    on_block: &AudioBlockCallback,
    ready: &mpsc::SyncSender<Result<(), PlatformError>>,
) -> windows::core::Result<()> {
    let _com = ComGuard::init()?;
    let client = activate(process_id)?;
    // This kind of recording has no format of its own. Windows converts to the one asked for.
    let block_align = CHANNELS * 4;
    let format = WAVEFORMATEX {
        wFormatTag: WAVE_FORMAT_IEEE_FLOAT,
        nChannels: CHANNELS,
        nSamplesPerSec: CAPTURE_RATE,
        nAvgBytesPerSec: CAPTURE_RATE * u32::from(block_align),
        nBlockAlign: block_align,
        wBitsPerSample: 32,
        cbSize: 0,
    };
    // SAFETY: `client` was just activated and `format` is valid for the call.
    let capture: IAudioCaptureClient = unsafe {
        client.Initialize(
            AUDCLNT_SHAREMODE_SHARED,
            AUDCLNT_STREAMFLAGS_LOOPBACK,
            BUFFER_100NS,
            0,
            &format,
            None,
        )?;
        let capture = client.GetService()?;
        client.Start()?;
        capture
    };
    let _ = ready.send(Ok(()));

    let mut resampler = StreamingResampler::new(CAPTURE_RATE, TARGET_RATE);
    let mut pending: Vec<f32> = Vec::with_capacity(BLOCK_SAMPLES * 4);
    while !stop.load(Ordering::Relaxed) {
        let mono = next_packet(&capture);
        if mono.is_empty() {
            thread::sleep(Duration::from_millis(10));
            continue;
        }
        pending.extend_from_slice(&resampler.process(&mono));
        while pending.len() >= BLOCK_SAMPLES {
            let block: Vec<f32> = pending.drain(..BLOCK_SAMPLES).collect();
            on_block(&block);
        }
    }
    pending.extend_from_slice(&resampler.flush());
    if !pending.is_empty() {
        on_block(&pending);
    }
    // SAFETY: `client` was started above.
    unsafe { client.Stop() }
}

/// The next piece of sound as mono, or nothing when there is none yet.
fn next_packet(capture: &IAudioCaptureClient) -> Vec<f32> {
    let mut data = std::ptr::null_mut();
    let mut frames = 0;
    let mut flags = 0;
    // SAFETY: `capture` is running and the out-pointers are valid for the calls.
    unsafe {
        if capture.GetNextPacketSize().unwrap_or(0) == 0
            || capture
                .GetBuffer(&mut data, &mut frames, &mut flags, None, None)
                .is_err()
        {
            return Vec::new();
        }
    }
    let silent = flags & AUDCLNT_BUFFERFLAGS_SILENT.0 as u32 != 0 || data.is_null();
    let mono = if silent {
        vec![0.0; frames as usize]
    } else {
        let count = frames as usize * usize::from(CHANNELS);
        // SAFETY: Windows filled `frames` stereo `f32` frames, valid until `ReleaseBuffer`.
        let samples = unsafe { std::slice::from_raw_parts(data.cast::<f32>(), count) };
        downmix_f32_to_mono(samples, usize::from(CHANNELS))
    };
    // SAFETY: matches the `GetBuffer` call above.
    let _ = unsafe { capture.ReleaseBuffer(frames) };
    mono
}
