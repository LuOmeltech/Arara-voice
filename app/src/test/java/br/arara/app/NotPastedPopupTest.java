package br.arara.app;

import br.arara.app.demo.DemoCore;
import br.arara.core.DictationState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Timer e ações do aviso "Não colou", sem janela e com relógio falso. */
class NotPastedPopupTest {
    private long now;
    private final List<String> copied = new ArrayList<>();

    private NotPastedPopup popup() {
        NotPastedPopup p = new NotPastedPopup(new DemoCore().settings());
        p.clock = () -> now;
        p.copier = copied::add;
        p.windowed = false;
        return p;
    }

    @Test
    void closesAfterFiveSeconds() {
        NotPastedPopup p = popup();
        p.show("oi");
        now += 4900;
        p.tick(now);
        assertTrue(p.isOpen());
        now += 200;
        p.tick(now);
        assertFalse(p.isOpen());
    }

    @Test
    void hoverPausesTheCountdownUntilTheMouseLeaves() {
        NotPastedPopup p = popup();
        p.show("oi");
        now += 2000;
        p.tick(now);
        p.setHover(true);
        for (int i = 0; i < 10; i++) { // 10 s com o mouse em cima, em quadros de 1 s
            now += 1000;
            p.tick(now);
        }
        assertTrue(p.isOpen());
        assertEquals(3000, p.remainingMs());
        p.setHover(false);
        now += 3100;
        p.tick(now);
        assertFalse(p.isOpen());
    }

    @Test
    void copyPutsWholeTextOnClipboardThenClosesInAboutOneAndAHalfSeconds() {
        NotPastedPopup p = popup();
        String longo = "um dois três ".repeat(40).strip();
        p.show(longo);
        now += 500;
        p.tick(now);
        p.copy();
        assertEquals(List.of(longo), copied, "copia o texto inteiro");
        assertTrue(p.isCopied());
        assertEquals(NotPastedPopup.COPIED_MS, p.remainingMs());
        p.setHover(true); // depois de copiar, o mouse em cima não segura o aviso
        now += 1400;
        p.tick(now);
        assertTrue(p.isOpen());
        now += 200;
        p.tick(now);
        assertFalse(p.isOpen());
    }

    @Test
    void closeButtonAndNewDictationDismiss() {
        NotPastedPopup p = popup();
        p.show("oi");
        p.dismiss();
        assertFalse(p.isOpen());
        p.show("de novo");
        assertTrue(p.isOpen());
        p.onState(DictationState.LISTENING);
        assertFalse(p.isOpen());
    }

    @Test
    void settingOffIgnoresTheEvent() {
        DemoCore core = new DemoCore();
        core.settings().save(core.settings().load().withWarnNoPaste(false));
        NotPastedPopup p = new NotPastedPopup(core.settings());
        p.windowed = false;
        p.onPasteMissed("oi");
        assertFalse(p.isOpen());
        core.settings().save(core.settings().load().withWarnNoPaste(true));
        p.onPasteMissed("oi");
        assertTrue(p.isOpen());
        p.dismiss();
    }
}
