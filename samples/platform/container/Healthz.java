import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * HEALTHCHECK of the images (Day 14). Distroless images have no shell, curl or wget; this class needs only the Java
 * runtime that is in the image anyway. Exit 0 when GET /healthz on HTTP_PORT answers 200 within 2 s, otherwise 1.
 * Kubernetes does not use it (it has its own probes); Docker, Compose and a local run do.
 */
public final class Healthz {

    public static void main(String[] args) {
        String port = System.getenv().getOrDefault("HTTP_PORT", "8080");
        try {
            HttpResponse<Void> r = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
                    .send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/healthz")).timeout(Duration.ofSeconds(2)).build(), HttpResponse.BodyHandlers.discarding());
            System.exit(r.statusCode() == 200 ? 0 : 1);
        } catch (Exception e) {
            System.exit(1);
        }
    }
}
