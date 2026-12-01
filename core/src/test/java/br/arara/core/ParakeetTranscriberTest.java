package br.arara.core;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ParakeetTranscriberTest {
    private static ParakeetTranscriber make(Path dir, AtomicReference<Settings.Model> model) {
        ParakeetTranscriber p = new ParakeetTranscriber(dir, model::get, 1);
        p.load = false;
        return p;
    }

    @Test
    void baixaOsQuatroArquivosDoCommitFixoComProgressoSomado(@TempDir Path dir) throws Exception {
        ParakeetTranscriber p = make(dir, new AtomicReference<>(Settings.Model.RAPIDO));
        List<String> urls = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        p.downloader = (url, sha, target, progress, cancelled) -> {
            urls.add(url.toString());
            hashes.add(sha);
            progress.update(0, 10);
            progress.update(10, 10);
            Files.createDirectories(target.getParent());
            Files.writeString(target, "x");
            return true;
        };
        List<Long> done = new ArrayList<>();
        p.prepare((d, t) -> {
            assertEquals(ParakeetTranscriber.TOTAL, t);
            done.add(d);
        });
        assertEquals(4, urls.size());
        for (String u : urls) assertTrue(u.startsWith(ParakeetTranscriber.MODEL_URL), u);
        assertTrue(urls.get(0).endsWith("/ed5d745623472f97cfc2e6c2916ee248798fc5a8/encoder.int8.onnx"));
        assertEquals("1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479", hashes.get(0));
        for (var part : ParakeetTranscriber.PARTS) assertTrue(Files.exists(dir.resolve(ParakeetTranscriber.DIR).resolve(part.name())));
        assertEquals(ParakeetTranscriber.TOTAL, done.get(done.size() - 1));
        assertTrue(done.stream().sorted().toList().equals(done), "progresso nunca anda para trás: " + done);
        assertTrue(ParakeetTranscriber.TOTAL > 660_000_000L && ParakeetTranscriber.TOTAL < 680_000_000L);
    }

    @Test
    void retomaSoOQueFalta(@TempDir Path dir) throws Exception {
        Path d = dir.resolve(ParakeetTranscriber.DIR);
        Files.createDirectories(d);
        Files.writeString(d.resolve("encoder.int8.onnx"), "ja baixado");
        ParakeetTranscriber p = make(dir, new AtomicReference<>(Settings.Model.RAPIDO));
        List<String> pedidos = new ArrayList<>();
        p.downloader = (url, sha, target, progress, cancelled) -> {
            pedidos.add(target.getFileName().toString());
            Files.createDirectories(target.getParent());
            Files.writeString(target, "x");
            return true;
        };
        List<Long> done = new ArrayList<>();
        p.prepare((x, t) -> done.add(x));
        assertEquals(List.of("decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"), pedidos);
        assertTrue(done.get(0) >= ParakeetTranscriber.PARTS.get(0).size(), "o que já existe conta no progresso");
    }

    @Test
    void cancelarParaSemBaixarOResto(@TempDir Path dir) throws Exception {
        AtomicReference<Settings.Model> model = new AtomicReference<>(Settings.Model.RAPIDO);
        ParakeetTranscriber p = make(dir, model);
        List<String> pedidos = new ArrayList<>();
        p.downloader = (url, sha, target, progress, cancelled) -> {
            pedidos.add(target.getFileName().toString());
            model.set(Settings.Model.PRECISO); // o usuário trocou de modelo no meio
            assertTrue(cancelled.getAsBoolean());
            return false;
        };
        p.prepare((d, t) -> {});
        assertEquals(1, pedidos.size());
        assertFalse(p.loaded());
    }

    @Test
    void falhaDeDownloadSobe(@TempDir Path dir) {
        ParakeetTranscriber p = make(dir, new AtomicReference<>(Settings.Model.RAPIDO));
        p.downloader = (url, sha, target, progress, cancelled) -> {
            throw new WhisperTranscriber.ChecksumMismatch();
        };
        assertThrows(WhisperTranscriber.ChecksumMismatch.class, () -> p.prepare((d, t) -> {}));
    }

    @Test
    void roteadorBaixaSoOMotorDoModeloEscolhido(@TempDir Path dir) throws Exception {
        AtomicReference<Settings.Model> model = new AtomicReference<>(Settings.Model.RAPIDO);
        WhisperTranscriber w = new WhisperTranscriber(dir, model::get, 1);
        ParakeetTranscriber p = make(dir, model);
        List<String> quem = new ArrayList<>();
        w.downloader = (url, sha, target, progress, cancelled) -> {
            quem.add("whisper");
            throw new IOException("sem rede");
        };
        p.downloader = (url, sha, target, progress, cancelled) -> {
            quem.add("parakeet");
            Files.createDirectories(target.getParent());
            Files.writeString(target, "x");
            return true;
        };
        ModelRouter r = new ModelRouter(w, p, model::get);
        r.prepare((d, t) -> {});
        assertEquals(List.of("parakeet", "parakeet", "parakeet", "parakeet"), quem);
        quem.clear();
        model.set(Settings.Model.LEVE);
        assertThrows(IOException.class, () -> r.prepare((d, t) -> {}));
        assertEquals(List.of("whisper"), quem);
        r.close();
    }

    @Test
    void whisperIgnoraORapidoSemQuebrar(@TempDir Path dir) throws Exception {
        WhisperTranscriber w = new WhisperTranscriber(dir, () -> Settings.Model.RAPIDO, 1);
        w.downloader = (url, sha, target, progress, cancelled) -> fail("não é Whisper");
        w.prepare((d, t) -> {});
    }

    @Test
    void rapidoVaiEVoltaNoJson(@TempDir Path dir) {
        Path file = dir.resolve("config.json");
        new JsonSettingsStore(file).save(Settings.defaults().withModel(Settings.Model.RAPIDO));
        assertEquals(Settings.Model.RAPIDO, new JsonSettingsStore(file).load().model());
        assertEquals(Settings.Model.PRECISO, Settings.defaults().model(), "o padrão segue o Preciso");
    }
}
