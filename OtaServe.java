// Home test server: serves ONLY files directly inside the ota folder, GET only, read-only.
// Run: java OtaServe.java <otaDir> [port] [bytesPerSecond]
//   bytesPerSecond (optional) slows .apk/.html downloads so a WiFi drop can be tested mid-download.
// Supports "Range: bytes=N-" so the app's resume can be tested too.
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;

public class OtaServe {
    public static void main(String[] a) throws Exception {
        final Path dir = Paths.get(a[0]).toAbsolutePath().normalize();
        int port = a.length > 1 ? Integer.parseInt(a[1]) : 8765;
        final int bps = a.length > 2 ? Integer.parseInt(a[2]) : 0;
        HttpServer s = HttpServer.create(new InetSocketAddress(port), 0);
        s.createContext("/", ex -> {
            String name = ex.getRequestURI().getPath().replaceFirst("^/", "");
            Path f = dir.resolve(name).normalize();
            boolean ok = "GET".equals(ex.getRequestMethod()) && name.matches("[A-Za-z0-9._-]+")
                && f.getParent().equals(dir) && Files.isRegularFile(f);
            String range = ex.getRequestHeaders().getFirst("Range");
            System.out.println(ex.getRemoteAddress().getAddress().getHostAddress() + " GET /" + name
                + (range != null ? " [" + range + "]" : "") + (ok ? " 200" : " 404"));
            if (!ok) { ex.sendResponseHeaders(404, -1); ex.close(); return; }
            byte[] b = Files.readAllBytes(f);
            int from = 0;
            if (range != null && range.matches("bytes=\\d+-")) {
                from = Integer.parseInt(range.substring(6, range.length() - 1));
                if (from >= b.length) { ex.sendResponseHeaders(416, -1); ex.close(); return; }
            }
            ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
            if (from > 0) {
                ex.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + (b.length - 1) + "/" + b.length);
                ex.sendResponseHeaders(206, b.length - from);
            } else ex.sendResponseHeaders(200, b.length);
            boolean slow = bps > 0 && (name.endsWith(".apk") || name.endsWith(".html"));
            try (OutputStream o = ex.getResponseBody()) {
                int chunk = slow ? Math.max(1024, bps / 4) : b.length;
                for (int i = from; i < b.length; i += chunk) {
                    o.write(b, i, Math.min(chunk, b.length - i));
                    o.flush();
                    if (slow) try { Thread.sleep(250); } catch (InterruptedException e) { return; }
                }
            } catch (IOException e) {
                System.out.println("  client dropped");
            }
        });
        s.start();
        System.out.println("Serving " + dir + " on port " + port + (bps > 0 ? " (slow: " + bps + " B/s)" : ""));
    }
}
