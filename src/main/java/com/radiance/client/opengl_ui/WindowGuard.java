package com.radiance.client.opengl_ui;

import java.util.HashSet;
import java.util.Set;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.windows.Kernel32;
import org.lwjgl.system.windows.User32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RadiatorLight (Windows): keeps exactly one visible game window.
 *
 * <p>Lists the visible top-level windows of this process (after native init, on focus changes and after resizes).
 * Any extra one is logged once. Annex windows of the renderer (a second GLFW window, or the Vulkan presentation
 * target if it is not a child of the game window) are removed from the taskbar and can no longer be activated:
 * WS_EX_TOOLWINDOW + WS_EX_NOACTIVATE, WS_EX_APPWINDOW removed, hidden. Windows of other mods are only logged.</p>
 */
public final class WindowGuard {
    private static final Logger LOGGER = LoggerFactory.getLogger("RadiatorLight");
    private static final Set<String> ANNEX_CLASSES = Set.of("GLFW30", "RadianceVulkanPresentationTarget");
    private static final Set<Long> REPORTED = new HashSet<>();
    private static long findWindowEx;
    private static long getWindowThreadProcessId;
    private static long getClassName;
    private static long getWindowText;
    private static long getWindow;
    private static boolean unavailable;

    private WindowGuard() {
    }

    private static boolean init() {
        if (unavailable) return false;
        if (findWindowEx != 0L) return true;
        if (Platform.get() != Platform.WINDOWS) {
            unavailable = true;
            return false;
        }
        try {
            var user32 = User32.getLibrary();
            findWindowEx = user32.getFunctionAddress("FindWindowExW");
            getWindowThreadProcessId = user32.getFunctionAddress("GetWindowThreadProcessId");
            getClassName = user32.getFunctionAddress("GetClassNameW");
            getWindowText = user32.getFunctionAddress("GetWindowTextW");
            getWindow = user32.getFunctionAddress("GetWindow");
            unavailable = findWindowEx == 0L || getWindowThreadProcessId == 0L || getClassName == 0L
                || getWindowText == 0L || getWindow == 0L;
        } catch (Throwable t) {
            unavailable = true;
            LOGGER.warn("[RadiatorLight] Window check unavailable: {}", t.toString());
        }
        return !unavailable;
    }

    /** @param gameWindow the GLFW handle of the Minecraft window */
    public static synchronized void check(long gameWindow, String when) {
        if (gameWindow == 0L || !init()) return;
        try {
            long main = GLFWNativeWin32.glfwGetWin32Window(gameWindow);
            int pid = Kernel32.GetCurrentProcessId();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                long pidOut = stack.nmalloc(4, 4);
                long text = stack.nmalloc(2, 512);
                long hwnd = 0L;
                for (int guard = 0; guard < 4096; guard++) {
                    hwnd = JNI.callPPPPP(0L, hwnd, 0L, 0L, findWindowEx);
                    if (hwnd == 0L) break;
                    if (hwnd == main || !User32.IsWindowVisible(hwnd)) continue;
                    MemoryUtil.memPutInt(pidOut, 0);
                    JNI.callPPI(hwnd, pidOut, getWindowThreadProcessId);
                    if (MemoryUtil.memGetInt(pidOut) != pid) continue;
                    long owner = JNI.callPP(hwnd, 4 /* GW_OWNER */, getWindow);
                    String cls = string(hwnd, text, getClassName);
                    String title = string(hwnd, text, getWindowText);
                    long ex = User32.GetWindowLongPtr(hwnd, User32.GWL_EXSTYLE);
                    boolean inTaskbar = (ex & User32.WS_EX_TOOLWINDOW) == 0 && (owner == 0L || (ex & User32.WS_EX_APPWINDOW) != 0);
                    if (ANNEX_CLASSES.contains(cls)) {
                        User32.SetWindowLongPtr(hwnd, User32.GWL_EXSTYLE,
                            (ex | User32.WS_EX_TOOLWINDOW | User32.WS_EX_NOACTIVATE) & ~User32.WS_EX_APPWINDOW);
                        User32.ShowWindow(hwnd, User32.SW_HIDE);
                        if (REPORTED.add(hwnd)) {
                            LOGGER.warn("[RadiatorLight] Hid an extra renderer window ({}): class='{}' title='{}', in taskbar={}. "
                                + "Only the game window stays visible.", when, cls, title, inTaskbar);
                        }
                    } else if (REPORTED.add(hwnd)) {
                        LOGGER.warn("[RadiatorLight] Another visible window belongs to this game process ({}): class='{}' title='{}', "
                            + "in taskbar={}. Not created by RadiatorLight; left as is.", when, cls, title, inTaskbar);
                    }
                }
            }
        } catch (Throwable t) {
            unavailable = true;
            LOGGER.warn("[RadiatorLight] Window check failed and is now off: {}", t.toString());
        }
    }

    private static String string(long hwnd, long buffer, long fn) {
        int n = JNI.callPPI(hwnd, buffer, 256, fn);
        return n <= 0 ? "" : MemoryUtil.memUTF16(buffer, n);
    }
}
