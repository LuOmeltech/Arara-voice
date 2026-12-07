package br.arara.core;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.win32.W32APIOptions;
import java.util.Set;

/**
 * Windows: GetGUIThreadInfo da janela em primeiro plano. Se há caret do sistema, há onde digitar (YES). Sem caret
 * não dá para afirmar nada (Chrome, Electron e apps UWP não usam o caret do sistema), então UNKNOWN; só a área de
 * trabalho e a barra de tarefas em foco contam como NO. A UI Automation (IUIAutomation::GetFocusedElement) ficou
 * de fora desta versão: exige COM por vtable, sem como testar no CI.
 */
final class WindowsFocusProbe implements FocusProbe {
    @Structure.FieldOrder({"cbSize", "flags", "hwndActive", "hwndFocus", "hwndCapture", "hwndMenuOwner",
        "hwndMoveSize", "hwndCaret", "left", "top", "right", "bottom"})
    public static class GuiThreadInfo extends Structure {
        public int cbSize;
        public int flags;
        public Pointer hwndActive, hwndFocus, hwndCapture, hwndMenuOwner, hwndMoveSize, hwndCaret;
        public int left, top, right, bottom;
    }

    private interface User32 extends Library {
        Pointer GetForegroundWindow();

        int GetWindowThreadProcessId(Pointer hwnd, int[] pid);

        boolean GetGUIThreadInfo(int threadId, GuiThreadInfo info);

        int GetClassNameW(Pointer hwnd, char[] buf, int max);
    }

    private static final Set<String> DESKTOP = Set.of("Progman", "WorkerW", "Shell_TrayWnd");
    private final User32 user32 = Native.load("user32", User32.class, W32APIOptions.UNICODE_OPTIONS);

    @Override
    public Result focusedTextInput() {
        try {
            Pointer fg = user32.GetForegroundWindow();
            if (fg == null) return Result.UNKNOWN;
            int thread = user32.GetWindowThreadProcessId(fg, new int[1]);
            GuiThreadInfo info = new GuiThreadInfo();
            info.cbSize = info.size();
            if (thread == 0 || !user32.GetGUIThreadInfo(thread, info)) return Result.UNKNOWN;
            if (info.hwndCaret != null) return Result.YES;
            char[] cls = new char[64];
            int n = user32.GetClassNameW(fg, cls, cls.length);
            return n > 0 && DESKTOP.contains(new String(cls, 0, n)) ? Result.NO : Result.UNKNOWN;
        } catch (Throwable e) {
            return Result.UNKNOWN;
        }
    }
}
