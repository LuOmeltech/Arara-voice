package br.arara.core;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Modelo Rápido: NVIDIA Parakeet TDT 0.6B v3 (int8, ONNX) no sherpa-onnx, só CPU. Não é Whisper: não usa prompt nem
 * preenche 30 s de áudio, então 3 s de fala levam ~0,1 s. Usa ~3 GB de memória.
 * Baixa os 4 arquivos do modelo (uma vez) para modelsDir/parakeet-tdt-0.6b-v3-int8 e só carrega quando RAPIDO está escolhido.
 */
final class ParakeetTranscriber implements Transcriber, AutoCloseable {
    static final String DIR = "parakeet-tdt-0.6b-v3-int8";
    // Commit fixo do repositório de modelos, para os hashes abaixo não mudarem.
    static final String MODEL_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/"
            + "ed5d745623472f97cfc2e6c2916ee248798fc5a8/";

    record Part(String name, long size, String sha256) {}

    static final List<Part> PARTS = List.of(
            new Part("encoder.int8.onnx", 652282294L, "1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479"),
            new Part("decoder.int8.onnx", 11845274L, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
            new Part("joiner.int8.onnx", 6355277L, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
            new Part("tokens.txt", 93939L, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"));
    static final long TOTAL = PARTS.stream().mapToLong(Part::size).sum();

    private final Path dir;
    private final Supplier<Settings.Model> model;
    private final int threads;
    WhisperTranscriber.Downloader downloader = WhisperTranscriber::download;
    boolean load = true; // os testes baixam arquivos falsos e não carregam
    private volatile OfflineRecognizer recognizer;
    private final ReentrantLock run = new ReentrantLock(); // uma decodificação por vez (a prévia só tenta, não espera)

    ParakeetTranscriber(Path modelsDir, Supplier<Settings.Model> model) {
        this(modelsDir, model, WhisperTranscriber.THREADS);
    }

    ParakeetTranscriber(Path modelsDir, Supplier<Settings.Model> model, int threads) {
        this.dir = modelsDir.resolve(DIR);
        this.model = model;
        this.threads = threads;
    }

    boolean loaded() {
        return recognizer != null;
    }

    /** Baixa (se faltar) e carrega o modelo. progress recebe os bytes de todos os arquivos juntos (total ≈ 670 MB). */
    synchronized void prepare(AraraCore.DownloadProgress progress) throws IOException {
        if (recognizer != null) return;
        long before = 0;
        for (Part p : PARTS) {
            Path file = dir.resolve(p.name());
            if (!Files.exists(file)) {
                long offset = before;
                // Trocou de modelo no meio do download: o .part fica para continuar depois.
                if (!downloader.get(URI.create(MODEL_URL + p.name()), p.sha256(), file,
                        (done, total) -> progress.update(offset + done, TOTAL), () -> model.get() != Settings.Model.RAPIDO)) {
                    return;
                }
            }
            before += p.size();
            progress.update(before, TOTAL);
        }
        if (!load) return;
        OfflineModelConfig mc = OfflineModelConfig.builder()
                .setTransducer(OfflineTransducerModelConfig.builder()
                        .setEncoder(dir.resolve(PARTS.get(0).name()).toString())
                        .setDecoder(dir.resolve(PARTS.get(1).name()).toString())
                        .setJoiner(dir.resolve(PARTS.get(2).name()).toString()).build())
                .setTokens(dir.resolve(PARTS.get(3).name()).toString())
                .setModelType("nemo_transducer").setNumThreads(threads).setProvider("cpu").setDebug(false).build();
        try {
            recognizer = new OfflineRecognizer(OfflineRecognizerConfig.builder()
                    .setOfflineModelConfig(mc).setDecodingMethod("greedy_search").build());
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            throw new IllegalStateException("o sherpa-onnx não carregou o modelo Rápido (memória livre da máquina pode ser pouca)", e);
        }
    }

    @Override
    public String transcribe(short[] pcm16k) {
        try {
            prepare((done, total) -> {}); // a UI deveria ter chamado antes; aqui só garante
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        run.lock();
        try {
            return decode(pcm16k);
        } finally {
            run.unlock();
        }
    }

    // O Parakeet não tem prompt: o texto anterior não ajuda.
    @Override
    public String transcribe(short[] pcm16k, String previous) {
        return transcribe(pcm16k);
    }

    /** Prévia ao vivo: null se o modelo não está carregado ou está ocupado com outro trecho (a rodada é pulada). */
    String tryTranscribe(short[] pcm16k) {
        if (recognizer == null || !run.tryLock()) return null;
        try {
            return recognizer == null ? null : decode(pcm16k);
        } finally {
            run.unlock();
        }
    }

    private String decode(short[] pcm16k) {
        OfflineRecognizer rec = recognizer;
        if (rec == null) throw new IllegalStateException("modelo Rápido não carregado");
        if (pcm16k.length == 0) return "";
        float[] samples = new float[pcm16k.length];
        for (int i = 0; i < samples.length; i++) samples[i] = pcm16k[i] / 32768f;
        OfflineStream stream = rec.createStream();
        try {
            stream.acceptWaveform(samples, Vad.RATE);
            rec.decode(stream);
            return rec.getResult(stream).getText().strip();
        } finally {
            stream.release();
        }
    }

    @Override
    public synchronized void close() {
        run.lock(); // espera a transcrição em andamento
        try {
            if (recognizer != null) recognizer.release();
            recognizer = null;
        } finally {
            run.unlock();
        }
    }
}
