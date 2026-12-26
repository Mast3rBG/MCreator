package master.com.mCreator.bridge;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lets Claude Desktop talk to the plugin's MCP server.
 *
 * <p>Claude Desktop starts local MCP servers as a process and speaks JSON-RPC
 * over stdin/stdout. This class is that process: it forwards each line to the
 * plugin's HTTP endpoint and prints the reply. It has no Bukkit dependencies,
 * so it runs straight from the plugin jar:</p>
 *
 * <pre>java -cp MCreator-1.0.jar master.com.mCreator.bridge.StdioBridge http://127.0.0.1:8765/mcp [token]</pre>
 */
public final class StdioBridge {

    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|-?\\d+)");

    private StdioBridge() {
    }

    public static void main(String[] args) throws Exception {
        String url = args.length > 0 ? args[0] : "http://127.0.0.1:8765/mcp";
        String token = args.length > 1 ? args[1] : null;

        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        System.setOut(System.err); // anything else printed must not corrupt the protocol stream

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        String sessionId = null;
        String protocol = null;

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(line, StandardCharsets.UTF_8));
            if (sessionId != null) {
                req.header("Mcp-Session-Id", sessionId);
            }
            if (protocol != null) {
                req.header("MCP-Protocol-Version", protocol);
            }
            if (token != null && !token.isBlank()) {
                req.header("Authorization", "Bearer " + token);
            }
            try {
                HttpResponse<String> res = client.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                sessionId = res.headers().firstValue("Mcp-Session-Id").orElse(sessionId);
                String body = res.body();
                if (protocol == null && body != null) {
                    Matcher m = Pattern.compile("\"protocolVersion\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
                    if (m.find()) {
                        protocol = m.group(1);
                    }
                }
                if (res.statusCode() == 202 || body == null || body.isBlank()) {
                    continue;
                }
                out.println(body.replace("\n", ""));
            } catch (Exception e) {
                System.err.println("MCreator bridge: " + e);
                String id = idOf(line);
                if (id != null) {
                    out.println("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32000,\"message\":"
                            + "\"Can't reach the MCreator plugin at " + url
                            + " - is the Minecraft server running with MCreator enabled?\"}}");
                }
            }
        }
    }

    private static String idOf(String json) {
        Matcher m = ID.matcher(json);
        return m.find() ? m.group(1) : null;
    }
}
