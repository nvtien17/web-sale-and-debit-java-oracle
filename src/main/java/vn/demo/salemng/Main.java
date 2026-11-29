package vn.demo.salemng;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class Main {
    private static final Logger LOG = Logger.getLogger(Main.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final Map<String, Asset> ASSETS = Map.of(
            "/", new Asset("index.html", "text/html; charset=utf-8"),
            "/style.css", new Asset("style.css", "text/css; charset=utf-8"),
            "/app.js", new Asset("app.js", "text/javascript; charset=utf-8"));

    private Main() {}

    private record Asset(String file, String mime) {}

    @FunctionalInterface
    interface Database {
        Connection open() throws SQLException;
    }

    public static void main(String[] args) throws IOException {
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isEmpty()) {
            LOG.severe("Thiếu DB_PASSWORD. Vào Run > Edit Configurations > Environment variables.");
            System.exit(1);
            return;
        }
        String url = System.getenv().getOrDefault("DB_URL", "jdbc:oracle:thin:@//localhost:1521/ORCLPDB");
        String user = System.getenv().getOrDefault("DB_USER", "SALE_MNG");
        int port = Integer.parseInt(System.getenv().getOrDefault("APP_PORT", "8080"));
        var props = new Properties();
        props.setProperty("user", user);
        props.setProperty("password", password);
        props.setProperty("oracle.net.CONNECT_TIMEOUT", "5000");
        props.setProperty("oracle.jdbc.ReadTimeout", "30000");
        Database database = () -> DriverManager.getConnection(url, props);

        try (var connection = database.open()) {
            LOG.info("Đã kết nối Oracle " + new SaleService(new Jdbc(connection)).health());
        } catch (SQLException e) {
            LOG.log(Level.SEVERE, "Không kết nối được Oracle. Kiểm tra service ORCLPDB, tài khoản và mật khẩu.", e);
            System.exit(1);
            return;
        }

        SaleService.initProofDir();
        LOG.info("Thư mục lưu chứng từ: " + SaleService.PROOF_DIR);

        var threads = Executors.newFixedThreadPool(6);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        server.setExecutor(threads);
        server.createContext("/", exchange -> handle(exchange, database));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            threads.shutdown();
        }));
        server.start();
        LOG.info("Mở http://127.0.0.1:" + server.getAddress().getPort());
    }

    static void handle(HttpExchange exchange, Database database) throws IOException {
        try {
            checkHost(exchange);
            String method = exchange.getRequestMethod();
            if (!method.equals("GET") && !method.equals("POST")) {
                throw new ApiException(405, "Phương thức không được hỗ trợ.");
            }
            String path = exchange.getRequestURI().getPath();
            if (method.equals("GET") && ASSETS.containsKey(path)) {
                Asset asset = ASSETS.get(path);
                try (var input = Main.class.getResourceAsStream("/web/" + asset.file())) {
                    if (input == null) throw new IOException("Missing " + asset.file());
                    reply(exchange, 200, input.readAllBytes(), asset.mime(), null);
                }
                return;
            }
            if (!path.startsWith("/api/")) throw new ApiException(404, "Không tìm thấy trang.");
            boolean write = method.equals("POST");
            JsonNode body = write ? parseBody(exchange) : null;
            Object result = transact(exchange, database, path, write, body);
            if (result instanceof SaleService.Attachment file) {
                reply(exchange, 200, file.bytes(), file.mime(), Objects.requireNonNullElse(file.filename(), "chung-tu"));
            } else {
                sendJson(exchange, 200, result);
            }
        } catch (ApiException e) {
            sendJson(exchange, e.status(), Map.of("error", e.getMessage()));
        } catch (SQLException e) {
            handleDatabaseError(exchange, e);
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "Backend request failed", e);
            sendJson(exchange, 500, Map.of("error", "Backend gặp lỗi. Xem cửa sổ Run trong IntelliJ."));
        } finally {
            exchange.close();
        }
    }


    private static Object transact(HttpExchange exchange, Database database, String path,
                                   boolean write, JsonNode body) throws SQLException {
        try (var connection = database.open()) {
            connection.setAutoCommit(false);
            var jdbc = new Jdbc(connection);
            var service = new SaleService(jdbc);
            try {
                if (!write) jdbc.update("SET TRANSACTION READ ONLY");
                Object result = route(exchange, service, path, write, body);
                if (write) connection.commit();
                else connection.rollback();
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    e.addSuppressed(rollback);
                }
                throw e;
            }
        }
    }

    private static Object route(HttpExchange exchange, SaleService service, String path,
                                boolean write, JsonNode body) throws SQLException {
        if (!write && path.equals("/api/health")) return service.health();
        if (!write && path.equals("/api/accounts")) return service.accounts();

        long id = SaleService.id(exchange.getRequestHeaders().getFirst("X-Staff-Id"));
        if (write) {
            return switch (path) {
                case "/api/receipts" -> service.receive(service.actor(id, 2, false), body);
                case "/api/sales" -> service.sell(service.actor(id, 1, false), body);
                case "/api/requests" -> service.submit(service.actor(id, 1, false), body);
                case "/api/decisions" -> service.decide(service.actor(id, 2, false), body);
                case "/api/limits" -> {
                    service.actor(id, 2, false);
                    yield service.setLimit(body);
                }
                default -> throw new ApiException(404, "Không tìm thấy chức năng.");
            };
        }

        var user = service.actor(id, 0, false);
        return switch (path) {
            case "/api/state" -> service.state(user);
            case "/api/history" -> service.history(user);
            case "/api/serials" -> service.serials(user, SaleService.id(query(exchange, "owner")),
                    SaleService.id(query(exchange, "product")));
            default -> detail(service, user, path);
        };
    }

    private static Object detail(SaleService service, SaleService.Staff user, String path) throws SQLException {
        String[] segments = path.split("/", -1);
        if (segments.length == 4 && segments[2].equals("receipts")) {
            if (!user.finance()) throw new ApiException(403, "Tài khoản không có quyền xem phiếu nhập.");
            return service.receipt(SaleService.id(segments[3]));
        }
        if (segments.length == 4 && segments[2].equals("requests")) {
            return service.request(user, SaleService.id(segments[3]));
        }
        if (segments.length == 5 && segments[2].equals("requests") && segments[4].equals("proof")) {
            return service.download(user, SaleService.id(segments[3]));
        }
        throw new ApiException(404, "Không tìm thấy chức năng.");
    }

    private static String query(HttpExchange exchange, String key) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null) {
            for (String entry : query.split("&")) {
                String[] pair = entry.split("=", 2);
                if (pair.length == 2 && pair[0].equals(key)) {
                    return URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }

    private static void checkHost(HttpExchange exchange) {
        String host = exchange.getRequestHeaders().getFirst("Host");
        int port = exchange.getLocalAddress().getPort();
        if (!("localhost:" + port).equalsIgnoreCase(host) && !("127.0.0.1:" + port).equals(host)) {
            throw new ApiException(403, "Hãy mở ứng dụng qua 127.0.0.1 hoặc localhost.");
        }
    }

    private static JsonNode parseBody(HttpExchange exchange) throws IOException {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin != null && !("http://" + exchange.getRequestHeaders().getFirst("Host")).equalsIgnoreCase(origin)) {
            throw new ApiException(403, "Nguồn gửi yêu cầu không hợp lệ.");
        }
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
            throw new ApiException(415, "Yêu cầu phải có định dạng JSON.");
        }
        byte[] bytes = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
        if (bytes.length == 0 || bytes.length > MAX_BODY) {
            throw new ApiException(413, "Yêu cầu trống hoặc vượt quá 2 MB.");
        }
        try {
            JsonNode body = JSON.readTree(bytes);
            if (body != null && body.isObject()) return body;
        } catch (JsonProcessingException e) {
            throw new ApiException("Dữ liệu JSON không hợp lệ.");
        }
        throw new ApiException("Dữ liệu JSON phải là một đối tượng.");
    }

    private static void handleDatabaseError(HttpExchange exchange, SQLException e) throws IOException {
        int code = e.getErrorCode();
        if (code == 1) {
            sendJson(exchange, 409, Map.of("error", "Dữ liệu đã tồn tại. Hãy kiểm tra serial hoặc mã giao dịch."));
        } else if (code == 20001) {
            sendJson(exchange, 409, Map.of("error", "Nhân viên đang bị khóa bán."));
        } else {
            LOG.log(Level.SEVERE, "Oracle operation failed", e);
            String label = "ORA-%05d".formatted(code);
            String message = switch (code) {
                case 942, 904, 4063, 6575 -> "Kiểm tra schema SALE_MNG và các script trong thư mục sql.";
                default -> "Oracle không hoàn tất thao tác. Xem cửa sổ Run trong IntelliJ.";
            };
            sendJson(exchange, 503, Map.of("error", label + " · " + message));
        }
    }

    private static void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
        reply(exchange, status, JSON.writeValueAsBytes(body), "application/json; charset=utf-8", null);
    }

    private static void reply(HttpExchange exchange, int status, byte[] data, String mime,
                              String filename) throws IOException {
        var headers = exchange.getResponseHeaders();
        headers.set("Content-Type", mime);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Cache-Control", "no-store");
        headers.set("Content-Security-Policy",
                "default-src 'self'; style-src 'self' 'unsafe-inline'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        if (filename != null) {
            String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
            headers.set("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        }
        exchange.sendResponseHeaders(status, data.length);
        exchange.getResponseBody().write(data);
    }
}
