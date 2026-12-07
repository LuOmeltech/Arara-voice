package br.arara.core;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import java.util.Set;

/**
 * macOS: Accessibility API (ApplicationServices) via JNA. Pega o elemento em foco do sistema e vê se aceita texto.
 * Sem a permissão de Acessibilidade (ou em qualquer erro) devolve UNKNOWN.
 */
final class MacFocusProbe implements FocusProbe {
    private interface AX extends Library {
        boolean AXIsProcessTrusted();

        Pointer AXUIElementCreateSystemWide();

        int AXUIElementCopyAttributeValue(Pointer element, Pointer attribute, PointerByReference value);

        int AXUIElementIsAttributeSettable(Pointer element, Pointer attribute, IntByReference settable);
    }

    private interface CF extends Library {
        Pointer CFStringCreateWithCString(Pointer alloc, String s, int encoding);

        boolean CFStringGetCString(Pointer s, byte[] buffer, long size, int encoding);

        void CFRelease(Pointer p);
    }

    private static final int UTF8 = 0x08000100;
    private static final int OK = 0;
    private static final int NO_VALUE = -25212; // kAXErrorNoValue: nada em foco
    private static final Set<String> TEXT_ROLES = Set.of("AXTextField", "AXTextArea", "AXComboBox", "AXSearchField");

    // Só estes papéis contam como "claramente não editável". Grupos, áreas web e janelas (Chrome/Electron sem
    // acessibilidade ligada) ficam UNKNOWN: melhor não avisar do que avisar errado.
    private static final Set<String> NOT_EDITABLE = Set.of("AXButton", "AXStaticText", "AXImage", "AXMenuItem",
            "AXMenuBarItem", "AXMenu", "AXMenuBar", "AXCheckBox", "AXRadioButton", "AXList", "AXRow", "AXCell",
            "AXOutline", "AXTable", "AXToolbar", "AXPopUpButton", "AXLink", "AXSlider", "AXTabGroup");

    private final AX ax = Native.load("ApplicationServices", AX.class);
    private final CF cf = Native.load("CoreFoundation", CF.class);
    private final Pointer attrFocused = str("AXFocusedUIElement");
    private final Pointer attrRole = str("AXRole");
    private final Pointer attrSelRange = str("AXSelectedTextRange");
    private final Pointer attrValue = str("AXValue");

    private Pointer str(String s) {
        return cf.CFStringCreateWithCString(null, s, UTF8);
    }

    @Override
    public synchronized Result focusedTextInput() {
        try {
            if (!ax.AXIsProcessTrusted()) return Result.UNKNOWN;
            Pointer system = ax.AXUIElementCreateSystemWide();
            if (system == null) return Result.UNKNOWN;
            try {
                PointerByReference focused = new PointerByReference();
                int err = ax.AXUIElementCopyAttributeValue(system, attrFocused, focused);
                if (err == NO_VALUE) return Result.NO;
                if (err != OK || focused.getValue() == null) return Result.UNKNOWN;
                Pointer element = focused.getValue();
                try {
                    return classify(element);
                } finally {
                    cf.CFRelease(element);
                }
            } finally {
                cf.CFRelease(system);
            }
        } catch (Throwable e) {
            return Result.UNKNOWN;
        }
    }

    private Result classify(Pointer element) {
        String role = role(element);
        if (role != null && TEXT_ROLES.contains(role)) return Result.YES;
        if (has(element, attrSelRange)) return Result.YES; // campo de texto de verdade (inclusive web e Electron)
        IntByReference settable = new IntByReference();
        if (ax.AXUIElementIsAttributeSettable(element, attrValue, settable) == OK && settable.getValue() != 0) {
            return Result.YES;
        }
        return role != null && NOT_EDITABLE.contains(role) ? Result.NO : Result.UNKNOWN;
    }

    private boolean has(Pointer element, Pointer attr) {
        PointerByReference out = new PointerByReference();
        if (ax.AXUIElementCopyAttributeValue(element, attr, out) != OK) return false;
        if (out.getValue() != null) cf.CFRelease(out.getValue());
        return true;
    }

    private String role(Pointer element) {
        PointerByReference out = new PointerByReference();
        if (ax.AXUIElementCopyAttributeValue(element, attrRole, out) != OK || out.getValue() == null) return null;
        Pointer value = out.getValue();
        try {
            byte[] buf = new byte[128];
            if (!cf.CFStringGetCString(value, buf, buf.length, UTF8)) return null;
            int n = 0;
            while (n < buf.length && buf[n] != 0) n++;
            return new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8);
        } finally {
            cf.CFRelease(value);
        }
    }
}
