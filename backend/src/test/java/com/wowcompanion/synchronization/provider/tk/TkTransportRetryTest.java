package com.wowcompanion.synchronization.provider.tk;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TkTransportRetryTest {
    @Test
    void oneAttemptJvmConfigurationDoesNotRetryAnInterruptedResponse() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.close();
        });
        server.start();
        Process child = null;
        try {
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            child = new ProcessBuilder(java, "-Djdk.httpclient.redirects.retrylimit=1",
                    "-Djdk.httpclient.disableRetryConnect=true", "-cp",
                    System.getProperty("java.class.path"), Client.class.getName(),
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/")
                    .redirectErrorStream(true).start();
            assertTrue(child.waitFor(15, TimeUnit.SECONDS), "Test client timed out");
            assertEquals(0, child.exitValue(), new String(child.getInputStream().readAllBytes()));
            assertEquals(1, requests.get());
        } finally {
            if (child != null && child.isAlive()) {
                child.destroyForcibly();
            }
            server.stop(0);
        }
    }

    public static class Client {
        public static void main(String[] args) throws Exception {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder(URI.create(args[0]))
                    .timeout(Duration.ofSeconds(5)).GET().build();
            try {
                client.send(request, HttpResponse.BodyHandlers.discarding());
                throw new IllegalStateException("The test server unexpectedly returned a response.");
            } catch (IOException expected) {
                // The server intentionally closes the response before sending headers.
            }
        }
    }
}
