package br.arara.app;

import br.arara.core.DictationListener;
import br.arara.core.DictationState;
import br.arara.core.SettingsStore;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JWindow;
import javax.swing.Timer;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GradientPaint;
import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Aviso "Não colou": depois do ditado, se não havia campo de texto em foco, mostra o texto com um botão Copiar, no
 * mesmo lugar e com a mesma largura do pop-up de gravação. Some sozinho em 5 s (a contagem pausa com o mouse em
 * cima); "Copiar" copia o texto inteiro e fecha em ~1,5 s. Não rouba o foco. O ditado já está no Histórico.
 */
final class NotPastedPopup implements DictationListener {
    static final int WIDTH = RecordingPopup.WIDTH, HEIGHT = RecordingPopup.HEIGHT;
    static final int OPEN_MS = 5000, COPIED_MS = 1500, TICK_MS = 33;
    private static final int BOX_X = 24, BOX_Y = 68, BOX_W = 452, BOX_H = 64;

    private final SettingsStore settings;
    private final Ui.Round view = new Ui.Round(null, Theme.SURFACE, Theme.BORDER, 32);
    private final Ui.Badge badge = new Ui.Badge();
    private final JLabel title = Ui.label("Não deu para colar", Theme.bold(15), Theme.TEXT);
    private final JLabel support = Ui.label(" ", Theme.regular(12), Theme.TEXT_SOFT);
    private final JTextArea body = new JTextArea();
    private final JScrollPane scroll = new JScrollPane(body);
    private final ActionButton copy = new ActionButton();
    private final JLabel close = new JLabel("×", JLabel.CENTER);
    private final Bar bar = new Bar();
    private final Timer timer = new Timer(TICK_MS, e -> tick(now()));

    /** Relógio em ms e destino da cópia: o teste troca os dois. */
    LongSupplier clock = () -> System.nanoTime() / 1_000_000;
    Consumer<String> copier = t -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(t), null);

    /** Falso nos testes: nenhuma janela de verdade abre na tela. */
    boolean windowed = true;
    private JWindow window;
    private String text = "";
    private boolean open, copied, hover;
    private long remaining, last;

    NotPastedPopup(SettingsStore settings) {
        this.settings = settings;
        view.setSize(WIDTH, HEIGHT);
        view.setPreferredSize(new Dimension(WIDTH, HEIGHT));

        badge.set("Não colou", Theme.SKY_YELLOW, true);
        badge.setForeground(Theme.TEXT_DARK); // texto e bolinha escuros sobre o amarelo, em qualquer tema
        badge.setBounds(24, 16, 92, 24);
        title.setBounds(126, 17, 240, 22);
        support.setBounds(24, 46, 452, 16);

        body.setEditable(false);
        body.setFocusable(false);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setOpaque(false);
        body.setForeground(Theme.TEXT);
        body.setFont(Theme.regular(13));
        body.setBorder(javax.swing.BorderFactory.createEmptyBorder(2, 0, 2, 0));
        scroll.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 16, 0, 4));
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        JScrollBar vsb = scroll.getVerticalScrollBar();
        vsb.setUI(new ThinBar());
        vsb.setPreferredSize(new Dimension(8, 0));
        vsb.setOpaque(false);
        scroll.setViewportBorder(null);
        Box box = new Box();
        box.setBounds(BOX_X, BOX_Y, BOX_W, BOX_H);
        scroll.setBounds(0, 0, BOX_W, BOX_H);
        box.add(scroll);

        copy.setBounds(380, 12, 70, 28);
        copy.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { copy(); }
        });
        copy.getAccessibleContext().setAccessibleName("Copiar");

        close.setFont(Theme.regular(22));
        close.setForeground(Theme.TEXT_SOFT);
        close.setBounds(456, 12, 28, 28);
        close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        close.getAccessibleContext().setAccessibleName("Fechar");
        close.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { dismiss(); }
            @Override public void mouseEntered(MouseEvent e) { close.setForeground(Theme.TEXT); }
            @Override public void mouseExited(MouseEvent e) { close.setForeground(Theme.TEXT_SOFT); }
        });
        bar.setBounds(24, 140, 452, 4);

        for (JComponent c : new JComponent[] {badge, title, support, box, copy, close, bar}) view.add(c);
        view.getAccessibleContext().setAccessibleName("Não deu para colar");
        timer.setCoalesce(true);
        render();
    }

    /** O conteúdo, separado da janela para poder ser desenhado em teste sem tela. */
    JComponent view() { return view; }

    boolean isOpen() { return open; }
    boolean isCopied() { return copied; }
    long remainingMs() { return remaining; }
    String text() { return text; }

    @Override
    public void onState(DictationState s) {
        if (s == DictationState.LISTENING) dismiss(); // ditado novo: o aviso anterior sai da frente
    }

    @Override
    public void onPasteMissed(String text) {
        if (!settings.load().warnNoPaste() || text == null || text.isBlank()) return;
        show(text);
    }

    /** Abre (ou reabre) o aviso com o texto, sem criar janela. */
    void show(String text) {
        this.text = text;
        open = true;
        copied = false;
        hover = false;
        remaining = OPEN_MS;
        last = now();
        body.setText(text);
        body.setCaretPosition(0);
        scroll.getVerticalScrollBar().setValue(0);
        render();
        showWindow();
    }

    /** "Copiar": copia o texto inteiro, o botão vira "Copiado!" e a barra encurta para ~1,5 s. */
    void copy() {
        if (!open || copied) return;
        try {
            copier.accept(text);
        } catch (RuntimeException e) { // clipboard ocupado por outro app: segue aberto para tentar de novo
            return;
        }
        copied = true;
        remaining = Math.min(remaining, COPIED_MS);
        render();
    }

    void setHover(boolean h) { hover = h; }

    /** Avança a contagem até {@code nowMs}. Pausada com o mouse em cima, mas só antes de copiar. */
    void tick(long nowMs) {
        long dt = Math.max(0, nowMs - last);
        last = nowMs;
        if (!open) return;
        if (window != null && window.isVisible()) hover = pointerInside();
        if (!(hover && !copied)) remaining -= dt;
        if (remaining <= 0) {
            dismiss();
            return;
        }
        bar.fraction = remaining / (double) OPEN_MS;
        bar.repaint();
    }

    void dismiss() {
        open = false;
        timer.stop();
        if (window != null) window.setVisible(false);
    }

    private boolean pointerInside() {
        try {
            PointerInfo p = MouseInfo.getPointerInfo();
            return p != null && window.getBounds().contains(p.getLocation());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private long now() { return clock.getAsLong(); }

    private void render() {
        title.setText(copied ? "Copiado! Já pode colar" : "Não deu para colar");
        support.setText(copied ? "O ditado está na área de transferência. É só colar onde quiser."
                : "Nenhum campo de texto estava selecionado. Seu texto está aqui:");
        copy.copied = copied;
        copy.setBounds(copied ? 358 : 380, 12, copied ? 92 : 70, 28);
        copy.setCursor(Cursor.getPredefinedCursor(copied ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
        copy.getAccessibleContext().setAccessibleName(copied ? "Copiado!" : "Copiar");
        bar.fraction = Math.max(0, Math.min(1, remaining / (double) OPEN_MS));
        view.repaint();
    }

    private void showWindow() {
        if (!windowed || GraphicsEnvironment.isHeadless()) return;
        if (window == null) {
            window = RecordingPopup.newCardWindow(WIDTH, HEIGHT);
            window.setContentPane(view);
            window.setSize(WIDTH, HEIGHT);
        }
        RecordingPopup.placeCard(window, WIDTH, HEIGHT);
        if (!window.isVisible()) window.setVisible(true);
        timer.start();
    }

    /** Botão "Copiar" (verde cheio) / "Copiado!" (verde suave, sem clique). */
    private static final class ActionButton extends JComponent {
        boolean copied;

        @Override
        public javax.accessibility.AccessibleContext getAccessibleContext() {
            if (accessibleContext == null) {
                accessibleContext = new AccessibleJComponent() {
                    @Override public javax.accessibility.AccessibleRole getAccessibleRole() {
                        return javax.accessibility.AccessibleRole.PUSH_BUTTON;
                    }
                };
            }
            return accessibleContext;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            int w = getWidth(), h = getHeight();
            g2.setColor(copied ? Theme.alpha(Theme.READY, 45) : Theme.PRIMARY);
            g2.fillRoundRect(0, 0, w, h, h, h);
            g2.setFont(Theme.bold(12));
            g2.setColor(copied ? Theme.READY : Theme.ON_PRIMARY);
            String t = copied ? "Copiado!" : "Copiar";
            java.awt.FontMetrics fm = g2.getFontMetrics();
            g2.drawString(t, (w - fm.stringWidth(t)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }

    /** Barra de tempo: trilha na cor da borda e o que resta em verde. */
    private static final class Bar extends JComponent {
        double fraction = 1;

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            int w = getWidth(), h = getHeight();
            g2.setColor(Theme.BORDER);
            g2.fillRoundRect(0, 0, w, h, h, h);
            g2.setColor(Theme.ACTIVE);
            g2.fillRoundRect(0, 0, (int) Math.round(w * fraction), h, h, h);
            g2.dispose();
        }
    }

    /** Caixa do texto: fundo do tema, borda e um fade embaixo quando ainda tem texto para rolar. */
    private final class Box extends JPanel {
        Box() {
            super(null);
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            g2.setColor(Theme.BG);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            g2.dispose();
        }

        @Override
        protected void paintChildren(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 12, 12));
            super.paintChildren(g2);
            JScrollBar sb = scroll.getVerticalScrollBar();
            boolean more = sb.isVisible() && sb.getValue() + sb.getModel().getExtent() < sb.getMaximum() - 1;
            if (more) {
                int fh = 22;
                g2.setPaint(new GradientPaint(0, getHeight() - fh, Theme.alpha(Theme.BG, 0), 0, getHeight(), Theme.BG));
                g2.fillRect(0, getHeight() - fh, getWidth(), fh);
            }
            g2.dispose();
            Graphics2D b = Ui.smooth(g);
            b.setColor(Theme.BORDER);
            b.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            b.dispose();
        }
    }

    /** Barra de rolagem fina (4 px), sem setas nem trilha. */
    private static final class ThinBar extends BasicScrollBarUI {
        @Override protected javax.swing.JButton createDecreaseButton(int o) { return zero(); }
        @Override protected javax.swing.JButton createIncreaseButton(int o) { return zero(); }

        private javax.swing.JButton zero() {
            javax.swing.JButton b = new javax.swing.JButton();
            b.setPreferredSize(new Dimension(0, 0));
            return b;
        }

        @Override protected void paintTrack(Graphics g, JComponent c, Rectangle r) { }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty()) return;
            Graphics2D g2 = Ui.smooth(g);
            g2.setColor(Theme.alpha(Theme.TEXT_SOFT, 150));
            g2.fillRoundRect(r.x + (r.width - 4) / 2, r.y + 2, 4, Math.max(8, r.height - 4), 4, 4);
            g2.dispose();
        }
    }

}
