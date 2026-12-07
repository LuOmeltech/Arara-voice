package br.arara.core;

/**
 * Configurações do usuário em config.json, na pasta de {@link AraraCore#defaultDataDir()}.
 *
 * @param hotkey      atalho no formato "Ctrl+Shift+Space" ou "Mouse4"
 * @param startWithWindows abrir com o sistema (no macOS, "Abrir ao iniciar sessão"); nome mantido pelo config.json
 * @param model       LEVE (base), EQUILIBRADO (small), PRECISO (large-v3-turbo) ou RAPIDO (Parakeet TDT v3, não é Whisper)
 * @param accel       CPU ou VULKAN
 * @param microphone  nome do mixer do javax.sound, ou null para o padrão do sistema
 * @param checkUpdates consultar o versao.json do site ao abrir e a cada 24 h ("Verificar atualizações")
 * @param skippedVersion versão marcada com "Pular esta versão", ou null
 * @param macaw       arara do tema (Configurações › Aparência); só muda o visual
 * @param lightMode   modo claro em vez do escuro (padrão)
 * @param soundOn    tocar um som ao começar e ao parar de ouvir
 * @param sound      timbre do som
 * @param soundVolume 0 a 100
 * @param soundLength duração do som relativa à padrão
 * @param macawIcon   "Usar o ícone da arara escolhida" na bandeja, janela e Dock enquanto o app está aberto
 * @param holdToTalk  "Segurar para falar": ouve enquanto o atalho está apertado (padrão: aperta para ligar e desligar)
 * @param popupStyle  pop-up completo (padrão) ou só a arara, sem fundo, no canto da tela
 * @param hideDock    macOS: ao fechar a janela, o Arara sai do Dock e fica só na barra de menus (padrão: ligado)
 * @param pasteKeys   só Linux: colar com Ctrl+V ou com Ctrl+Shift+V (padrão lá, por causa dos terminais)
 * @param warnNoPaste "Avisar quando não der para colar": sem campo de texto em foco, mostra o ditado para copiar (padrão: ligado)
 * @param cleanup     "Limpar vícios de fala" no texto ditado: NENHUMA, BASICA (regras locais) ou IA (um modelo reescreve)
 * @param ai          endpoint da limpeza por IA (modelo local ou nuvem com a sua chave); ver {@link AiSettings}
 */
public record Settings(
        String hotkey,
        Model model,
        Accel accel,
        String microphone,
        boolean startWithWindows,
        boolean showPopup,
        boolean escCancels,
        boolean checkUpdates,
        String skippedVersion,
        Macaw macaw,
        boolean lightMode,
        boolean macawIcon,
        boolean holdToTalk,
        boolean soundOn,
        Sound sound,
        int soundVolume,
        SoundLength soundLength,
        PopupStyle popupStyle,
        boolean hideDock,
        PasteKeys pasteKeys,
        boolean warnNoPaste,
        Cleanup cleanup,
        AiSettings ai) {

    /** Teclas do colar no Linux: terminais só colam com Ctrl+Shift+V (lá o Ctrl+V é outra coisa). Fora do Linux não é usado. */
    public enum PasteKeys { CTRL_V, CTRL_SHIFT_V }

    /** Limpeza do texto ditado. NENHUMA: literal. BASICA: regras locais (gaguejo/hesitação). IA: um modelo reescreve. */
    public enum Cleanup { NENHUMA, BASICA, IA }

    /**
     * Endpoint compatível com a API de chat da OpenAI, usado pela limpeza por IA. Serve para um modelo LOCAL
     * (llama.cpp, Ollama, LM Studio: baseUrl tipo http://localhost:11434/v1) ou para a nuvem com a sua chave
     * (ex.: https://api.openai.com/v1). Só o texto do ditado é enviado, nunca o áudio nem dados pessoais.
     * @param baseUrl raiz da API, sem a barra final; o cliente chama baseUrl + "/chat/completions"
     * @param model   nome do modelo (ex.: "llama3.1", "gpt-4o-mini")
     * @param key     chave da API, ou vazio para um servidor local que não pede chave; guardada em config.json
     */
    public record AiSettings(String baseUrl, String model, String key) {
        public AiSettings {
            baseUrl = baseUrl == null ? "" : baseUrl.strip();
            model = model == null ? "" : model.strip();
            key = key == null ? "" : key.strip();
        }

        public static AiSettings defaults() {
            return new AiSettings("", "", "");
        }

        /** Dá para chamar: tem endereço e modelo (a chave pode faltar num servidor local). */
        public boolean configured() {
            return !baseUrl.isBlank() && !model.isBlank();
        }
    }

    public enum Model { LEVE, EQUILIBRADO, PRECISO, RAPIDO }

    public enum Sound { ARARA, PIXEL, SUAVE }

    public enum SoundLength {
        CURTA(0.6), NORMAL(1), LONGA(1.5);
        public final double factor;

        SoundLength(double f) { factor = f; }
    }

    /** COMPLETO: cartão com texto ao vivo no pé da tela; ARARA: só a arara, sem fundo, no canto inferior direito. */
    public enum PopupStyle { COMPLETO, ARARA }

    /** No Mac: AUTO usa a GPU (Metal), CPU_ONLY não; CPU (antigo) = AUTO, menos no M1. */
    public enum Accel { CPU, VULKAN, AUTO, CPU_ONLY }

    /** Ara ararauna, Anodorhynchus hyacinthinus, Ara chloropterus, Anodorhynchus leari e Primolius maracana. */
    public enum Macaw { CANINDE, AZUL, VERMELHA, LEAR, MARACANA }

    public static Settings defaults() {
        // Igual no macOS: lá não é atalho do sistema (Spotlight é Cmd+Space, fonte de entrada é Ctrl+Space e
        // Ctrl+Option+Space, e o Cmd+Shift+Space virou a Inteligência Visual no macOS 27) e Ctrl não digita caractere.
        return new Settings("Ctrl+Shift+Space", Model.PRECISO, Accel.CPU, null, true, true, true, true, null,
                Macaw.CANINDE, false, false, false, true, Sound.ARARA, 50, SoundLength.NORMAL,
                PopupStyle.COMPLETO, true, AraraCore.LINUX ? PasteKeys.CTRL_SHIFT_V : PasteKeys.CTRL_V, true, Cleanup.BASICA, AiSettings.defaults());
    }

    public Settings withHotkey(String v) {
        return new Settings(v, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withModel(Model v) {
        return new Settings(hotkey, v, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withAccel(Accel v) {
        return new Settings(hotkey, model, v, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withMicrophone(String v) {
        return new Settings(hotkey, model, accel, v, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withStartWithWindows(boolean v) {
        return new Settings(hotkey, model, accel, microphone, v, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withShowPopup(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, v, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withEscCancels(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, v, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withCheckUpdates(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, v, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withSkippedVersion(String v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, v, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withMacaw(Macaw v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, v, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withLightMode(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, v, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withMacawIcon(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, v, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withHoldToTalk(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, v, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withSoundOn(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, v, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withSound(Sound v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, v, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withSoundVolume(int v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, Math.max(0, Math.min(100, v)), soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withPopupStyle(PopupStyle v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, v, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withSoundLength(SoundLength v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, v, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withHideDock(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, v, pasteKeys, warnNoPaste, cleanup, ai);
    }

    public Settings withPasteKeys(PasteKeys v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, v, warnNoPaste, cleanup, ai);
    }

    public Settings withWarnNoPaste(boolean v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, v, cleanup, ai);
    }

    public Settings withCleanup(Cleanup v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, v, ai);
    }

    public Settings withAi(AiSettings v) {
        return new Settings(hotkey, model, accel, microphone, startWithWindows, showPopup, escCancels, checkUpdates, skippedVersion, macaw, lightMode, macawIcon, holdToTalk, soundOn, sound, soundVolume, soundLength, popupStyle, hideDock, pasteKeys, warnNoPaste, cleanup, v);
    }
}
