package vn.demo.salemng;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.*;
import java.util.regex.Pattern;

import static vn.demo.salemng.Queries.*;

final class SaleService {
    private static final long MAX_ID = 999_999_999_999L;
    private static final long MAX_MONEY = 999_999_999_999_999_999L;
    private static final int MAX_FILE = 1_048_576;
    private static final Pattern SERIAL = Pattern.compile("[A-Za-z0-9-]{1,60}");

    private final Jdbc db;

    SaleService(Jdbc db) {
        this.db = db;
    }

    record Staff(Map<String, Object> row) {
        long id() { return number(row, "staff_id"); }
        boolean finance() { return number(row, "role_id") == 2; }
        Object[] scope() { return new Object[]{finance() ? 1 : 0, id()}; }
    }

    private record Line(long product, long quantity, long price, List<String> serials) {}
    private record ClearLine(long debtId, long amount) {}
    private record Proof(String filename, String mime, byte[] bytes) {}
    record Attachment(String filename, String mime, byte[] bytes) {}

    static long id(String value) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed >= 1 && parsed <= MAX_ID) return parsed;
        } catch (NumberFormatException ignored) {
            // Return the same validation message for malformed and out-of-range IDs.
        }
        throw new ApiException("Mã đối tượng không hợp lệ.");
    }

    private static long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private static long integer(JsonNode value, String label, long min, long max) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < min || value.longValue() > max) {
            throw new ApiException(label + " phải là số nguyên từ " + min + " đến " + max + ".");
        }
        return value.longValue();
    }

    private static long id(JsonNode value, String label) {
        return integer(value, label, 1, MAX_ID);
    }

    private static String field(JsonNode data, String key, String label, int max, boolean required) {
        JsonNode value = data.get(key);
        if (value != null && !value.isTextual()) throw new ApiException(label + " phải là văn bản.");
        String text = value == null ? "" : value.textValue().strip();
        if (text.length() > max) throw new ApiException(label + " tối đa " + max + " ký tự.");
        if (required && text.isEmpty()) throw new ApiException("Vui lòng nhập " + label.toLowerCase(Locale.ROOT) + ".");
        return text;
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
    }

    Staff actor(long id, int role, boolean lock) throws SQLException {
        var row = db.one(STAFF + (lock ? " FOR UPDATE" : ""), id);
        if (row == null || (role != 0 && number(row, "role_id") != role)) {
            throw new ApiException(403, "Tài khoản không có quyền thực hiện thao tác này.");
        }
        return new Staff(row);
    }

    Object health() throws SQLException {
        return db.one("""
            SELECT SYS_CONTEXT('USERENV','CON_NAME') pdb,
                   SYS_CONTEXT('USERENV','SESSION_USER') username FROM dual
            """);
    }

    Object accounts() throws SQLException {
        return db.rows(ACCOUNTS);
    }

    Object state(Staff user) throws SQLException {
        var result = new LinkedHashMap<String, Object>();
        var scope = user.scope();
        result.put("user", user.row());
        result.put("staff", db.rows(BALANCES, scope));
        result.put("products", db.rows(PRODUCTS));
        result.put("stock", db.rows(STOCK, scope));
        result.put("sales", db.rows(SALES, scope));
        result.put("sales_total", db.one(SALES_TOTAL, scope).get("total"));
        result.put("debts", db.rows(DEBTS, scope));
        result.put("snapshots", db.rows(SNAPSHOTS, scope));
        result.put("requests", db.rows(REQUESTS, scope));
        result.put("pending_count", db.one(PENDING_COUNT, scope).get("total"));
        if (user.finance()) {
            result.put("receipts", db.rows(RECEIPTS));
            result.put("jobs", db.rows(JOBS));
        }
        return result;
    }

    Object history(Staff user) throws SQLException {
        return Map.of("locks", db.rows(LOCK_HISTORY, user.scope()),
                "stock", db.rows(STOCK_HISTORY, user.scope()));
    }

    Object serials(Staff user, long owner, long product) throws SQLException {
        if (!user.finance() && user.id() != owner) {
            throw new ApiException(403, "Bạn chỉ có quyền xem serial trong kho của mình.");
        }
        return db.rows(SERIALS, owner, product);
    }

    Object receipt(long key) throws SQLException {
        var row = db.one(RECEIPT, key);
        if (row == null) throw new ApiException(404, "Không tìm thấy phiếu nhập.");
        var lines = db.rows(RECEIPT_LINES, key);
        var ranges = new HashMap<Long, List<Map<String, Object>>>();
        for (var serial : db.rows(RECEIPT_SERIALS, key)) {
            ranges.computeIfAbsent(number(serial, "detail_id"), k -> new ArrayList<>()).add(serial);
        }
        for (var line : lines) {
            line.put("serials", ranges.getOrDefault(number(line, "detail_id"), List.of()));
        }
        row.put("lines", lines);
        return row;
    }

    private Line line(JsonNode data, long minPrice) throws SQLException {
        if (!data.isObject()) throw new ApiException("Dòng hàng không hợp lệ.");
        long product = id(data.get("product_id"), "Mặt hàng");
        long qty = integer(data.get("quantity"), "Số lượng", 1, 10_000);
        long price = integer(data.get("unit_price"), "Đơn giá", minPrice, 1_000_000_000);
        JsonNode values = data.path("serials");
        if ((!values.isMissingNode() && !values.isArray()) || values.size() > 10_000) {
            throw new ApiException("Danh sách serial không hợp lệ.");
        }
        var serials = new LinkedHashSet<String>();
        for (var entry : values) {
            if (!entry.isTextual() || !SERIAL.matcher(entry.textValue()).matches()) {
                throw new ApiException("Serial chỉ gồm chữ, số và dấu gạch ngang, tối đa 60 ký tự.");
            }
            if (!serials.add(entry.textValue())) throw new ApiException("Serial bị trùng.");
        }
        var item = db.one(PRODUCT, product);
        if (item == null) throw new ApiException("Mặt hàng không còn hoạt động.");
        long required = "SIM".equals(item.get("product_type")) ? qty : 0;
        if (serials.size() != required) throw new ApiException("Serial phải khớp số lượng SIM. Hàng khác không dùng serial.");
        return new Line(product, qty, price, List.copyOf(serials));
    }

    Object receive(Staff user, JsonNode body) throws SQLException {
        long owner = id(body.get("owner_id"), "Kho nhập");
        String note = field(body, "note", "Ghi chú", 500, false);
        JsonNode entries = body.path("lines");
        if (!entries.isArray() || entries.isEmpty() || entries.size() > 100) {
            throw new ApiException("Phiếu nhập cần từ 1 đến 100 dòng hàng.");
        }
        actor(owner, 1, true);
        var lines = new ArrayList<Line>();
        var serials = new HashSet<String>();
        for (var entry : entries) {
            Line line = line(entry, 0);
            for (String serial : line.serials()) {
                if (!serials.add(serial) || serials.size() > 10_000) {
                    throw new ApiException("Serial trùng giữa các dòng hoặc vượt 10.000 serial trên phiếu.");
                }
            }
            lines.add(line);
        }
        String code = code("NK");
        long receipt = db.insertId(INSERT_RECEIPT, "STOCK_TRANS_ID", code, owner, user.id(), new Jdbc.NationalText(note));
        for (var line : lines) {
            long detail = db.insertId(INSERT_RECEIPT_LINE, "STOCK_TRANS_DETAIL_ID",
                    receipt, line.product(), line.quantity(), line.price());
            db.batch(INSERT_SIM, line.serials().stream().map(s -> new Object[]{line.product(), owner, s, detail}).toList());
            db.batch(INSERT_RECEIPT_SERIAL, line.serials().stream().map(s -> new Object[]{detail, s, s}).toList());
            db.update(ADD_STOCK, owner, line.product(), line.quantity());
        }
        return Map.of("code", code);
    }

    Object sell(Staff user, JsonNode body) throws SQLException {
        long owner = user.id();
        if (number(actor(owner, 1, true).row(), "can_sell") != 1) {
            throw new ApiException(409, "Nhân viên đang bị khóa bán.");
        }
        Line line = line(body, 1);
        String customer = field(body, "customer", "Tên khách hàng", 150, false);
        String phone = field(body, "phone", "Số điện thoại", 20, false);
        if (db.update(SUBTRACT_STOCK, line.quantity(), owner, line.product(), line.quantity()) != 1) {
            throw new ApiException(409, "Số lượng tồn không đủ.");
        }
        String code = code("BH");
        long sale = db.insertId(INSERT_SALE, "SALE_TRANS_ID", code, owner,
                new Jdbc.NationalText(customer.isEmpty() ? "Khách lẻ" : customer), phone, line.quantity() * line.price());
        long detail = db.insertId(INSERT_SALE_LINE, "SALE_TRANS_DETAIL_ID",
                sale, line.product(), line.quantity(), line.price());
        for (String serial : line.serials().stream().sorted().toList()) {
            if (db.update(SELL_SIM, serial, owner, line.product()) != 1) {
                throw new ApiException(409, "Serial " + serial + " không còn khả dụng trong kho này.");
            }
        }
        db.batch(INSERT_SALE_SERIAL, line.serials().stream().map(s -> new Object[]{detail, line.product(), s, s}).toList());
        return Map.of("code", code);
    }

    private static boolean startsWith(byte[] bytes, byte[] signature) {
        return bytes.length >= signature.length
                && Arrays.equals(bytes, 0, signature.length, signature, 0, signature.length);
    }

    private static Proof parseProof(JsonNode body) {
        String filename = field(body, "file_name", "Tên chứng từ", 255, true);
        JsonNode raw = body.path("file_data");
        if (!raw.isTextual() || raw.textValue().length() > 1_398_104) {
            throw new ApiException("Chứng từ vượt giới hạn 1 MB hoặc không hợp lệ.");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(raw.textValue());
        } catch (IllegalArgumentException e) {
            throw new ApiException("Dữ liệu chứng từ không hợp lệ.");
        }
        if (bytes.length == 0 || bytes.length > MAX_FILE) {
            throw new ApiException("Dung lượng chứng từ phải từ 1 byte đến 1 MB.");
        }
        if (startsWith(bytes, "%PDF-".getBytes(StandardCharsets.US_ASCII))) return new Proof(filename, "application/pdf", bytes);
        if (startsWith(bytes, new byte[]{(byte)0x89, 'P', 'N', 'G', 13, 10, 26, 10})) return new Proof(filename, "image/png", bytes);
        if (startsWith(bytes, new byte[]{(byte)0xff, (byte)0xd8, (byte)0xff})) return new Proof(filename, "image/jpeg", bytes);
        throw new ApiException("Chỉ nhận chứng từ PDF, PNG hoặc JPEG.");
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private long lockClearableDebt(long owner, long id) throws SQLException {
        var row = db.one(LOCK_DEBT, id, owner);
        if (row == null || number(row, "status") != 0 || number(row, "sale_status") != 1
                || number(row, "cleared_amount") != 0
                || number(row, "remain_amount") != number(row, "debit_amount")
                || number(row, "remain_amount") != number(row, "sale_amount")) {
            throw new ApiException(409, "Có khoản nợ không đủ điều kiện thanh toán toàn phần.");
        }
        if (db.one(RESERVED_DEBT, id) != null) {
            throw new ApiException(409, "Khoản nợ đã có trong hồ sơ đang xử lý.");
        }
        return number(row, "remain_amount");
    }

    Object submit(Staff user, JsonNode body) throws SQLException {
        JsonNode selected = body.path("debt_ids");
        if (!selected.isArray() || selected.isEmpty() || selected.size() > 200) {
            throw new ApiException("Chọn từ 1 đến 200 khoản nợ.");
        }
        var ids = new TreeSet<Long>();
        for (var entry : selected) {
            if (!ids.add(id(entry, "Khoản nợ"))) throw new ApiException("Khoản nợ bị chọn trùng.");
        }
        String bank = field(body, "bank_reference", "Mã chuyển khoản", 100, true);
        Proof proof = parseProof(body);
        long owner = user.id();
        actor(owner, 1, true);
        if (db.one(USED_BANK_REFERENCE, owner, bank) != null) {
            throw new ApiException(409, "Mã chuyển khoản đã được dùng cho một yêu cầu của bạn.");
        }
        var debts = new ArrayList<ClearLine>();
        BigDecimal total = BigDecimal.ZERO;
        for (long key : ids) {
            long amount = lockClearableDebt(owner, key);
            debts.add(new ClearLine(key, amount));
            total = total.add(BigDecimal.valueOf(amount));
        }
        if (total.compareTo(BigDecimal.valueOf(MAX_MONEY)) > 0) {
            throw new ApiException("Tổng tiền vượt giới hạn lưu trữ.");
        }
        String code = code("TT");
        long request = db.insertId(INSERT_REQUEST, "DEBIT_CLEAR_REQUEST_ID",
                code, owner, owner, total, new Jdbc.NationalText(proof.filename()), hash(proof.bytes()), bank);
        db.batch(INSERT_REQUEST_DEBT, debts.stream().map(d -> new Object[]{request, d.debtId(), d.amount()}).toList());
        db.update(INSERT_PROOF, request, proof.mime(), proof.bytes());
        return Map.of("code", code);
    }

    private Map<String, Object> requestRow(Staff user, long id) throws SQLException {
        var row = db.one(REQUEST, id, user.finance() ? 1 : 0, user.id());
        if (row == null) throw new ApiException(404, "Không tìm thấy hồ sơ thanh toán.");
        return row;
    }

    Object request(Staff user, long id) throws SQLException {
        var row = requestRow(user, id);
        row.put("debts", db.rows(REQUEST_LINES, id));
        return row;
    }

    Attachment download(Staff user, long id) throws SQLException {
        var row = requestRow(user, id);
        var item = db.one(PROOF, id);
        if (item == null) throw new ApiException(404, "Hồ sơ hiện chỉ có tên chứng từ.");
        return new Attachment((String) row.get("proof_file_name"), (String) item.get("mime_type"),
                (byte[]) item.get("content_blob"));
    }

    Object decide(Staff user, JsonNode body) throws SQLException {
        long key = id(body.get("request_id"), "Hồ sơ");
        var request = db.one(LOCK_REQUEST, key);
        if (request == null || number(request, "status") != 1) {
            throw new ApiException(409, "Hồ sơ không còn ở trạng thái chờ duyệt.");
        }
        switch (body.path("decision").asText()) {
            case "approve" -> {
                long total = number(request, "transfer_amount");
                long amount = integer(body.get("received_amount"), "Tiền thực nhận", total, MAX_MONEY);
                var counts = db.one(REQUEST_TOTAL, key);
                if (number(counts, "detail_count") == 0
                        || ((BigDecimal) counts.get("total")).compareTo(BigDecimal.valueOf(total)) != 0) {
                    throw new ApiException(409, "Chi tiết công nợ không khớp tổng tiền của hồ sơ.");
                }
                db.update(APPROVE, amount, user.id(), key);
            }
            case "reject" -> {
                String reason = field(body, "reason", "Lý do từ chối", 500, true);
                db.update(REJECT, new Jdbc.NationalText(reason), user.id(), key);
            }
            default -> throw new ApiException("Quyết định không hợp lệ.");
        }
        return Map.of("ok", true);
    }

    Object setLimit(JsonNode body) throws SQLException {
        long owner = id(body.get("owner_id"), "Nhân viên");
        long amount = integer(body.get("limit_amount"), "Hạn mức", 0, 1_000_000_000_000_000L);
        actor(owner, 1, true);
        db.update(SET_LIMIT, owner, amount);
        return Map.of("ok", true);
    }
}
