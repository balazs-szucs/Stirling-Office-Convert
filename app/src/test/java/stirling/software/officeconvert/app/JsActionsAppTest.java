package stirling.software.officeconvert.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The app reports the JavaScript a PDF-to-text conversion left out in its X-Warnings header. */
class JsActionsAppTest {

    private HttpServer server;

    private ConvertHandler handler;

    private final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (handler != null) {
            handler.close();
        }
    }

    @Test
    void convertingToTextReportsTheJavaScriptLeftOut() throws Exception {
        Limits limits = new Limits("127.0.0.1", 0, 64L << 20, 0, 300, 2, 4, 30, 0, null, 60, 100, false, "off", 1, "");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        handler = new ConvertHandler(limits, null);
        server.createContext("/convert", handler);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/convert?format=txt";
        Path fixture = Path.of("../core/src/test/resources/synth/js-actions/input.pdf");
        HttpResponse<byte[]> r = client.send(
                HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofByteArray(Files.readAllBytes(fixture))).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, r.statusCode(), () -> new String(r.body(), StandardCharsets.UTF_8));
        String body = new String(r.body(), StandardCharsets.UTF_8);
        assertTrue(body.contains("Visible text FD452"), body);
        assertFalse(body.contains("app.alert"), body);
        String warnings = r.headers().firstValue("X-Warnings").orElse("");
        String shown = URLDecoder.decode(warnings, StandardCharsets.UTF_8);
        assertTrue(shown.contains("Document JavaScript was left out"), shown);
        assertTrue(shown.contains("JavaScript actions on links, annotations or form fields were left out"), shown);
    }
}
