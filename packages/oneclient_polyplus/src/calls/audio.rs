//! The microphone and speakers during a call (cpal), in 48 kHz mono: what Opus works in.
//! cpal's streams can't move between threads on every system, so they live on a thread of
//! their own while the call lasts; sound goes in and out through `Shared`.

use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, PoisonError};
use std::thread::JoinHandle;

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{FromSample, Sample, SampleFormat, SizedSample, StreamConfig};
use tokio::sync::mpsc;

pub(crate) const RATE: u32 = 48_000;
/// 20 ms at 48 kHz, one Opus frame
pub(crate) const FRAME: usize = 960;
/// Someone's voice waiting to play: past this (a slow speaker), the oldest goes
const MAX_QUEUED: usize = RATE as usize / 4;

/// What the call and the sound thread share.
pub(crate) struct Shared {
    /// Each person's voice, waiting to play, by who they are
    voices: Mutex<HashMap<String, VecDeque<f32>>>,
    pub muted: AtomicBool,
    pub deafened: AtomicBool,
}

impl Shared {
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            voices: Mutex::new(HashMap::new()),
            muted: AtomicBool::new(false),
            deafened: AtomicBool::new(false),
        })
    }

    /// Their voice, decoded (48 kHz mono)
    pub fn play(&self, who: &str, samples: &[f32]) {
        let mut voices = self.voices.lock().unwrap_or_else(PoisonError::into_inner);
        let queue = voices.entry(who.to_string()).or_default();
        queue.extend(samples.iter().copied());
        while queue.len() > MAX_QUEUED {
            queue.pop_front();
        }
    }

    pub fn forget(&self, who: &str) {
        self.voices.lock().unwrap_or_else(PoisonError::into_inner).remove(who);
    }

    pub fn clear(&self) {
        self.voices.lock().unwrap_or_else(PoisonError::into_inner).clear();
    }

    /// The next `out.len()` samples of everyone together (48 kHz mono)
    fn mix(&self, out: &mut [f32]) {
        out.fill(0.0);
        let mut voices = self.voices.lock().unwrap_or_else(PoisonError::into_inner);
        let deafened = self.deafened.load(Ordering::Relaxed);
        for queue in voices.values_mut() {
            for sample in out.iter_mut() {
                let Some(next) = queue.pop_front() else { break };
                if !deafened {
                    *sample += next;
                }
            }
        }
        for sample in out.iter_mut() {
            *sample = sample.clamp(-1.0, 1.0);
        }
    }
}

/// Microphone and speakers, until dropped.
pub(crate) struct Audio {
    stop: Arc<AtomicBool>,
    thread: Option<JoinHandle<()>>,
}

impl Audio {
    /// Starts both. The microphone's sound comes out of `mic` in 20 ms frames.
    pub fn start(shared: Arc<Shared>, mic: mpsc::UnboundedSender<Vec<f32>>) -> Self {
        let stop = Arc::new(AtomicBool::new(false));
        let stopping = Arc::clone(&stop);
        let thread = std::thread::Builder::new()
            .name("call audio".into())
            .spawn(move || {
                let host = cpal::default_host();
                let input = host.default_input_device().and_then(|device| {
                    open_input(&device, mic, Arc::clone(&shared))
                        .inspect_err(|err| tracing::warn!("[calls] no microphone: {err}"))
                        .ok()
                });
                let output = host.default_output_device().and_then(|device| {
                    open_output(&device, Arc::clone(&shared))
                        .inspect_err(|err| tracing::warn!("[calls] no speakers: {err}"))
                        .ok()
                });
                if input.is_none() {
                    tracing::warn!("[calls] the call has no microphone");
                }
                if output.is_none() {
                    tracing::warn!("[calls] the call has no speakers");
                }
                while !stopping.load(Ordering::Relaxed) {
                    std::thread::park_timeout(std::time::Duration::from_millis(250));
                }
                drop(input);
                drop(output);
            })
            .ok();
        Self { stop, thread }
    }
}

impl Drop for Audio {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(thread) = self.thread.take() {
            thread.thread().unpark();
            let _ = thread.join();
        }
    }
}

/// Linear resampling, one sample at a time (calls don't need better)
struct Resampler {
    /// input samples per output sample
    step: f64,
    pos: f64,
    last: f32,
}

impl Resampler {
    fn new(from: u32, to: u32) -> Self {
        Self {
            step: f64::from(from) / f64::from(to),
            pos: 0.0,
            last: 0.0,
        }
    }

    /// Takes one input sample, gives the output samples it completes
    fn push(&mut self, sample: f32, out: &mut Vec<f32>) {
        while self.pos < 1.0 {
            #[allow(clippy::cast_possible_truncation)]
            out.push(self.last + (sample - self.last) * self.pos as f32);
            self.pos += self.step;
        }
        self.pos -= 1.0;
        self.last = sample;
    }
}

fn open_input(
    device: &cpal::Device,
    mic: mpsc::UnboundedSender<Vec<f32>>,
    shared: Arc<Shared>,
) -> Result<cpal::Stream, String> {
    let supported = device.default_input_config().map_err(|err| err.to_string())?;
    let format = supported.sample_format();
    let config: StreamConfig = supported.into();
    let stream = match format {
        SampleFormat::F32 => input::<f32>(device, &config, mic, shared),
        SampleFormat::I16 => input::<i16>(device, &config, mic, shared),
        SampleFormat::U16 => input::<u16>(device, &config, mic, shared),
        SampleFormat::I32 => input::<i32>(device, &config, mic, shared),
        other => return Err(format!("the microphone's format ({other:?}) isn't supported")),
    }
    .map_err(|err| err.to_string())?;
    stream.play().map_err(|err| err.to_string())?;
    Ok(stream)
}

fn input<T>(
    device: &cpal::Device,
    config: &StreamConfig,
    mic: mpsc::UnboundedSender<Vec<f32>>,
    shared: Arc<Shared>,
) -> Result<cpal::Stream, cpal::Error>
where
    T: SizedSample,
    f32: FromSample<T>,
{
    let channels = usize::from(config.channels.max(1));
    let mut resampler = Resampler::new(config.sample_rate, RATE);
    let mut pending: Vec<f32> = Vec::with_capacity(FRAME * 2);
    let mut converted: Vec<f32> = Vec::with_capacity(FRAME);
    device.build_input_stream::<T, _, _>(
        config.clone(),
        move |data: &[T], _: &cpal::InputCallbackInfo| {
            let muted = shared.muted.load(Ordering::Relaxed);
            for frame in data.chunks(channels) {
                #[allow(clippy::cast_precision_loss)]
                let sample = frame.iter().map(|s| <f32 as Sample>::from_sample(*s)).sum::<f32>() / channels as f32;
                converted.clear();
                resampler.push(if muted { 0.0 } else { sample }, &mut converted);
                pending.extend_from_slice(&converted);
            }
            while pending.len() >= FRAME {
                let rest = pending.split_off(FRAME);
                let frame = std::mem::replace(&mut pending, rest);
                let _ = mic.send(frame);
            }
        },
        |err: cpal::Error| tracing::debug!("[calls] microphone: {err}"),
        None,
    )
}

fn open_output(device: &cpal::Device, shared: Arc<Shared>) -> Result<cpal::Stream, String> {
    let supported = device.default_output_config().map_err(|err| err.to_string())?;
    let format = supported.sample_format();
    let config: StreamConfig = supported.into();
    let stream = match format {
        SampleFormat::F32 => output::<f32>(device, &config, shared),
        SampleFormat::I16 => output::<i16>(device, &config, shared),
        SampleFormat::U16 => output::<u16>(device, &config, shared),
        SampleFormat::I32 => output::<i32>(device, &config, shared),
        other => return Err(format!("the speakers' format ({other:?}) isn't supported")),
    }
    .map_err(|err| err.to_string())?;
    stream.play().map_err(|err| err.to_string())?;
    Ok(stream)
}

fn output<T>(
    device: &cpal::Device,
    config: &StreamConfig,
    shared: Arc<Shared>,
) -> Result<cpal::Stream, cpal::Error>
where
    T: SizedSample + FromSample<f32>,
{
    let channels = usize::from(config.channels.max(1));
    // the mixed 48 kHz sound, stretched to the speakers' rate
    let step = f64::from(RATE) / f64::from(config.sample_rate);
    let mut pos = 0.0f64;
    let mut prev = 0.0f32;
    let mut next = 0.0f32;
    let mut source: VecDeque<f32> = VecDeque::new();
    let mut chunk = vec![0.0f32; FRAME];
    device.build_output_stream::<T, _, _>(
        config.clone(),
        move |data: &mut [T], _: &cpal::OutputCallbackInfo| {
            for frame in data.chunks_mut(channels) {
                while pos >= 1.0 {
                    if source.is_empty() {
                        shared.mix(&mut chunk);
                        source.extend(chunk.iter().copied());
                    }
                    prev = next;
                    next = source.pop_front().unwrap_or(0.0);
                    pos -= 1.0;
                }
                #[allow(clippy::cast_possible_truncation)]
                let value = T::from_sample(prev + (next - prev) * pos as f32);
                for sample in frame.iter_mut() {
                    *sample = value;
                }
                pos += step;
            }
        },
        |err: cpal::Error| tracing::debug!("[calls] speakers: {err}"),
        None,
    )
}
