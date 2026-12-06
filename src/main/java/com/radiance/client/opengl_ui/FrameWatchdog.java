package com.radiance.client.opengl_ui;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RadiatorLight: detects a render thread stuck in one frame (for example blocked in a native swapchain or fence wait)
 * and writes a WARN with the render thread's stack, once per stall. It cannot unblock the native wait, but the log no
 * longer stops silently before Windows kills an unresponsive game.
 */
public final class FrameWatchdog {
    private static final Logger LOGGER = LoggerFactory.getLogger("RadiatorLight");
    private static final long STALL_NANOS = 10_000_000_000L;
    private static volatile long lastBeat = System.nanoTime();
    private static volatile Thread renderThread;
    private static volatile boolean started;

    private FrameWatchdog() {
    }

    public static void beat() {
        lastBeat = System.nanoTime();
    }

    public static synchronized void start() {
        if (started) return;
        started = true;
        renderThread = Thread.currentThread();
        beat();
        Thread t = new Thread(FrameWatchdog::run, "RadiatorLight frame watchdog");
        t.setDaemon(true);
        t.start();
    }

    private static void run() {
        boolean reported = false;
        while (true) {
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException e) {
                return;
            }
            long stalled = System.nanoTime() - lastBeat;
            if (stalled > STALL_NANOS && !reported) {
                reported = true;
                StringBuilder sb = new StringBuilder();
                Thread rt = renderThread;
                if (rt != null) {
                    for (StackTraceElement e : rt.getStackTrace()) sb.append("\n\tat ").append(e);
                }
                LOGGER.warn("[RadiatorLight] The render thread has been stuck in one frame for {} s (window minimized={}, focused={}). "
                    + "Render thread stack:{}", stalled / 1_000_000_000L, OpenGLUiBridge.renderingPaused(), OpenGLUiBridge.lastFocus(), sb);
            } else if (stalled < STALL_NANOS && reported) {
                reported = false;
                LOGGER.warn("[RadiatorLight] The render thread recovered.");
            }
        }
    }
}
