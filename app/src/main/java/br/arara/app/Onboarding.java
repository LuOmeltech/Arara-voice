package br.arara.app;

import br.arara.core.AraraCore;
import br.arara.core.DictationEngine;
import br.arara.core.DictationListener;
import br.arara.core.DictationState;
import br.arara.core.Settings;
import br.arara.core.SettingsStore;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.extras.FlatSVGIcon;

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.LinearGradientPaint;
import java.awt.RenderingHints;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.font.TextAttribute;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Primeira execução (design "11 · Primeira execução"): 6 passos numa janela de 1100x683 de conteúdo, com o
 * download do modelo em segundo plano. Posições absolutas, copiadas do design; a janela não muda de tamanho.
 */
final class Onboarding extends JPanel implements DictationListener {
    static final String[] STEPS = {"Boas-vindas", "Modelo de voz", "Microfone", "Atalho", "Primeiro ditado", "Pronto"};
    static final int WIDTH = 1100, HEIGHT = 683;
    /** Barra lateral; a área principal começa em x=272 no design, que aqui é MX dentro do conteúdo. */
    private static final int SIDE = 233, MX = 39, MW = 788;
    // LINUXKEY e PASTE são páginas extras (só Linux Wayland); a ordem na tela vem de `order`.
    private static final int WELCOME = 0, MODEL = 1, MIC = 2, HOTKEY = 3, DICTATION = 4, READY = 5, LINUXKEY = 6, PASTE = 7;
    static final BufferedImage NUVEM = Arara.read("sprites/nuvem.png");
    static final BufferedImage NUVEM_PEQ = Arara.read("sprites/nuvem_peq.png");
    static final BufferedImage MORROS = Arara.read("sprites/morros.png");
    static final Color[] SKY = colors(0x1557B8, 0x1C72CF, 0x3E9BE6, 0x8FD3EC, 0xC2EF8A, 0xD8F6A0);
    static final Color[] CLOUDY = colors(0x3A5068, 0x56708A, 0x8EA3A8, 0xB6C4A0);
    private static final String[] PHRASES = {
            "“Cria uma função que soma dois números”", "“Lembrete: revisar o pull request amanhã”",
            "“Bom dia, pessoal! A reunião mudou para as dez.”", "“Comprar pão de queijo e café no caminho”"};
    /** ~1,5 s de voz (blocos de 32 ms) para dizer "Ouvi você!" e ~2 s de zeros absolutos para dizer "bloqueado". */
    private static final int HEARD_CHUNKS = 45, BLOCKED_CHUNKS = 62;
    private static final float VOICE_LEVEL = 0.45f;

    enum Mark { DONE, CURRENT, TODO }

    /** Sessão Linux (null fora do Linux): decide os passos extras. */
    record Linux(boolean wayland, boolean gnome, boolean kde) {
        static Linux detect() {
            if (!AraraCore.LINUX) return null;
            String d = System.getenv("XDG_CURRENT_DESKTOP");
            d = d == null ? "" : d.toUpperCase();
            return new Linux(AraraCore.wayland(), d.contains("GNOME"), d.contains("KDE"));
        }

        /** Comando que o atalho do sistema deve chamar: AppImage se for o caso, senão "arara". */
        static String command() {
            String l = System.getenv("APPIMAGE");
            if (l == null || l.isBlank()) l = "arara";
            return (l.contains(" ") ? "\"" + l + "\"" : l) + " --alternar";
        }
    }

    static Mark mark(int step, int current) {
        return step < current ? Mark.DONE : step == current ? Mark.CURRENT : Mark.TODO;
    }

    /** Só quem nunca salvou configuração vê a primeira execução. */
    static boolean firstRun(Path dataDir) {
        return !Files.exists(dataDir.resolve("config.json"));
    }

    /** Abre o microfone para o teste ({@code AraraCore::listen}); fechar o retorno solta o microfone. */
    interface MicSource {
        AutoCloseable open(String microphone, Consumer<short[]> onChunk) throws Exception;
    }

    private final DictationEngine engine;
    private final SettingsStore settings;
    final ModelDownload download;
    private final MicSource micSource;
    private final BooleanSupplier hotkeyAccess;
    private final Runnable onDone;
    private final JPanel[] pages = new JPanel[PASTE + 1];
    private final Sky[] skies = new Sky[PASTE + 1];
    /** Páginas na ordem em que aparecem, e seus nomes na barra lateral. */
    private final int[] order;
    private final String[] names;
    private final Linux linux;
    private final Timer anim = new Timer(33, e -> tick());
    int step = -1, tick;

    // cabeçalho e rodapé (iguais em todos os passos)
    private final JLabel stepLabel = Ui.label("", tracked(Theme.extrabold(12), 1.5f), Theme.ACTIVE);
    private final JLabel title = Ui.label("", Theme.extrabold(32), Theme.TEXT);
    private final JLabel subtitle = Ui.label("", Theme.regular(15), Theme.TEXT_SOFT);
    private final JButton skip = new JButton("Pular por agora");
    private final JButton back = pill("Voltar", Ui.Kind.OUTLINE, 15);
    private final JButton next = pill("Continuar", Ui.Kind.PRIMARY, 15);
    private final Sidebar sidebar = new Sidebar();

    // passo 2
    private final Chip packageChip = new Chip("", Theme.TEXT_DARK, Color.WHITE, 30, 12, Theme.LIME, null);
    private final Chip waitingChip = new Chip("esperando a internet…", new Color(0xCC0B140D, true), Color.WHITE, 28, 12,
            Theme.SKY_YELLOW, null);
    private final JLabel percent = Ui.label("", Theme.display(64), Theme.TEXT);
    private final JLabel megabytes = Ui.label("", Theme.extrabold(18), Theme.TEXT);
    private final JLabel speed = Ui.label("", Theme.semibold(15), Theme.TEXT_SOFT);
    private final Chip goOn = new Chip("Pode seguir: o download continua", Theme.SELECTED, Theme.READY, 30, 12, Theme.READY, null);
    private final Bar bar = new Bar();
    private Ui.Round lightCard;
    private ErrorBox netError;

    // passo 3
    final Arara arara = new Arara(5);
    private final Waves araraWaves = new Waves(24, 4, 3, 26);
    private final Waves liveWaves = new Waves(54, 4, 4, 64);
    private final Chip heardChip = new Chip("Ouvi você!", Theme.SELECTED, Theme.READY, 30, 13, Theme.READY, null);
    private final JLabel heardNote = Ui.label("nível bom · fale normal, sem gritar", Theme.semibold(13), Theme.TEXT_SOFT);
    private final JLabel talkNote = Ui.label("Fale alguma coisa para testar…", Theme.semibold(13), Theme.TEXT_SOFT);
    private final JLabel noSignal = Ui.label("Sem sinal do microfone", Theme.bold(14), Theme.ERROR);
    private JLabel micHint;
    private ErrorBox micError;
    private AutoCloseable mic;
    private float level;
    private int voiced, zeros;
    boolean heard, blocked, anySound;

    // passo 4
    private final Chip tryChip = new Chip("Experimente agora: aperte as teclas", Theme.BG, Theme.TEXT_SOFT, 30, 12, Theme.HIGHLIGHT,
            Theme.BORDER);
    final Set<String> held = new HashSet<>();
    boolean hotkeyWorked;
    private Ui.Round spaceWarning;
    private JLabel spaceText;
    private static final String SPACE_TEXT = "Se este atalho digitar um espaço em algum app, troque por outro.";
    /** macOS sem Acessibilidade: o atalho global não registra e o colar não funciona. */
    private ErrorBox accessError;
    boolean noAccess;
    private final KeyEventDispatcher keyWatch = e -> {
        if (step == HOTKEY) {
            String k = keyName(e.getKeyCode());
            if (e.getID() == KeyEvent.KEY_PRESSED && k != null) held.add(k);
            if (e.getID() == KeyEvent.KEY_RELEASED) held.remove(k);
            pages[HOTKEY].repaint();
        }
        return false;
    };

    // passo 5
    final JTextPane practice = new JTextPane();
    private final Chip pasted = new Chip("Colado", Theme.SELECTED, Theme.READY, 26, 12, Theme.READY, null);
    private final JLabel pastedTime = Ui.label("", Theme.bold(12), Theme.TEXT_SOFT);
    private final JPanel waitModel = new JPanel(null);
    private final JLabel waitDetail = Ui.label("", Theme.semibold(14), Theme.TEXT_SOFT);
    private final Bar waitBar = new Bar();
    private final Chip[] suggestions = new Chip[2];
    private JButton waitLight;
    private long transcribeStart;
    private int phrase;

    /** @param hotkeyAccess atalho global funcionando ({@code AraraCore::hotkeyActive}: só consulta) */
    Onboarding(DictationEngine engine, SettingsStore settings, ModelDownload download, MicSource micSource,
            BooleanSupplier hotkeyAccess, Runnable onDone) {
        this(engine, settings, download, micSource, hotkeyAccess, onDone, Linux.detect());
    }

    Onboarding(DictationEngine engine, SettingsStore settings, ModelDownload download, MicSource micSource,
            BooleanSupplier hotkeyAccess, Runnable onDone, Linux linux) {
        super(null);
        this.linux = linux;
        boolean extra = linux != null && linux.wayland(), paste = extra && linux.gnome();
        // GNOME: o Arara já criou o atalho do sistema, então o passo de criar à mão sai.
        order = paste && AraraCore.systemShortcut() ? new int[] {WELCOME, MODEL, MIC, HOTKEY, PASTE, DICTATION, READY}
                : paste ? new int[] {WELCOME, MODEL, MIC, HOTKEY, LINUXKEY, PASTE, DICTATION, READY}
                : extra ? new int[] {WELCOME, MODEL, MIC, HOTKEY, LINUXKEY, DICTATION, READY} : new int[] {0, 1, 2, 3, 4, 5};
        names = new String[order.length];
        for (int i = 0; i < order.length; i++) {
            names[i] = order[i] == LINUXKEY ? "Atalho no Linux" : order[i] == PASTE ? "Permitir colar" : STEPS[order[i]];
        }
        this.engine = engine;
        this.settings = settings;
        this.download = download;
        this.micSource = micSource;
        this.hotkeyAccess = hotkeyAccess;
        this.onDone = onDone;
        setBackground(Theme.BG);
        setPreferredSize(new Dimension(WIDTH, HEIGHT));

        sidebar.setBounds(0, 0, SIDE, HEIGHT);
        add(sidebar);
        JPanel content = new JPanel(null);
        content.setOpaque(false);
        content.setBounds(SIDE, 0, WIDTH - SIDE, HEIGHT);
        add(content);

        // Os componentes adicionados primeiro ficam por cima: cabeçalho e rodapé antes das páginas.
        put(content, stepLabel, MX, 32, 300, 18);
        put(content, title, MX, 52, 700, 44);
        put(content, subtitle, MX, 98, 760, 22);
        skip.setFont(Theme.semibold(13));
        skip.setForeground(Theme.TEXT_SOFT);
        skip.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        skip.setMargin(new Insets(2, 6, 2, 6));
        skip.setToolTipText("Usa as configurações padrão; o download continua em segundo plano");
        skip.addActionListener(e -> finish());
        Dimension sd = skip.getPreferredSize();
        put(content, skip, 711 - 6, 30 - 3, sd.width, sd.height);
        back.addActionListener(e -> show(order[pos() - 1]));
        put(content, back, MX, 607, 112, 48);
        next.addActionListener(e -> {
            if (step == READY) finish();
            else show(order[pos() + 1]);
        });
        next.setIcon(arrowCircle());
        next.setHorizontalTextPosition(SwingConstants.LEADING);
        next.setHorizontalAlignment(SwingConstants.LEFT);
        next.setMargin(new Insets(0, 26, 0, 6));
        put(content, new Dots(), 327, 628, 200, 6);
        put(content, next, MX + MW - 200, 607, 200, 48);

        for (int i = 0; i < pages.length; i++) {
            pages[i] = new JPanel(null);
            pages[i].setOpaque(false);
            pages[i].setVisible(false);
            put(content, pages[i], 0, 0, WIDTH - SIDE, HEIGHT);
        }
        welcome(pages[WELCOME]);
        model(pages[MODEL]);
        microphone(pages[MIC]);
        hotkey(pages[HOTKEY]);
        dictation(pages[DICTATION]);
        ready(pages[READY]);
        linuxKey(pages[LINUXKEY]);
        pasteStep(pages[PASTE]);

        download.addListener(this::refresh);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyWatch);
        // Janela escondida na bandeja: solta o microfone; de volta ao passo 3, testa de novo.
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (!isShowing()) {
                stopMic();
                anim.stop();
            } else if (step >= 0) {
                anim.start();
                if (step == MIC) startMic();
            }
        });
        show(WELCOME);
    }

    // ------------------------------------------------------------------ navegação

    /** Posição do passo atual na lista exibida (0 antes de começar). */
    private int pos() {
        for (int i = 0; i < order.length; i++) if (order[i] == step) return i;
        return 0;
    }

    void show(int index) {
        if (step == MIC && index != MIC) stopMic();
        step = index;
        for (int i = 0; i < pages.length; i++) pages[i].setVisible(i == index);
        boolean header = index != WELCOME;
        stepLabel.setVisible(header && index != READY);
        title.setVisible(header);
        subtitle.setVisible(header);
        stepLabel.setText("PASSO " + (pos() + 1) + " DE " + order.length);

        back.setVisible(index != WELCOME);
        int w = index == WELCOME ? 170 : 200;
        String cta = index == WELCOME ? "Começar" : index == READY ? "Começar a ditar" : index == LINUXKEY ? "Já criei" : "Continuar";
        next.setText(cta);
        next.setBounds(MX + MW - w, 607, w, 48);
        Insets in = next.getInsets();
        next.setIconTextGap(w - in.left - in.right - 36 - next.getFontMetrics(next.getFont()).stringWidth(cta));
        if (getRootPane() != null) getRootPane().setDefaultButton(next); // Enter = Começar / Continuar
        if (index == MIC) startMic();
        if (index == HOTKEY) {
            held.clear();
            noAccess = !hotkeyAccess.getAsBoolean();
        }
        refresh();
        if (isShowing()) anim.start();
        if (index == DICTATION) SwingUtilities.invokeLater(practice::requestFocusInWindow);
    }

    /** Concluir ou pular: grava a configuração (é o que marca a primeira execução como feita) e vai para o Início. */
    private void finish() {
        stopMic();
        anim.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyWatch);
        settings.save(settings.load());
        onDone.run();
    }

    /** A janela ganhou ou perdeu o foco. Voltando dos ajustes do sistema, o teste do microfone ou do atalho roda de novo. */
    void windowFocus(boolean gained) {
        held.clear();
        if (gained && step == MIC && blocked) startMic();
        if (gained && step == HOTKEY && noAccess) {
            noAccess = !hotkeyAccess.getAsBoolean();
            refresh();
        }
        repaint();
    }

    /** Relê configuração e download e atualiza os textos de todos os passos. */
    void refresh() {
        Settings s = settings.load();
        ModelDownload.Phase ph = download.phase;
        boolean paused = ph == ModelDownload.Phase.PAUSED || ph == ModelDownload.Phase.FAILED;
        boolean ready = ph == ModelDownload.Phase.READY;
        String keys = spoken(s.hotkey());
        switch (step) {
            case MODEL -> {
                title.setText(ready ? "Modelo de voz pronto" : "Baixando o modelo de voz");
                subtitle.setText(switch (s.model()) {
                    case PRECISO -> "large-v3-turbo: o mais preciso para português. Baixa uma vez só e fica no seu PC.";
                    case EQUILIBRADO -> "small: equilíbrio entre precisão e velocidade. Baixa uma vez só e fica no seu PC.";
                    case RAPIDO -> "parakeet-tdt-v3: muito rápido e bom em português. Usa mais memória (≈3 GB). Baixa uma vez só.";
                    case LEVE -> "base: o modelo leve, rápido de baixar. Dá para trocar depois, em Configurações.";
                });
            }
            case MIC -> {
                title.setText("Fale qualquer coisa");
                subtitle.setText("Vamos ver se o Arara está te ouvindo bem. Fale como se fosse ditar de verdade.");
            }
            case HOTKEY -> {
                title.setText("Seu atalho");
                subtitle.setText("Aperte em qualquer janela para começar a ouvir. Aperte de novo para colar o texto.");
            }
            case LINUXKEY -> {
                title.setText("Seu atalho no Linux");
                subtitle.setText("No Wayland o sistema não deixa o Arara ouvir teclas. Crie um atalho que chame o comando abaixo.");
            }
            case PASTE -> {
                title.setText("Permitir colar sozinho");
                subtitle.setText("Para colar o texto no app onde você está, o GNOME pede sua permissão uma única vez.");
            }
            case READY -> {
                title.setText("Tudo pronto! Escolha a sua arara.");
                subtitle.setText("É só o visual: o ditado é igual com todas. Dá para trocar depois em Configurações › Aparência.");
            }
            case DICTATION -> {
                title.setText("Seu primeiro ditado");
                subtitle.setText("Clique na caixa, aperte " + keys + ", fale e aperte de novo. O texto aparece aqui sozinho.");
            }
            default -> { }
        }

        // passo 2
        int pct = (int) Math.floor(download.fraction() * 100);
        String size = download.total > 0 ? Math.round(download.total / 1e6) + " MB" : sizeOf(s.model());
        packageChip.setText(Ui.modelName(s.model()) + " · " + size);
        packageChip.setSize(packageChip.getPreferredSize());
        skies[MODEL].stops = paused ? CLOUDY : SKY;
        waitingChip.setVisible(ph == ModelDownload.Phase.PAUSED);
        packageChip.setVisible(!paused);
        fit(percent, pct + "%");
        percent.setForeground(paused ? Theme.TEXT_SOFT : Theme.TEXT);
        int infoX = Math.max(MX + 150, MX + percent.getWidth() + 22);
        megabytes.setLocation(infoX, megabytes.getY());
        speed.setLocation(infoX, speed.getY());
        if (ready) {
            fit(megabytes, (download.total > 0 ? Math.round(download.total / 1e6) + " MB" : size) + " · no seu PC");
            fit(speed, "pronto para ditar");
        } else if (paused) {
            fit(megabytes, ModelDownload.mb(download.done, download.total) + " · pausado");
            fit(speed, ph == ModelDownload.Phase.FAILED ? "não consegui carregar o modelo" : "continua sozinho quando a conexão voltar");
        } else if (download.done == 0) {
            fit(megabytes, "Preparando…");
            fit(speed, "conectando ao servidor de modelos");
        } else {
            fit(megabytes, ModelDownload.mb(download.done, download.total));
            fit(speed, ModelDownload.detail(download.speed, download.done, download.total));
        }
        goOn.setText(ready ? "Modelo pronto" : "Pode seguir: o download continua");
        goOn.check = ready;
        goOn.setSize(goOn.getPreferredSize());
        goOn.setVisible(!paused);
        bar.value = download.fraction();
        bar.paused = paused;
        lightCard.setVisible(!paused && !ready && s.model() == Settings.Model.PRECISO);
        netError.setVisible(paused);
        if (ph == ModelDownload.Phase.FAILED) {
            netError.set("Não consegui carregar o modelo", "Tente de novo. Se continuar, use o modelo leve, em Configurações. Detalhe: " + download.error);
        } else {
            netError.set("Sem conexão com a internet",
                    "O download parou, mas nada se perdeu. Assim que a internet voltar, ele continua de onde parou.");
        }

        // passo 3
        refreshMic();

        // passo 4
        String solo = SettingsPage.soloWarning(s.hotkey());
        fit(spaceText, "<html>" + (solo != null ? solo : SPACE_TEXT).replace(". ", ".<br>"));
        spaceText.setSize(spaceText.getPreferredSize());
        spaceText.setLocation(62, 36 - spaceText.getHeight() / 2);
        spaceWarning.setVisible(!noAccess && (solo != null || s.hotkey().endsWith("+Space")));
        accessError.setVisible(noAccess);
        tryChip.setText(hotkeyWorked ? "Funcionou! Seu atalho está pronto" : "Experimente agora: aperte as teclas");
        tryChip.check = hotkeyWorked;
        tryChip.setSize(tryChip.getPreferredSize());
        tryChip.setLocation((MW - tryChip.getWidth()) / 2, tryChip.getY());

        // passo 5: com o modelo ainda baixando, a caixa espera e mostra o progresso
        waitModel.setVisible(!ready);
        practice.setVisible(ready);
        fit(waitDetail, paused ? "Pausado: " + ModelDownload.mb(download.done, download.total) + " · esperando a internet"
                : download.done == 0 ? "Preparando o modelo…"
                : pct + "% · " + ModelDownload.mb(download.done, download.total) + " · "
                        + ModelDownload.detail(download.speed, download.done, download.total));
        waitBar.value = download.fraction();
        waitBar.paused = paused;
        waitLight.setVisible(s.model() == Settings.Model.PRECISO);
        for (int i = 0; i < suggestions.length; i++) {
            suggestions[i].setText(PHRASES[(phrase + i) % PHRASES.length]);
            suggestions[i].setSize(suggestions[i].getPreferredSize());
            if (i > 0) suggestions[i].setLocation(suggestions[i - 1].getX() + suggestions[i - 1].getWidth() + 12, suggestions[i].getY());
        }

        repaint();
    }

    private void refreshMic() {
        arara.alpha = blocked ? 0.35f : 1f;
        if (blocked) arara.sprite = Arara.FALA[arara.beak = 0];
        araraWaves.dashed = blocked;
        liveWaves.dashed = blocked;
        heardChip.check = true;
        heardChip.setVisible(heard && !blocked);
        heardNote.setVisible(heard && !blocked);
        talkNote.setVisible(!heard && !blocked);
        noSignal.setVisible(blocked);
        micHint.setVisible(!blocked);
        micError.setVisible(blocked);
        pages[MIC].repaint();
    }

    private void useLight() {
        Settings x = settings.load();
        settings.save(x.withModel(Settings.Model.LEVE));
        refresh();
    }

    // ------------------------------------------------------------------ microfone

    private void startMic() {
        stopMic();
        voiced = 0;
        zeros = 0;
        heard = false;
        blocked = false;
        anySound = false;
        try {
            mic = micSource.open(settings.load().microphone(), s -> SwingUtilities.invokeLater(() -> chunk(s)));
        } catch (Exception e) {
            blocked = true; // o sistema negou a linha ou não há microfone
        }
        refreshMic();
    }

    private void stopMic() {
        if (mic == null) return;
        try {
            mic.close();
        } catch (Exception ignored) {
            // já estava fechado
        }
        mic = null;
    }

    /** Um bloco do microfone (EDT): nível para as ondas e o bico, fala para o "Ouvi você!", zeros para o bloqueio. */
    void chunk(short[] samples) {
        if (step != MIC || blocked) return;
        level = AraraCore.level(samples);
        boolean zero = true;
        for (short v : samples) {
            if (v != 0) {
                zero = false;
                break;
            }
        }
        if (!zero) anySound = true;
        else zeros++;
        // Com a privacidade do sistema bloqueando, a linha abre mas só entrega zeros absolutos (Windows e macOS).
        if (!anySound && zeros >= BLOCKED_CHUNKS) {
            blocked = true;
            stopMic();
            refreshMic();
            return;
        }
        if (!heard && level > VOICE_LEVEL && ++voiced >= HEARD_CHUNKS) {
            heard = true;
            refreshMic();
        }
        liveWaves.push(level);
        araraWaves.push(level);
    }

    // ------------------------------------------------------------------ ditado (passos 4 e 5)

    @Override
    public void onState(DictationState state) {
        if (step == HOTKEY && state == DictationState.LISTENING) {
            engine.cancel(); // o atalho funcionou; aqui é só um teste, não precisa ditar
            hotkeyWorked = true;
            refresh();
        }
        if (step != DICTATION) return;
        switch (state) {
            case LISTENING -> {
                if (pasted.isVisible()) phrase += 2; // nova tentativa, frases novas
                pasted.setVisible(false);
                refresh();
            }
            case TRANSCRIBING -> transcribeStart = System.nanoTime();
            case PASTED -> showPasted((System.nanoTime() - transcribeStart) / 1e9);
            default -> { }
        }
    }

    void showPasted(double seconds) {
        pasted.check = true;
        pasted.setVisible(true);
        pasted.setSize(pasted.getPreferredSize());
        fit(pastedTime, String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.1f s", seconds));
        pastedTime.setVisible(seconds > 0);
        practice.setForeground(Theme.READY); // o texto pisca na cor de "Pronto" uma vez
        Timer t = new Timer(450, e -> practice.setForeground(Theme.TEXT));
        t.setRepeats(false);
        t.start();
        refresh();
    }

    // ------------------------------------------------------------------ animação

    void tick() {
        tick++;
        if (step == MIC && tick % 2 == 0) { // bico troca a cada ~70 ms, com a histerese do pop-up
            arara.voice += ((blocked ? 0 : level) - arara.voice) * 0.4f;
            arara.beak = Arara.beakFor(arara.beak, arara.voice);
            arara.sprite = Arara.FALA[arara.beak];
            arara.repaint();
        }
        if (step == MODEL) packageChip.setLocation(birdX() + 12, 156);
        if (skies[Math.max(step, 0)] != null) skies[step].repaint();
    }

    /** A arara do passo 2 cruza o céu até o "seu PC" conforme a porcentagem real (pixels pares, grade 2x). */
    private int birdX() {
        return 40 + (int) Math.round(download.fraction() * 516) / 2 * 2;
    }

    private int drift(int amplitude, double period) {
        return 3 * (int) Math.round(amplitude * Math.sin(tick / period));
    }

    // ------------------------------------------------------------------ páginas

    private void welcome(JPanel p) {
        Sky sky = put(p, new Sky(SKY, g -> {
            softCloud(g, -70, 276, 0.9f);
            px(g, MORROS, 3, -60, 258);
            px(g, NUVEM, 3, 540 + drift(3, 90), 240);
            px(g, Arara.VOO[(tick / 3) % Arara.VOO.length], 3, 530, 76 + 3 + drift(1, 15)); // flutua 6 px
            sparkle(g, 500, 80, 4, Theme.LIME);
            sparkle(g, 740, 230, 3, Color.WHITE);
        }), MX, 64, MW, 360);
        skies[WELCOME] = sky;
        line(label(sky, "VAMOS DEIXAR TUDO", Theme.display(60), Color.WHITE, 40, 40), 64);
        line(label(sky, "PRONTO EM 1 MINUTO.", Theme.display(60), Theme.LIME, 40, 104), 64);
        para(sky, "Oi! Eu sou o Arara. Três passos rápidos e você já está ditando.", Theme.bold(17), Color.WHITE, 42, 184, 390, 25);
        String[][] cards = {{"Baixar o modelo de voz", "574 MB, uma vez só"}, {"Testar o microfone", "uns 10 segundos"},
                {"Aprender o atalho", "e fazer o 1º ditado"}};
        for (int i = 0; i < cards.length; i++) {
            Ui.Round c = put(p, round(Theme.SURFACE, Theme.BORDER, 20), MX + i * 270, 444, 248, 96);
            Ui.Round n = put(c, round(Theme.HIGHLIGHT, null, 16), 18, 18, 32, 32);
            n.setLayout(new java.awt.BorderLayout());
            n.add(center(Ui.label(String.valueOf(i + 1), Theme.extrabold(15), Theme.ON_HIGHLIGHT)));
            label(c, cards[i][0], Theme.extrabold(15), Theme.TEXT, 62, 18);
            label(c, cards[i][1], Theme.regular(13), Theme.TEXT_SOFT, 62, 42);
        }
    }

    private void model(JPanel p) {
        Sky sky = put(p, new Sky(SKY, g -> {
            boolean paused = !packageChip.isVisible();
            for (int[] c : new int[][] {{40, 30}, {300, 18}, {600, 40}}) px(g, NUVEM_PEQ, 2, c[0] + drift(2, 120), c[1]);
            px(g, MORROS, 3, -120, 98);
            g.setColor(Theme.TEXT_DARK);
            g.fillRoundRect(676, 58, 88, 88, 40, 40);
            centered(g, "PC", Theme.display(26), Theme.LIME, 720, 72);
            centered(g, "seu PC", Theme.extrabold(11), Theme.SKY_SOFT, 720, 112);
            if (paused) {
                px(g, NUVEM, 2, 290, 120);
                px(g, Arara.IMAGE, 3, 336, 22); // pousada esperando a internet
                return;
            }
            int x = birdX();
            for (int i = 0; i < 9 && 40 + i * 34 + 10 < x + 60; i++) {
                g.setColor(Theme.alpha(Theme.LIME, Math.round(255 * (0.15f + 0.08f * i))));
                g.fillRoundRect(40 + i * 34, 100 + (i % 2) * 6, 10, 10, 4, 4);
            }
            px(g, Arara.VOO[(tick / 3) % Arara.VOO.length], 2, x, 34);
            g.setColor(Theme.TEXT_DARK);
            g.fillRect(x + 70, 144, 2, 14);
            g.fillRect(x + 92, 144, 2, 14);
        }), MX, 140, MW, 200);
        skies[MODEL] = sky;
        put(sky, packageChip, 372, 156, 200, 30);
        Dimension wd = waitingChip.getPreferredSize();
        put(sky, waitingChip, 420, 40, wd.width, wd.height);

        percent.setText("62%");
        line(place(p, percent, MX, 354), 70);
        put(p, megabytes, MX + 150, 370, 400, 26);
        put(p, speed, MX + 150, 396, 400, 22);
        put(p, goOn, MX + MW - 270, 380, 260, 30);
        put(p, bar, MX, 438, MW, 14);

        lightCard = put(p, round(Theme.SURFACE, Theme.BORDER, 20), MX, 474, MW, 76);
        Ui.Round icon = put(lightCard, round(Theme.BG, null, 22), 16, 16, 44, 44);
        icon.setLayout(new java.awt.BorderLayout());
        icon.add(new JLabel(Ui.icon("zap", 22, Theme.SUPPORT), SwingConstants.CENTER));
        label(lightCard, "Internet lenta?", Theme.extrabold(15), Theme.TEXT, 76, 16);
        label(lightCard, "Comece com o modelo leve (base · 148 MB) e troque depois, em Configurações.", Theme.regular(13),
                Theme.TEXT_SOFT, 76, 40);
        JButton light = put(lightCard, pill("Usar o leve agora", Ui.Kind.OUTLINE, 14), MW - 186, 18, 170, 40);
        light.addActionListener(e -> useLight());

        JButton retry = pill("Tentar agora", Ui.Kind.PRIMARY, 14);
        retry.addActionListener(e -> download.retryNow());
        netError = put(p, new ErrorBox(retry, 150), MX, 468, MW, 112);
    }

    private void microphone(JPanel p) {
        Ui.Round card = put(p, round(Theme.SURFACE, Theme.BORDER, 28), MX, 140, MW, 300);
        Ui.Round stage = put(card, round(Theme.BG, null, 22), 20, 20, 240, 260);
        put(stage, arara, 12, 4, 215, 230);
        put(stage, araraWaves, 34, 227, 168, 26);
        label(card, "MICROFONE", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, 292, 28);
        JComboBox<String> choice = SettingsPage.micChoice(settings.load(), m -> {
            Settings x = settings.load();
            settings.save(x.withMicrophone(m));
            startMic();
        });
        choice.setFont(Theme.semibold(14));
        Theme.style(choice, () -> "arc:28; background:" + Theme.hex(Theme.BG)
                + "; buttonBackground:" + Theme.hex(Theme.BG) + "; padding:0,10,0,6");
        put(card, choice, 292, 50, 470, 46);
        label(card, "AO VIVO", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, 292, 124);
        Ui.Round live = put(card, round(Theme.BG, null, 16), 292, 146, 470, 84);
        put(live, liveWaves, 18, 10, 432, 64);
        heardChip.check = true;
        Dimension hd = heardChip.getPreferredSize();
        put(card, heardChip, 292, 244, hd.width, hd.height);
        place(card, heardNote, 292 + hd.width + 10, 250);
        place(card, talkNote, 292, 250);
        place(card, noSignal, 292, 246);
        micHint = label(p, "Nada aparece? Troque o microfone acima ou verifique se ele não está no mudo.", Theme.regular(13),
                Theme.TEXT_SOFT, MX, 462);
        JButton again = pill("Testar de novo", Ui.Kind.OUTLINE, 14);
        again.addActionListener(e -> startMic());
        JButton open = pill("Abrir configurações", Ui.Kind.PRIMARY, 14);
        open.addActionListener(e -> Ui.openSystemSettings(Ui.MAC
                ? "x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone" : "ms-settings:privacy-microphone"));
        micError = put(p, new ErrorBox(again, 140, open, 180), MX, 456, MW, 112);
        micError.set("O " + Ui.SYSTEM + " está bloqueando o microfone", Ui.MAC
                ? "Em Ajustes do Sistema › Privacidade e Segurança › Microfone, ligue o Arara."
                : "Em Privacidade e segurança › Microfone, ligue “Permitir que aplicativos da área de trabalho acessem o microfone”.");
    }

    private void hotkey(JPanel p) {
        Ui.Round card = put(p, round(Theme.SURFACE, Theme.BORDER, 28), MX, 140, MW, 290);
        Dimension td = tryChip.getPreferredSize();
        put(card, tryChip, (MW - td.width) / 2, 28, td.width, td.height);
        put(card, new Keys(), 0, 80, MW, 112);
        JButton change = put(card, pill("Trocar atalho", Ui.Kind.OUTLINE, 14), (MW - 170) / 2, 218, 170, 44);
        change.addActionListener(e -> SettingsPage.recordHotkey(change, hk -> {
            Settings x = settings.load();
            settings.save(x.withHotkey(hk));
            hotkeyWorked = false;
            refresh();
        }));
        spaceWarning = put(p, round(Theme.AMBER_BG, Theme.AMBER_BORDER, 16), MX, 446, MW, 72);
        put(spaceWarning, bang(Theme.SUPPORT, 18), 16, 20, 32, 32);
        spaceText = label(spaceWarning, SPACE_TEXT, Theme.bold(14),
                Theme.AMBER_TEXT, 62, 19);

        JButton again = pill("Reabrir o Arara", Ui.Kind.OUTLINE, 14);
        again.addActionListener(e -> MacApp.relaunch());
        JButton open = pill("Abrir Ajustes", Ui.Kind.PRIMARY, 14);
        open.addActionListener(e -> Ui.openSystemSettings("x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility"));
        accessError = put(p, new ErrorBox(again, 140, open, 150), MX, 446, MW, 112);
        accessError.set("O macOS ainda não deixa o Arara usar o atalho",
                "Ligue o Arara em Acessibilidade e reabra. Já ligado? Tire com “−”, adicione de novo e reabra.");
        accessError.setVisible(false);
    }

    private void dictation(JPanel p) {
        int g = Glow.MARGIN;
        Glow box = put(p, new Glow(), MX - g, 140 - g, MW + 2 * g, 230 + 2 * g);
        label(box, "CAIXA DE TREINO", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, g + 24, g + 22);
        put(box, pasted, g + MW - 210, g + 18, pasted.getPreferredSize().width, 26);
        pasted.setVisible(false);
        place(box, pastedTime, g + MW - 92, g + 24);
        pastedTime.setVisible(false);

        practice.setOpaque(false);
        practice.setBorder(javax.swing.BorderFactory.createEmptyBorder()); // não null: o updateUI da troca de tema poria a borda de volta
        practice.setFont(Theme.semibold(22));
        practice.setForeground(Theme.TEXT);
        practice.setCaretColor(Theme.ACTIVE);
        practice.getAccessibleContext().setAccessibleName("Caixa de treino");
        practice.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "O texto ditado aparece aqui.");
        SimpleAttributeSet spacing = new SimpleAttributeSet();
        StyleConstants.setLineSpacing(spacing, 34f / practice.getFontMetrics(practice.getFont()).getHeight() - 1);
        practice.setParagraphAttributes(spacing, false);
        put(box, practice, g + 24, g + 56, MW - 48, 160);

        waitModel.setOpaque(false);
        put(box, waitModel, g + 24, g + 60, MW - 48, 150);
        label(waitModel, "Esperando o modelo de voz terminar de baixar", Theme.extrabold(20), Theme.TEXT, 0, 0);
        put(waitModel, waitDetail, 0, 34, MW - 48, 22);
        put(waitModel, waitBar, 0, 70, MW - 48, 10);
        waitLight = put(waitModel, pill("Usar o leve agora", Ui.Kind.OUTLINE, 14), 0, 100, 170, 40);
        waitLight.addActionListener(e -> useLight());

        label(p, "TENTE DIZER", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, MX, 392);
        for (int i = 0; i < suggestions.length; i++) {
            suggestions[i] = new Chip(PHRASES[i], Theme.SURFACE, Theme.TEXT, 34, 13, null, Theme.BORDER);
            put(p, suggestions[i], MX, 414, 300, 34);
        }
    }

    /** Passo 6: escolha da arara e do modo (opcional; canindé e escuro já vêm marcados). Aplica na hora. */
    private void ready(JPanel p) {
        put(p, Appearance.tiles(settings, 148, 262, 3, true, 12), MX, 150, MW, 262);
        label(p, "MODO", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, MX, 438);
        put(p, Appearance.modes(settings, false, 130), MX, 460, 2 * 130 + 8, 44);
        para(p, "Escuro é o padrão. Ao tocar numa arara ou no modo, a janela muda de cor na hora.", Theme.regular(14),
                Theme.TEXT_SOFT, MX + 284, 462, 500, 20);
        // Aviso de que o app grava a entrada de inicialização do sistema (ligada por padrão).
        put(p, Ui.toggle(settings.load().startWithWindows(), Ui.STARTUP, value -> settings.save(settings.load().withStartWithWindows(value))),
                MX - 3, 528, 50, 30);
        label(p, Ui.STARTUP, Theme.semibold(15), Theme.TEXT, MX + 58, 524);
        label(p, "O Arara fica na " + Ui.TRAY + ", pronto para ouvir.", Theme.regular(13), Theme.TEXT_SOFT, MX + 58, 546);
    }

    // ------------------------------------------------------------------ Linux (Wayland)

    private JButton copyBtn, pasteBtn, preferCtrlV;
    private JLabel testMsg, pasteMsg;
    private Timer copyBack, testTimeout;
    private Ui.Round pasteOk, pasteNo;
    private volatile boolean probing;
    /** Pede a permissão do portal; trocável no teste de tela. */
    java.util.function.BooleanSupplier pasteRequest = AraraCore::requestPastePermission;

    /** Chamado quando o atalho do sistema (arara --alternar) chega; true = foi o teste do onboarding, não ditar. */
    boolean toggleProbe() {
        if (!probing) return false;
        probing = false;
        SwingUtilities.invokeLater(() -> {
            testTimeout.stop();
            testMsg.setText("Funcionou! O atalho chegou ao Arara.");
            testMsg.setForeground(Theme.READY);
        });
        return true;
    }

    private void linuxKey(JPanel p) {
        String cmd = Linux.command();
        Ui.Round box = put(p, round(Theme.SURFACE, Theme.BORDER, 20), MX, 150, MW, 84);
        label(box, "COMANDO", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, 19, 12);
        Ui.Round field = put(box, round(Theme.BG, null, 10), 19, 32, 640, 38);
        JLabel cl = Ui.label(cmd, Theme.bold(16), Theme.ACTIVE);
        cl.setToolTipText(cmd);
        put(field, cl, 14, 0, 612, 38);
        copyBtn = put(box, pill("Copiar", Ui.Kind.PRIMARY, 14), 676, 32, 98, 38);
        copyBack = new Timer(2000, e -> copyBtn.setText("Copiar"));
        copyBack.setRepeats(false);
        copyBtn.addActionListener(e -> {
            copy(cmd);
            copyBtn.setText("Copiado");
            copyBack.restart();
        });

        String keys = "Ctrl+Shift+Espaço";
        desktopCard(p, MX, "GNOME", "Configurações › Teclado › Ver e personalizar atalhos", "Atalhos personalizados › + (adicionar)",
                "Nome: Arara · Comando: " + cmd, "Atalho: aperte " + keys);
        desktopCard(p, MX + 399, "KDE Plasma", "Configurações do sistema › Atalhos", "Adicionar comando ou script",
                "Comando: " + cmd, "Atalho: aperte " + keys);

        label(p, "Atalho sugerido", Theme.regular(13), Theme.TEXT_SOFT, MX, 538);
        int x = MX + 137;
        for (String k : new String[] {"Ctrl", "Shift", "Espaço"}) {
            int w = k.length() * 9 + 34;
            Ui.Round cap = put(p, round(Theme.SURFACE, Theme.BORDER, 10), x, 527, w, 39);
            JLabel kl = Ui.label(k, Theme.bold(15), Theme.TEXT);
            kl.setHorizontalAlignment(SwingConstants.CENTER);
            put(cap, kl, 0, 0, w, 39);
            x += w + 7;
        }

        JButton test = put(p, Ui.link("Testar agora", Theme.bold(13), Theme.ACCENT), MX, 581, 100, 20);
        testMsg = label(p, " ", Theme.semibold(13), Theme.TEXT_SOFT, MX + 112, 582);
        testMsg.setSize(600, 18);
        testTimeout = new Timer(10_000, e -> {
            if (!probing) return;
            probing = false;
            testMsg.setText("Não chegou. Confira o comando e o atalho.");
            testMsg.setForeground(Theme.ERROR);
        });
        testTimeout.setRepeats(false);
        test.addActionListener(e -> {
            probing = true;
            testMsg.setText("Aguardando… aperte o atalho agora (até 10 s).");
            testMsg.setForeground(Theme.TEXT_SOFT);
            testTimeout.restart();
        });
    }

    static void copy(String text) {
        java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(text), null);
        try { // o clipboard do Java só chega aos apps Wayland via XWayland; wl-copy cobre o resto
            Process pr = new ProcessBuilder("wl-copy").redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            pr.getOutputStream().write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            pr.getOutputStream().close();
        } catch (java.io.IOException ignored) {
            // sem wl-copy: fica o clipboard do Java
        }
    }

    private void desktopCard(JPanel p, int x, String name, String... rows) {
        Ui.Round c = put(p, round(Theme.SURFACE, Theme.BORDER, 20), x, 253, 389, 243);
        label(c, name, Theme.extrabold(20), Theme.TEXT, 22, 20);
        int[] ys = {64, 112, 154, 198};
        for (int i = 0; i < rows.length; i++) {
            Ui.Round dot = put(c, round(Theme.SELECTED, null, 10), 22, ys[i], 20, 20);
            JLabel n = Ui.label(String.valueOf(i + 1), Theme.extrabold(11), Theme.ACTIVE);
            n.setHorizontalAlignment(SwingConstants.CENTER);
            put(dot, n, 0, 0, 20, 20);
            para(c, rows[i], Theme.regular(14), Theme.TEXT, 54, ys[i] - 1, 315, 18);
        }
    }

    private void pasteStep(JPanel p) {
        Ui.Round card = put(p, round(Theme.SURFACE, Theme.BORDER, 20), MX, 150, MW, 188);
        label(card, "O QUE VAI APARECER", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, 19, 12);
        Ui.Round dlg = put(card, round(Theme.BG, Theme.BORDER, 14), 19, 41, 420, 129);
        label(dlg, "Permitir controle remoto?", Theme.bold(15), Theme.TEXT, 20, 18);
        label(dlg, "Arara quer controlar o teclado para colar o texto ditado.", Theme.regular(12), Theme.TEXT_SOFT, 20, 48);
        fakeButton(dlg, "Negar", Theme.SURFACE, Theme.TEXT, 144, 80);
        fakeButton(dlg, "Permitir", Theme.ACCENT, Theme.ON_ACCENT, 276, 80);
        para(card, "Quando o pedido abrir, escolha Permitir.", Theme.extrabold(18), Theme.TEXT, 469, 52, 300, 26);
        para(card, "Se você negar, o Arara ainda copia o texto: é só apertar Ctrl+V.", Theme.regular(13), Theme.TEXT_SOFT, 469, 112, 300, 20);

        pasteBtn = put(p, pill("Mostrar pedido agora", Ui.Kind.PRIMARY, 15), MX, 361, 220, 47);
        pasteMsg = label(p, " ", Theme.semibold(14), Theme.TEXT_SOFT, MX + 240, 376);
        pasteMsg.setSize(400, 20);
        pasteBtn.addActionListener(e -> {
            pasteState(1);
            Thread t = new Thread(() -> {
                boolean ok = pasteRequest.getAsBoolean();
                SwingUtilities.invokeLater(() -> pasteState(ok ? 2 : 3));
            }, "arara-portal");
            t.setDaemon(true);
            t.start();
        });

        pasteOk = put(p, round(Theme.SELECTED, Theme.PRIMARY, 16), MX, 430, MW, 72);
        Ui.Round tick = put(pasteOk, round(Theme.PRIMARY, null, 20), 18, 16, 40, 40);
        JLabel ck = Ui.label("", Theme.bold(12), Theme.ON_PRIMARY);
        ck.setIcon(Ui.icon("check", 22, Theme.ON_PRIMARY));
        ck.setHorizontalAlignment(SwingConstants.CENTER);
        put(tick, ck, 0, 0, 40, 40);
        label(pasteOk, "Pronto! O Arara já pode colar sozinho.", Theme.extrabold(18), Theme.TEXT, 74, 14);
        label(pasteOk, "Dá para rever depois em Configurações › Linux.", Theme.regular(13), Theme.TEXT_SOFT, 74, 41);

        pasteNo = put(p, round(Theme.AMBER_BG, Theme.AMBER_BORDER, 16), MX, 430, MW, 60);
        put(pasteNo, bang(Theme.SUPPORT, 18), 16, 14, 32, 32);
        label(pasteNo, "Sem permissão por enquanto. O Arara copia o texto e você cola com Ctrl+V.", Theme.bold(15), Theme.AMBER_TEXT, 62, 19);

        preferCtrlV = put(p, Ui.link("Prefiro colar com Ctrl+V", Theme.bold(13), Theme.ACCENT), MX, 524, 200, 20);
        preferCtrlV.addActionListener(e -> show(order[pos() + 1]));
        pasteState(0);
    }

    /** 0 = antes de pedir, 1 = aguardando, 2 = permitido, 3 = negado ou sem resposta. */
    void pasteState(int state) {
        pasteBtn.setEnabled(state != 1);
        pasteMsg.setText(state == 1 ? "Aguardando você escolher…" : " ");
        pasteOk.setVisible(state == 2);
        pasteNo.setVisible(state == 3);
        preferCtrlV.setVisible(state != 2);
    }

    /** Botão só desenhado (o diálogo do GNOME de mentira). */
    private static void fakeButton(JPanel parent, String text, Color bg, Color fg, int x, int y) {
        int w = text.equals("Negar") ? 120 : 126;
        Ui.Round b = put(parent, round(bg, null, 14), x, y, w, 34);
        JLabel l = Ui.label(text, Theme.bold(13), fg);
        l.setHorizontalAlignment(SwingConstants.CENTER);
        put(b, l, 0, 0, w, 34);
    }

    // ------------------------------------------------------------------ peças

    static String spoken(String hotkey) {
        return hotkey.replace("Space", "Espaço").replace("+", " + ");
    }

    private static String sizeOf(Settings.Model m) {
        return switch (m) {
            case LEVE -> "148 MB";
            case EQUILIBRADO -> "488 MB";
            case PRECISO -> "874 MB";
            case RAPIDO -> "670 MB";
        };
    }

    /** Nome da tecla no formato do atalho ("Ctrl", "Shift", "Space", "D"...). */
    static String keyName(int keyCode) {
        return keyName(keyCode, Ui.MAC);
    }

    static String keyName(int keyCode, boolean mac) {
        return switch (keyCode) {
            case KeyEvent.VK_CONTROL -> "Ctrl";
            case KeyEvent.VK_SHIFT -> "Shift";
            case KeyEvent.VK_ALT -> mac ? "Option" : "Alt";
            case KeyEvent.VK_META -> mac ? "Cmd" : null;
            default -> SettingsPage.hotkey(0, keyCode);
        };
    }

    private static Color[] colors(int... rgb) {
        Color[] c = new Color[rgb.length];
        for (int i = 0; i < rgb.length; i++) c[i] = new Color(rgb[i]);
        return c;
    }

    static Font tracked(Font f, float px) {
        return f.deriveFont(Map.of(TextAttribute.TRACKING, px / f.getSize2D()));
    }

    static <T extends Component> T put(JComponent parent, T c, int x, int y, int w, int h) {
        c.setBounds(x, y, w, h);
        parent.add(c);
        return c;
    }

    /** Rótulo no tamanho do texto, com o topo em y (como as caixas de texto do FigCraft). */
    static JLabel label(JComponent parent, String s, Font f, Color c, int x, int y) {
        return place(parent, Ui.label(s, f, c), x, y);
    }

    static JLabel place(JComponent parent, JLabel l, int x, int y) {
        Dimension d = l.getPreferredSize();
        return put(parent, l, x, y, d.width, d.height);
    }

    private static void fit(JLabel l, String s) {
        l.setText(s);
        l.setSize(l.getPreferredSize());
    }

    /** Centraliza o texto numa linha de altura lh, como o FigCraft faz com lineHeight. */
    static JLabel line(JLabel l, int lh) {
        l.setLocation(l.getX(), l.getY() + (lh - l.getHeight()) / 2);
        return l;
    }

    /** Parágrafo com quebra de linha e entrelinha lh (px). */
    static JTextPane para(JComponent parent, String s, Font f, Color c, int x, int y, int w, int lh) {
        JTextPane t = new JTextPane();
        t.setEditable(false);
        t.setFocusable(false);
        t.setOpaque(false);
        t.setBorder(javax.swing.BorderFactory.createEmptyBorder()); // não null: o updateUI da troca de tema poria a borda de volta
        t.setFont(f);
        t.setForeground(c);
        int fh = t.getFontMetrics(f).getHeight();
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setLineSpacing(a, (float) lh / fh - 1);
        t.setParagraphAttributes(a, false);
        t.setText(s);
        t.setSize(w, Short.MAX_VALUE);
        int h = t.getPreferredSize().height;
        return put(parent, t, x, y + (lh - fh) / 2, w, h);
    }

    static Ui.Round round(Color bg, Color border, int radius) {
        return new Ui.Round(null, bg, border, radius * 2);
    }

    private static JPanel center(JComponent c) {
        JPanel p = new JPanel(new java.awt.GridBagLayout());
        p.setOpaque(false);
        p.add(c);
        return p;
    }

    /** Círculo com "!" (avisos e erros). */
    static Ui.Round bang(Color bg, int size) {
        Ui.Round r = round(bg, null, 99);
        r.setLayout(new java.awt.BorderLayout());
        r.add(center(Ui.label("!", Theme.extrabold(size), Theme.ON_ALERT)));
        return r;
    }

    static JButton pill(String text, Ui.Kind kind, int size) {
        JButton b = Ui.button(text, null, kind);
        b.setFont(Theme.extrabold(size));
        b.setMargin(new Insets(0, 8, 0, 8));
        return b;
    }

    /** Círculo escuro com a seta, à direita da pílula verde. */
    private static Icon arrowCircle() {
        FlatSVGIcon arrow = Ui.icon("arrow-right", 20, Theme.PRIMARY);
        return new Icon() {
            public int getIconWidth() { return 36; }
            public int getIconHeight() { return 36; }
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = Ui.smooth(g);
                g2.setColor(Theme.ON_PRIMARY);
                g2.fillOval(x, y, 36, 36);
                arrow.paintIcon(c, g2, x + 8, y + 8);
                g2.dispose();
            }
        };
    }

    /** Sprite em escala inteira, sem suavizar. */
    static void px(Graphics2D g, BufferedImage img, int k, int x, int y) {
        g.drawImage(img, x, y, img.getWidth() * k, img.getHeight() * k, null);
    }

    /** Brilho pixel em cruz (3x3 quadrados de lado s). */
    static void sparkle(Graphics2D g, int x, int y, int s, Color c) {
        g.setColor(c);
        g.fillRect(x, y + s, 3 * s, s);
        g.fillRect(x + s, y, s, 3 * s);
    }

    /** Nuvem fofa (bolhas brancas) do canto do céu de boas-vindas. */
    private static void softCloud(Graphics2D g, int x, int y, float k) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(new Color(255, 255, 255, 230));
        Area cloud = new Area(new RoundRectangle2D.Float(x + 30 * k, y + 70 * k, 190 * k, 38 * k, 38 * k, 38 * k));
        for (int[] b : new int[][] {{40, 70, 40}, {95, 45, 55}, {160, 50, 48}, {210, 72, 36}, {130, 80, 40}}) {
            cloud.add(new Area(new java.awt.geom.Ellipse2D.Float(x + (b[0] - b[2]) * k, y + (b[1] - b[2]) * k, 2 * b[2] * k, 2 * b[2] * k)));
        }
        g2.fill(cloud);
        g2.dispose();
    }

    static void centered(Graphics2D g, String s, Font f, Color c, int cx, int top) {
        g.setFont(f);
        g.setColor(c);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s, cx - fm.stringWidth(s) / 2, top + fm.getAscent());
    }

    private static void text(Graphics2D g, String s, Font f, Color c, int x, int top) {
        g.setFont(f);
        g.setColor(c);
        g.drawString(s, x, top + g.getFontMetrics().getAscent());
    }

    static Graphics2D pixels(Graphics g) {
        Graphics2D g2 = Ui.smooth(g);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        return g2;
    }

    /** Selo em pílula: fundo, borda opcional, bolinha e, se check, um ✓ depois do texto. */
    static final class Chip extends JLabel {
        private final Color bg, stroke, dot;
        private final int h;
        boolean check;

        Chip(String s, Color bg, Color fg, int h, int size, Color dot, Color stroke) {
            super(s);
            this.bg = bg;
            this.stroke = stroke;
            this.dot = dot;
            this.h = h;
            setFont(Theme.bold(size));
            setForeground(fg);
            setBorder(new EmptyBorder(0, dot != null ? 30 : 14, 0, 14));
            setHorizontalTextPosition(LEADING);
            setIconTextGap(5);
            setIcon(new Icon() {
                public int getIconWidth() { return check ? 12 : 0; }
                public int getIconHeight() { return 12; }
                public void paintIcon(Component c, Graphics g, int x, int y) {
                    if (check) Ui.icon("check", 12, fg).paintIcon(c, g, x, y);
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getPreferredSize().width, h);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            g2.setColor(bg);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, h, h);
            if (stroke != null) {
                g2.setColor(stroke);
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, h, h);
            }
            if (dot != null) {
                g2.setColor(dot);
                g2.fillOval(14, (getHeight() - 8) / 2, 8, 8);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** Barra de progresso grossa com a ponta limão; amarela quando pausada. */
    static final class Bar extends JComponent {
        double value;
        boolean paused;

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            int w = getWidth(), h = getHeight(), fw = (int) Math.round(w * Math.min(1, value));
            g2.setColor(Theme.SURFACE);
            g2.fillRoundRect(0, 0, w, h, h, h);
            if (fw > 0) {
                g2.setColor(paused ? Theme.alpha(Theme.SUPPORT, 204) : Theme.PRIMARY);
                g2.fillRoundRect(0, 0, Math.max(fw, h), h, h, h);
                if (!paused) {
                    g2.setColor(Theme.HIGHLIGHT);
                    g2.fillOval(Math.max(fw, h) - h, 0, h, h);
                }
            }
            g2.dispose();
        }
    }

    /** Caixa de erro vermelha: ícone, título, explicação e botões à direita. */
    private static final class ErrorBox extends Ui.Round {
        private final JLabel title = Ui.label("", Theme.extrabold(16), Theme.TEXT);
        private JTextPane body;
        private final int bodyWidth;

        /** buttons: pares (botão, largura), da esquerda para a direita. */
        ErrorBox(Object... buttons) {
            super(null, Theme.ERROR_BG, Theme.ERROR_BORDER, 40);
            put(this, bang(Theme.ERROR, 20), 18, 18, 36, 36);
            put(this, title, 70, 18, 600, 24);
            int x = MW - 18, used = 0;
            for (int i = buttons.length - 2; i >= 0; i -= 2) {
                JButton b = (JButton) buttons[i];
                int w = (Integer) buttons[i + 1];
                x -= w;
                used += w + 10;
                if (b.getBackground() != Theme.PRIMARY) {
                    b.setBackground(Theme.ERROR_BG);
                    java.util.function.Supplier<?> base = (java.util.function.Supplier<?>) b.getClientProperty(Theme.class);
                    Theme.style(b, () -> base.get()
                            + "; borderColor:" + Theme.hex(Theme.ERROR_BORDER) + "; hoverBorderColor:" + Theme.hex(Theme.ERROR)
                            + "; hoverBackground:" + Theme.hex(Theme.ERROR_BORDER) + "; pressedBackground:"
                            + Theme.hex(Theme.ERROR_BORDER) + "; focusedBackground:" + Theme.hex(Theme.ERROR_BG));
                }
                put(this, b, x, 34, w, 44);
                x -= 10;
            }
            bodyWidth = MW - 70 - 38 - used;
        }

        void set(String t, String b) {
            fit(title, t);
            if (body != null) remove(body);
            body = para(this, b, Theme.regular(13), Theme.ERROR_TEXT, 70, 44, bodyWidth, 19);
        }
    }

    /** Céu da landing com cantos arredondados; a cena desenha sprites em escala inteira por cima do degradê. */
    static final class Sky extends JPanel {
        Color[] stops;
        /** Diâmetro dos cantos (48 = raio de 24 px). */
        int arc = 48;
        private final Consumer<Graphics2D> scene;

        Sky(Color[] stops, Consumer<Graphics2D> scene) {
            super(null);
            setOpaque(false);
            this.stops = stops;
            this.scene = scene;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = pixels(g);
            int w = getWidth(), h = getHeight();
            float[] f = new float[stops.length];
            for (int i = 0; i < f.length; i++) f[i] = i / (float) (f.length - 1);
            g2.setPaint(new LinearGradientPaint(0, 0, 0, h, f, stops));
            g2.fillRect(0, 0, w, h);
            Graphics2D s = (Graphics2D) g2.create();
            s.clipRect(0, 0, w, h);
            scene.accept(s);
            s.dispose();
            // Cantos de 24 px: pinta o fundo da janela por fora da curva, com antialias (clip seria serrilhado).
            Area outside = new Area(new Rectangle2D.Float(0, 0, w, h));
            outside.subtract(new Area(new RoundRectangle2D.Float(0, 0, w, h, arc, arc)));
            g2.setColor(Theme.BG);
            g2.fill(outside);
            g2.dispose();
        }
    }

    /** Caixa de treino: borda verde e brilho, porque ela é o foco da página (recebe o foco ao abrir o passo). */
    private static final class Glow extends JPanel {
        static final int MARGIN = 14;

        Glow() {
            super(null);
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            int m = MARGIN, w = getWidth() - 2 * m, h = getHeight() - 2 * m;
            for (int i = 12; i > 0; i -= 2) {
                g2.setColor(Theme.alpha(Theme.PRIMARY, 10));
                g2.fillRoundRect(m - i, m - i, w + 2 * i, h + 2 * i, 40 + 2 * i, 40 + 2 * i);
            }
            g2.setColor(Theme.BG);
            g2.fillRoundRect(m, m, w, h, 40, 40);
            g2.setColor(Theme.PRIMARY);
            g2.setStroke(new BasicStroke(2));
            g2.drawRoundRect(m + 1, m + 1, w - 2, h - 2, 38, 38);
            g2.dispose();
        }
    }

    /** Indicador de passos do rodapé: o atual comprido e limão, os feitos verdes. */
    private final class Dots extends JComponent {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Ui.smooth(g);
            int x = 0;
            for (int i = 0; i < order.length; i++) {
                Mark m = mark(i, pos());
                int w = m == Mark.CURRENT ? 36 : 14;
                g2.setColor(m == Mark.CURRENT ? Theme.HIGHLIGHT : m == Mark.DONE ? Theme.PRIMARY : Theme.BORDER);
                g2.fillRoundRect(x, 0, w, 6, 6, 6);
                x += w + 6;
            }
            g2.dispose();
        }
    }

    /** Teclas grandes do atalho; acendem (e afundam 4 px) enquanto estão apertadas. */
    private final class Keys extends JPanel {
        Keys() {
            setOpaque(false); // JPanel e não JComponent: tem contexto de acessibilidade para o nome falado
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = pixels(g);
            String[] parts = settings.load().hotkey().split("\\+");
            Font f = Theme.extrabold(30);
            int[] w = new int[parts.length];
            int total = (parts.length - 1) * 60;
            for (int i = 0; i < parts.length; i++) {
                w[i] = (int) (30 * 0.62 * label(parts[i]).length() + 64);
                total += w[i];
            }
            int x = (getWidth() - total) / 2, y = 6;
            StringBuilder spoken = new StringBuilder("Atalho:");
            for (int i = 0; i < parts.length; i++) {
                boolean lit = hotkeyWorked || held.contains(parts[i]);
                int dy = lit ? 4 : 0;
                g2.setColor(Theme.active.light() ? Theme.BORDER : Color.BLACK); // sombra da tecla
                g2.fillRoundRect(x, y + 6, w[i], 96, 36, 36);
                g2.setColor(lit ? Theme.SELECTED : Theme.BG);
                g2.fillRoundRect(x, y + dy, w[i], 96, 36, 36);
                g2.setColor(lit ? Theme.PRIMARY : Theme.BORDER);
                g2.setStroke(new BasicStroke(lit ? 2 : 1.5f));
                g2.drawRoundRect(x + 1, y + dy + 1, w[i] - 2, 94, 34, 34);
                centered(g2, label(parts[i]), f, lit ? Theme.ACTIVE : Theme.TEXT, x + w[i] / 2, y + dy + 48 - 21);
                x += w[i];
                if (i < parts.length - 1) {
                    text(g2, "+", Theme.bold(30), Theme.TEXT_SOFT, x + 22, y + 24);
                    x += 60;
                }
                spoken.append(' ').append(label(parts[i]));
            }
            getAccessibleContext().setAccessibleName(spoken.toString());
            g2.dispose();
        }

        private String label(String key) {
            return key.equals("Space") ? "Espaço" : key;
        }
    }

    /** Barra lateral: logo, os 6 passos e o cartão do download em segundo plano. */
    private final class Sidebar extends JComponent {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = pixels(g);
            g2.setColor(Theme.SURFACE);
            g2.fillRect(0, 0, SIDE - 1, getHeight());
            g2.setColor(Theme.BORDER);
            g2.fillRect(SIDE - 1, 0, 1, getHeight());
            px(g2, Arara.IMAGE, 1, 24, 22);
            text(g2, "Arara", Theme.extrabold(22), Theme.TEXT, 64, 24);
            text(g2, "primeira execução", Theme.regular(12), Theme.TEXT_SOFT, 64, 52);
            text(g2, "EM 1 MINUTO", tracked(Theme.extrabold(11), 1.5f), Theme.TEXT_SOFT, 24, 100);
            for (int i = 0; i < order.length; i++) {
                Mark m = mark(i, pos());
                int y = 124 + i * 48;
                if (m == Mark.CURRENT) {
                    g2.setColor(Theme.SELECTED);
                    g2.fillRoundRect(12, y, 208, 42, 42, 42);
                }
                if (m == Mark.TODO) {
                    g2.setColor(Theme.BORDER);
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.drawOval(22, y + 8, 26, 26);
                } else {
                    g2.setColor(m == Mark.DONE ? Theme.PRIMARY : Theme.HIGHLIGHT);
                    g2.fillOval(22, y + 8, 26, 26);
                }
                if (m == Mark.DONE) Ui.icon("check", 16, Theme.ON_PRIMARY).paintIcon(this, g2, 27, y + 13);
                else centered(g2, String.valueOf(i + 1), Theme.extrabold(13), m == Mark.CURRENT ? Theme.ON_HIGHLIGHT : Theme.TEXT_SOFT,
                        35, y + 12);
                text(g2, names[i], Theme.bold(14), m == Mark.CURRENT ? Theme.ACTIVE : m == Mark.DONE ? Theme.TEXT : Theme.TEXT_SOFT,
                        60, y + 11);
            }

            int cx = 12, cy = 591;
            g2.setColor(Theme.BG);
            g2.fillRoundRect(cx, cy, 208, 76, 32, 32);
            g2.setColor(Theme.BORDER);
            g2.setStroke(new BasicStroke(1));
            g2.drawRoundRect(cx, cy, 208, 76, 32, 32);
            if (step == WELCOME) {
                text(g2, "3 passos rápidos", Theme.bold(14), Theme.TEXT, cx + 16, cy + 14);
                text(g2, "dá para pular e voltar depois", Theme.regular(12), Theme.TEXT_SOFT, cx + 16, cy + 38);
                g2.dispose();
                return;
            }
            text(g2, Ui.modelName(settings.load().model()), Theme.bold(14), Theme.TEXT, cx + 16, cy + 14);
            ModelDownload.Phase ph = download.phase;
            if (ph == ModelDownload.Phase.READY) {
                g2.setColor(Theme.SELECTED);
                g2.fillRoundRect(cx + 16, cy + 40, 72, 22, 22, 22);
                g2.setColor(Theme.READY);
                g2.fillOval(cx + 16 + 10, cy + 40 + 8, 6, 6);
                text(g2, "Pronto", Theme.bold(11), Theme.READY, cx + 16 + 22, cy + 43);
            } else {
                boolean paused = ph == ModelDownload.Phase.PAUSED || ph == ModelDownload.Phase.FAILED;
                String status = ph == ModelDownload.Phase.PAUSED ? "pausado · sem internet"
                        : ph == ModelDownload.Phase.FAILED ? "erro ao carregar"
                        : download.done == 0 ? "preparando…" : "baixando · " + (int) Math.floor(download.fraction() * 100) + "%";
                text(g2, status, Theme.semibold(12), paused ? Theme.SUPPORT : Theme.TEXT_SOFT, cx + 16, cy + 36);
                g2.setColor(Theme.SURFACE);
                g2.fillRoundRect(cx + 16, cy + 58, 176, 5, 5, 5);
                g2.setColor(paused ? Theme.SUPPORT : Theme.PRIMARY);
                g2.fillRoundRect(cx + 16, cy + 58, (int) Math.round(176 * download.fraction()), 5, 5, 5);
            }
            g2.dispose();
        }
    }
}
