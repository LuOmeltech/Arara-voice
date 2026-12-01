package br.arara.core;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/**
 * Bench: Whisper (WhisperTranscriber atual) x Parakeet TDT 0.6B v3 int8 (sherpa-onnx), no mesmo áudio.
 * Uso: ParakeetBench <leve|equilibrado|preciso|preciso-cpu|parakeet> <pasta de áudio com refs.tsv> <pasta de modelos; o Parakeet fica em parakeet-tdt-0.6b-v3-int8/ e baixa se faltar> [threads]
 * Um motor por processo, para medir a RAM de pico de fora (/usr/bin/time -l).
 */
public final class ParakeetBench {
    public static void main(String[] a) throws Exception {
        String engine = a[0];
        Path audio = Path.of(a[1]);
        Path models = Path.of(a[2]);
        int threads = a.length > 3 ? Integer.parseInt(a[3]) : Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
        List<String[]> refs = new ArrayList<>();
        for (String l : Files.readAllLines(audio.resolve("refs.tsv"))) if (!l.isBlank()) refs.add(l.split("\t", 2));

        Function<short[], String> run;
        AutoCloseable closer;
        long t = System.nanoTime();
        if (engine.equals("parakeet")) {
            ParakeetTranscriber pk = new ParakeetTranscriber(models, () -> Settings.Model.RAPIDO, threads);
            pk.prepare((done, total) -> {});
            run = pk::transcribe;
            closer = pk;
            System.out.println("parakeet: sherpa-onnx cpu threads=" + threads);
        } else {
            Settings.Model m = switch (engine) {
                case "leve" -> Settings.Model.LEVE;
                case "equilibrado" -> Settings.Model.EQUILIBRADO;
                default -> Settings.Model.PRECISO;
            };
            boolean gpu = !engine.endsWith("-cpu");
            WhisperTranscriber w = new WhisperTranscriber(models, () -> m, threads);
            if (gpu) w.gpu(() -> true, models.resolve("gpu.marker"));
            w.prepare((d, tot) -> {});
            run = w::transcribe;
            closer = w;
            System.out.println("whisper: gpu=" + gpu + " threads=" + threads);
        }
        // a primeira transcrição inclui o aquecimento (kernels/Metal): conta como parte da carga
        short[] warm = wav(audio.resolve("curta.wav").toFile());
        run.apply(warm);
        double load = (System.nanoTime() - t) / 1e9;
        System.out.printf(Locale.ROOT, "CARGA %.2f s (inclui 1 transcrição de aquecimento)%n", load);

        double totalSec = 0, totalAudio = 0;
        int errs = 0, words = 0;
        for (String[] r : refs) {
            short[] pcm = wav(audio.resolve(r[0] + ".wav").toFile());
            long t0 = System.nanoTime();
            String hyp = run.apply(pcm);
            double sec = (System.nanoTime() - t0) / 1e9, dur = pcm.length / 16000.0;
            String[] ref = norm(r[1]), hy = norm(hyp);
            int e = edit(ref, hy);
            errs += e;
            words += ref.length;
            totalSec += sec;
            totalAudio += dur;
            System.out.printf(Locale.ROOT, "ARQ %s dur=%.1f t=%.2f rtf=%.3f wer=%.1f%%%nREF %s%nHIP %s%n", r[0], dur, sec, sec / dur,
                    100.0 * e / ref.length, r[1], hyp);
        }
        System.out.printf(Locale.ROOT, "TOTAL engine=%s WER=%.2f%% (%d/%d) tempo=%.2f s audio=%.1f s RTF=%.3f%n", engine,
                100.0 * errs / words, errs, words, totalSec, totalAudio, totalSec / totalAudio);
        closer.close();
    }

    static String[] norm(String s) {
        // caixa e pontuação; mantém acentos e dígitos
        String x = Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}\\s]", " ").strip();
        return x.isEmpty() ? new String[0] : x.split("\\s+");
    }

    static int edit(String[] r, String[] h) {
        int[][] d = new int[r.length + 1][h.length + 1];
        for (int i = 0; i <= r.length; i++) d[i][0] = i;
        for (int j = 0; j <= h.length; j++) d[0][j] = j;
        for (int i = 1; i <= r.length; i++)
            for (int j = 1; j <= h.length; j++)
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + (r[i - 1].equals(h[j - 1]) ? 0 : 1));
        return d[r.length][h.length];
    }

    static short[] wav(File f) throws Exception {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(f)) {
            byte[] b = in.readAllBytes();
            short[] s = new short[b.length / 2];
            for (int i = 0; i < s.length; i++) s[i] = (short) ((b[2 * i] & 0xff) | (b[2 * i + 1] << 8));
            return s;
        }
    }
}
