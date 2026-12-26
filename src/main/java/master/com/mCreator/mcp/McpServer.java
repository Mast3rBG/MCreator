package master.com.mCreator.mcp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import master.com.mCreator.MCreator;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A minimal MCP server (Streamable HTTP transport, JSON responses only).
 *
 * <p>Claude sends JSON-RPC to {@code POST /mcp}; we answer {@code initialize},
 * {@code ping}, {@code tools/list} and {@code tools/call}. No SSE stream is
 * offered, which the spec allows. Bound to 127.0.0.1 by default so only your
 * own PC can reach it.</p>
 */
public final class McpServer {

    private static final String DEFAULT_PROTOCOL = "2025-06-18";
    private static final int MAX_BODY = 1 << 20;

    private final MCreator plugin;
    private final McpTools tools;
    private final Gson gson = new Gson();
    private HttpServer server;
    private ExecutorService pool;
    private String token;

    public McpServer(MCreator plugin, McpTools tools) {
        this.plugin = plugin;
        this.tools = tools;
    }

    public void start() throws IOException {
        String host = plugin.getConfig().getString("mcp.host", "127.0.0.1");
        int port = plugin.getConfig().getInt("mcp.port", 8765);
        token = plugin.getConfig().getString("mcp.token", "");

        server = HttpServer.create(new InetSocketAddress(host, port), 0);
        pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "MCreator-MCP");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(pool);
        server.createContext("/mcp", this::handle);
        server.createContext("/", ex -> {
            byte[] body = "MCreator MCP server. Point your MCP client at /mcp\n".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        plugin.getLogger().info("MCP server listening on http://" + host + ":" + port + "/mcp");
        if (!host.equals("127.0.0.1") && !host.equalsIgnoreCase("localhost") && (token == null || token.isBlank())) {
            plugin.getLogger().warning("MCP server is reachable from other machines and mcp.token is empty - set a token!");
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            if (!originAllowed(ex)) {
                send(ex, 403, null);
                return;
            }
            if (token != null && !token.isBlank() && !authorized(ex)) {
                send(ex, 401, error(null, -32001, "Missing or wrong token"));
                return;
            }
            String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
            if (method.equals("GET")) {
                ex.getResponseHeaders().add("Allow", "POST, DELETE");
                send(ex, 405, null); // we don't offer a server-to-client SSE stream
                return;
            }
            if (method.equals("DELETE")) {
                send(ex, 200, null);
                return;
            }
            if (!method.equals("POST")) {
                send(ex, 405, null);
                return;
            }

            JsonElement request;
            try (InputStream in = ex.getRequestBody()) {
                byte[] bytes = in.readNBytes(MAX_BODY + 1);
                if (bytes.length > MAX_BODY) {
                    send(ex, 413, error(null, -32600, "Request too large"));
                    return;
                }
                request = JsonParser.parseReader(new InputStreamReader(
                        new java.io.ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
            } catch (Exception e) {
                send(ex, 400, error(null, -32700, "Parse error"));
                return;
            }

            if (request.isJsonArray()) {
                JsonArray out = new JsonArray();
                for (JsonElement e : request.getAsJsonArray()) {
                    JsonObject r = dispatch(ex, e.getAsJsonObject());
                    if (r != null) {
                        out.add(r);
                    }
                }
                if (out.isEmpty()) {
                    send(ex, 202, null);
                } else {
                    send(ex, 200, out);
                }
                return;
            }
            JsonObject response = dispatch(ex, request.getAsJsonObject());
            if (response == null) {
                send(ex, 202, null);
            } else {
                send(ex, 200, response);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("MCP request failed: " + t);
            send(ex, 500, error(null, -32603, "Internal error: " + t.getMessage()));
        } finally {
            ex.close();
        }
    }

    /** Returns null for notifications (no reply expected). */
    private JsonObject dispatch(HttpExchange ex, JsonObject msg) {
        JsonElement id = msg.get("id");
        String method = msg.has("method") ? msg.get("method").getAsString() : "";
        JsonObject params = msg.has("params") && msg.get("params").isJsonObject()
                ? msg.getAsJsonObject("params") : new JsonObject();

        if (id == null || id.isJsonNull()) {
            return null; // notification, e.g. notifications/initialized
        }

        switch (method) {
            case "initialize" -> {
                JsonObject result = new JsonObject();
                String requested = params.has("protocolVersion") ? params.get("protocolVersion").getAsString() : DEFAULT_PROTOCOL;
                result.addProperty("protocolVersion", requested);
                JsonObject caps = new JsonObject();
                JsonObject toolCaps = new JsonObject();
                toolCaps.addProperty("listChanged", false);
                caps.add("tools", toolCaps);
                result.add("capabilities", caps);
                JsonObject info = new JsonObject();
                info.addProperty("name", "mcreator");
                info.addProperty("version", plugin.getPluginMeta().getVersion());
                result.add("serverInfo", info);
                result.addProperty("instructions", McpTools.INSTRUCTIONS);
                ex.getResponseHeaders().add("Mcp-Session-Id", UUID.randomUUID().toString());
                return ok(id, result);
            }
            case "ping" -> {
                return ok(id, new JsonObject());
            }
            case "tools/list" -> {
                JsonObject result = new JsonObject();
                result.add("tools", tools.definitions());
                return ok(id, result);
            }
            case "tools/call" -> {
                String name = params.has("name") ? params.get("name").getAsString() : "";
                JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject()
                        ? params.getAsJsonObject("arguments") : new JsonObject();
                return ok(id, tools.call(name, args));
            }
            default -> {
                return error(id, -32601, "Method not found: " + method);
            }
        }
    }

    private boolean originAllowed(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin == null || origin.isBlank() || origin.equals("null")) {
            return true; // not a browser
        }
        try {
            String host = URI.create(origin).getHost();
            return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
        } catch (Exception e) {
            return false;
        }
    }

    private boolean authorized(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.equals("Bearer " + token)) {
            return true;
        }
        String query = ex.getRequestURI().getRawQuery();
        return query != null && query.contains("token=" + token);
    }

    private static JsonObject ok(JsonElement id, JsonElement result) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id);
        o.add("result", result);
        return o;
    }

    private static JsonObject error(JsonElement id, int code, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id);
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        o.add("error", err);
        return o;
    }

    private void send(HttpExchange ex, int status, JsonElement body) throws IOException {
        if (body == null) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        byte[] bytes = gson.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
