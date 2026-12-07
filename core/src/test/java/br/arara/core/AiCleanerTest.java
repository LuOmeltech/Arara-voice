package br.arara.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AiCleanerTest {
    private HttpServer server;
    private String base;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    /** Monta um endpoint /v1/chat/completions que responde com o conteúdo dado e o código HTTP dado. */
    private void respond(int status, String content) {
        server.createContext("/v1/chat/completions", ex -> {
            lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            byte[] out = content == null ? new byte[0]
                    : ("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":" + Json.quote(content) + "}}]}")
                            .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
    }

    private Settings.AiSettings ai(String key) {
        return new Settings.AiSettings(base, "modelo-teste", key);
    }

    @Test
    void usaORetornoDoModeloEnviaTextoEChave() {
        respond(200, "Manda na sexta.");
        String out = AiCleaner.clean("é... manda na quinta, quer dizer, na sexta", ai("sk-123"));
        assertEquals("Manda na sexta.", out);
        assertTrue(lastBody.get().contains("manda na quinta, quer dizer, na sexta"), "envia o texto bruto");
        assertTrue(lastBody.get().contains("\"model\":\"modelo-teste\""));
        assertEquals("Bearer sk-123", lastAuth.get());
    }

    @Test
    void semChaveNaoMandaAuthorization() {
        respond(200, "Ok.");
        assertEquals("Ok.", AiCleaner.clean("ok", ai("")));
        assertEquals(null, lastAuth.get(), "servidor local sem chave");
    }

    @Test
    void tiraAspasECercasDeCodigo() {
        respond(200, "```\nTexto limpo.\n```");
        assertEquals("Texto limpo.", AiCleaner.clean("texto", ai("")));
    }

    @Test
    void erroHttpCaiNaLimpezaBasica() {
        respond(500, null);
        // 500 -> básica local: junta o gaguejo, sem rede.
        assertEquals("Eu quero.", AiCleaner.clean("eu eu quero.", ai("k")));
    }

    @Test
    void semConfiguracaoNaoChamaRedeEUsaBasica() {
        // baseUrl vazio: nem tenta a rede.
        assertEquals("Eu quero.", AiCleaner.clean("eu eu quero.", Settings.AiSettings.defaults()));
    }

    @Test
    void respostaSemConteudoCaiNaBasica() {
        server.createContext("/v1/chat/completions", ex -> {
            byte[] out = "{\"erro\":\"nao autorizado\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        assertEquals("Eu quero.", AiCleaner.clean("eu eu quero.", ai("k")));
    }

    @Test
    void endpointJuntaCaminhoSemDuplicarBarra() {
        assertEquals("http://x/v1/chat/completions", AiCleaner.endpoint("http://x/v1"));
        assertEquals("http://x/v1/chat/completions", AiCleaner.endpoint("http://x/v1/"));
    }
}
