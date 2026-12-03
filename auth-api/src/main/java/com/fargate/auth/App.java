package com.fargate.auth;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

// Auth API: registro, login y validacion de tokens.
// DB_ENGINE=sqlite usa SQLite (local), DB_ENGINE=dynamodb usa DynamoDB (AWS).
public class App {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long TOKEN_TTL_SECONDS = 3600;

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? def : v;
    }

    private static final String DB_ENGINE = env("DB_ENGINE", "sqlite").toLowerCase();
    private static final byte[] SECRET = env("JWT_SECRET", "local-dev-secret").getBytes(StandardCharsets.UTF_8);
    private static AccountStore store;

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("PORT", "8001"));
        if (DB_ENGINE.equals("dynamodb")) {
            store = new DynamoAccountStore(env("TABLE_NAME", "auth_table"), env("AWS_REGION", "us-east-2"));
        } else {
            store = new SqliteAccountStore(env("SQLITE_PATH", "/data/auth.db"));
        }

        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/", App::route);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.printf("auth-api listening on :%d (db_engine=%s, database=%s)%n",
                port, DB_ENGINE, store.description());
    }

    private static void route(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath().replaceAll("/+$", "");
        if (path.isEmpty()) path = "/";
        try {
            if (method.equals("GET") && (path.equals("/") || path.equals("/health"))) {
                send(ex, 200, Map.of("service", "auth-api", "status", "ok",
                        "db_engine", DB_ENGINE, "database", store.description()));
            } else if (method.equals("POST") && path.equals("/register")) {
                register(ex);
            } else if (method.equals("POST") && path.equals("/login")) {
                login(ex);
            } else if (method.equals("GET") && path.equals("/validate")) {
                validate(ex);
            } else if (method.equals("GET") && path.equals("/accounts")) {
                send(ex, 200, store.list());
            } else if (method.equals("GET") && path.startsWith("/accounts/")) {
                AccountStore.Account a = store.find(decode(path.substring("/accounts/".length())));
                if (a == null) send(ex, 404, Map.of("error", "account not found"));
                else send(ex, 200, a.publicView());
            } else if (method.equals("DELETE") && path.startsWith("/accounts/")) {
                String username = decode(path.substring("/accounts/".length()));
                if (store.delete(username)) send(ex, 200, Map.of("message", "account deleted", "username", username));
                else send(ex, 404, Map.of("error", "account not found"));
            } else {
                send(ex, 404, Map.of("error", "route not found"));
            }
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, Map.of("error", String.valueOf(e.getMessage())));
        } finally {
            System.out.printf("%s %s -> %d%n", method, ex.getRequestURI(), ex.getResponseCode());
        }
    }

    private static void register(HttpExchange ex) throws Exception {
        Map<?, ?> body = readBody(ex);
        String username = str(body.get("username"));
        String password = str(body.get("password"));
        if (username.isBlank() || password.isBlank()) {
            send(ex, 400, Map.of("error", "username and password are required"));
            return;
        }
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        String saltB64 = Base64.getEncoder().encodeToString(salt);
        AccountStore.Account account = new AccountStore.Account(
                username, hash(password, salt), saltB64, Instant.now().toString());
        if (!store.create(account)) {
            send(ex, 409, Map.of("error", "username already exists"));
            return;
        }
        send(ex, 201, account.publicView());
    }

    private static void login(HttpExchange ex) throws Exception {
        Map<?, ?> body = readBody(ex);
        String username = str(body.get("username"));
        String password = str(body.get("password"));
        AccountStore.Account a = store.find(username);
        if (a == null || !MessageDigest.isEqual(
                a.passwordHash().getBytes(StandardCharsets.UTF_8),
                hash(password, Base64.getDecoder().decode(a.salt())).getBytes(StandardCharsets.UTF_8))) {
            send(ex, 401, Map.of("error", "invalid credentials"));
            return;
        }
        long exp = Instant.now().getEpochSecond() + TOKEN_TTL_SECONDS;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "login successful");
        out.put("username", username);
        out.put("token", sign(username + "|" + exp));
        out.put("expires_in", TOKEN_TTL_SECONDS);
        send(ex, 200, out);
    }

    private static void validate(HttpExchange ex) throws Exception {
        String header = ex.getRequestHeaders().getFirst("Authorization");
        String token = header != null && header.startsWith("Bearer ") ? header.substring(7) : "";
        String[] parts = token.split("\\.");
        try {
            if (parts.length == 2) {
                String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
                if (MessageDigest.isEqual(sign(payload).getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8))) {
                    String[] p = payload.split("\\|");
                    if (Long.parseLong(p[1]) > Instant.now().getEpochSecond()) {
                        send(ex, 200, Map.of("valid", true, "username", p[0]));
                        return;
                    }
                }
            }
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException ignored) {
            // Token mal formado: se responde 401.
        }
        send(ex, 401, Map.of("valid", false, "error", "invalid or expired token"));
    }

    private static String hash(String password, byte[] salt) throws Exception {
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 65536, 256);
        byte[] h = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        return Base64.getEncoder().encodeToString(h);
    }

    private static String sign(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        byte[] sig = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return enc.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + enc.encodeToString(sig);
    }

    private static Map<?, ?> readBody(HttpExchange ex) {
        try (InputStream in = ex.getRequestBody()) {
            byte[] bytes = in.readAllBytes();
            return bytes.length == 0 ? Map.of() : JSON.readValue(bytes, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
