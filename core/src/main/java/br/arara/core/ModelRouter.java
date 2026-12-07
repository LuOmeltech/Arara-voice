package br.arara.core;

import java.io.IOException;
import java.util.function.Supplier;

/**
 * Escolhe o motor pelo modelo das configurações: Parakeet para RAPIDO, Whisper para os outros. Só um fica carregado:
 * trocar de modelo libera o outro (o Parakeet usa ~3 GB).
 */
final class ModelRouter implements Transcriber, AutoCloseable {
    final WhisperTranscriber whisper;
    final ParakeetTranscriber parakeet;
    private final Supplier<Settings.Model> model;

    ModelRouter(WhisperTranscriber whisper, ParakeetTranscriber parakeet, Supplier<Settings.Model> model) {
        this.whisper = whisper;
        this.parakeet = parakeet;
        this.model = model;
    }

    /** O motor do modelo atual; fecha o outro. */
    private Transcriber active() {
        if (model.get() == Settings.Model.RAPIDO) {
            whisper.close();
            return parakeet;
        }
        parakeet.close();
        return whisper;
    }

    void prepare(AraraCore.DownloadProgress progress) throws IOException {
        if (active() == parakeet) parakeet.prepare(progress);
        else whisper.prepare(progress);
    }

    @Override
    public String transcribe(short[] pcm16k) {
        return active().transcribe(pcm16k);
    }

    @Override
    public String transcribe(short[] pcm16k, String previous) {
        return active().transcribe(pcm16k, previous);
    }

    @Override
    public void close() {
        whisper.close();
        parakeet.close();
    }
}
