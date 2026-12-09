# Performance monitor

Every window can measure what its frames cost on the CPU and the GPU, for an application to read: a frame rate
overlay, a benchmark, or settings that lower the quality when the GPU can't keep up.

```java
PerformanceMonitor monitor = window.getPerformanceMonitor();
monitor.setEnabled(true);          // off until asked for

// later, as often as you like, from any thread
FrameSample frame = monitor.getLatest();             // null until the first frame is in
PerformanceSummary recent = monitor.getSummary(120); // the last 120 frames
```

## One frame

| `FrameSample` | What it is |
|---|---|
| `frame()` | The frame's number, as `window.getFrameCount()` counts |
| `frameMs()` | Start of this frame to start of the next, waits for vsync or the frame limiter included |
| `cpuMs()` | Time the render thread worked on it, without those waits. With several windows, the work for all of them |
| `gpuMs()` | Time the GPU was busy with this window's frame, or -1 when it was not measured (`hasGpuTime()`) |
| `sections()` | Where the GPU time went: name, milliseconds and number of passes |

Results arrive a few frames late, because the GPU finishes a frame after the CPU has moved on. Reading them never makes
the CPU wait.

## Many frames

`getSummary()` covers the kept history (600 frames, `setHistorySize` changes it) and `getSummary(n)` the newest `n`:
average frame rate, 1% low frame rate, average, 99th percentile and longest frame time, and average CPU and GPU time.
`getHistory()` gives the samples themselves, for a graph or a CSV file. `reset()` empties it, for a benchmark that
starts now.

## GPU sections

All of the 2D interface is one section, `UI`. A [3D scene](../3d/README.md) splits into those of these it uses:
`Shadows`, `Depth`, `Virtual geometry`, `Ray tracing scene`, `Global illumination`, `Scene`, `Impostors`,
`Motion vectors`, `Ray reconstruction guides`, `Ambient occlusion`, `Post processing`, `Upscaling`, and `Uploads`
(Vulkan). The names are for showing and logging; they may change between versions.

Passes you make yourself are `3D` unless you name them:

```java
try (var section = device.timed("Water"); RenderPass pass = device.beginPass(target, 0, 0, 0, 1)) {
    // ...
}
```

## Video memory

`getGpuMemory()` is read twice a second. On Vulkan `usedBytes` counts this program only
(`thisProcessOnly()` is true) and `budgetBytes` is what the driver says it can have. On OpenGL it counts every program
and the budget is the card's memory, and only NVIDIA drivers report it. It is null elsewhere.

## Finding the limit

- `gpuMs` close to `frameMs`: the GPU is the limit. Lower the resolution, the render scale or the effects.
- `cpuMs` close to `frameMs` and `gpuMs` well below: the CPU is the limit.
- Both well below `frameMs`: vsync or the frame limiter is setting the pace.

Check the GPU first. A driver that is behind can make the CPU wait inside a drawing call, which then counts in `cpuMs`;
OpenGL drivers do this often.

## What to expect

- GPU times need OpenGL 3.3 or Vulkan. A Metal window (the macOS default) measures frame and CPU times only, and
  `isGpuTimingSupported()` stays false.
- A GPU changes its clock speed with its load, so a light scene's GPU times jump around. Compare averages.
- OpenGL times each pass from the command stream, so a pass can include a moment the GPU spent waiting for the CPU.
- Frame generation (DLSS, FSR) happens at present time and is not counted.
- With the monitor on, an OpenGL window syncs with the driver after each buffer swap, to keep vsync waits out of
  `cpuMs`.
- The Vulkan validation layer adds a lot of CPU time. Leave it off when measuring.

Measured on Windows with an NVIDIA GeForce RTX 4090. Not yet run on macOS, Linux, AMD or Intel.
