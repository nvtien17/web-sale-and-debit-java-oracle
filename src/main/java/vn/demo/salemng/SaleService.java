package vn.demo.salemng;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static vn.demo.salemng.Queries.*;

final class SaleService {
    private static final long MAX_ID = 999_999_999_999L;
    private static final long MAX_MONEY = 999_999_999_999_999_999L;
    private static final int MAX_FILE = 1_048_576;
    private static final Pattern SERIAL = Pattern.compile("[A-Za-z0-9-]{1,60}");

    private static final Pattern SERIAL_TAIL = Pattern.compile("^(.*?)(\\d+)$");
    private static final Pattern SAFE_FILE = Pattern.compile("[A-Za-z0-9._-]{1,255}");

    /** Thư mục lưu chứng từ trên máy. Đổi bằng biến môi trường PROOF_DIR. */
    static final Path PROOF_DIR = Path.of(Optional.ofNullable(System.getenv("PROOF_DIR"))
            .filter(s -> !s.isBlank())
            .orElseGet(() -> Path.of(System.getProperty("user.home"), "oracle-sale-proofs").toString()))
            .toAbsolutePath().normalize();

    static void initProofDir() throws IOException {
        Files.createDirectories(PROOF_DIR);
    }

    private final Jdbc db;

    SaleService(Jdbc db) {
        this.db = db;
    }

    private record Span(String from, String to, long quantity) {}

    /** Gom các serial liên tiếp (cùng tiền tố, cùng độ dài phần số, số tăng dần 1) thành dải. */
    private static List<Span> spans(Collection<String> serials) {
        record Item(String serial, String prefix, String digits) {
            BigInteger number() { return digits == null ? BigInteger.ZERO : new BigInteger(digits); }
            int length() { return digits == null ? 0 : digits.length(); }
        }
        var items = new ArrayList<Item>();
        for (String s : serials) {
            Matcher m = SERIAL_TAIL.matcher(s);
            items.add(m.matches() ? new Item(s, m.group(1), m.group(2)) : new Item(s, s, null));
        }
        items.sort(Comparator.comparing((Item i) -> i.prefix())
                .thenComparingInt(Item::length).thenComparing(Item::number));
        var result = new ArrayList<Span>();
        Item start = null, prev = null;
        long count = 0;
        for (Item it : items) {
            boolean next = prev != null && it.digits() != null && prev.digits() != null
                    && it.prefix().equals(prev.prefix()) && it.length() == prev.length()
                    && it.number().equals(prev.number().add(BigInteger.ONE));
            if (next) {
                prev = it;
                count++;
            } else {
                if (start != null) result.add(new Span(start.serial(), prev.serial(), count));
                start = prev = it;
                count = 1;
            }
        }
        if (start != null) result.add(new Span(start.serial(), prev.serial(), count));
        return result;
    }

    record Staff(Map<String, Object> row) {
        long id() { return number(row, "staff_id"); }
        boolean finance() { return number(row, "role_id") == 2; }
        Object[] scope() { return new Object[]{finance() ? 1 : 0, id()}; }
    }

    private record Line(long product, long quantity, long price, List<String> serials) {}
    private record ClearLine(long debtId, long amount) {}
    private record Proof(String filename, String ext, byte[] bytes) {}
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

    private static final java.util.concurrent.atomic.AtomicLong LAST_MILLIS = new java.util.concurrent.atomic.AtomicLong();

    /** Mã giao dịch: PREFIX_id1_id2_..._millisecond. Millisecond luôn tăng để không trùng mã. */
    private static String code(String prefix, long... ids) {
        long millis = LAST_MILLIS.updateAndGet(last -> Math.max(System.currentTimeMillis(), last + 1));
        var text = new StringBuilder(prefix);
        for (long id : ids) text.append('_').append(id);
        return text.append('_').append(millis).toString();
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

    private Line line(JsonNode data, long minPrice, Long owner) throws SQLException {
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
        boolean sim = "SIM".equals(item.get("product_type"));
        if (owner == null) {
            // Nhập kho: SIM bắt buộc serial; mặt hàng khác serial là tùy chọn nhưng nếu nhập thì phải đủ số lượng.
            if (serials.size() != qty && (sim || !serials.isEmpty())) {
                throw new ApiException("Số serial phải khớp số lượng" + (sim ? " SIM." : " hoặc để trống."));
            }
        } else {
            // Bán hàng: bắt buộc chọn serial nếu là SIM hoặc kho đang quản lý serial cho mặt hàng này.
            boolean tracked = sim || db.one(HAS_SERIAL, owner, product) != null;
            if (serials.size() != (tracked ? qty : 0)) {
                throw new ApiException(tracked ? "Serial phải khớp số lượng bán." : "Mặt hàng này không dùng serial.");
            }
        }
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
            Line line = line(entry, 0, null);
            for (String serial : line.serials()) {
                if (!serials.add(serial) || serials.size() > 10_000) {
                    throw new ApiException("Serial trùng giữa các dòng hoặc vượt 10.000 serial trên phiếu.");
                }
            }
            lines.add(line);
        }
        String code = code("NK", owner, user.id());
        long receipt = db.insertId(INSERT_RECEIPT, "STOCK_TRANS_ID", code, owner, user.id(), new Jdbc.NationalText(note));
        for (var line : lines) {
            long detail = db.insertId(INSERT_RECEIPT_LINE, "STOCK_TRANS_DETAIL_ID",
                    receipt, line.product(), line.quantity(), line.price());
            db.batch(INSERT_SIM, line.serials().stream().map(s -> new Object[]{line.product(), owner, s, detail}).toList());
            db.batch(INSERT_RECEIPT_SERIAL, spans(line.serials()).stream()
                    .map(s -> new Object[]{detail, s.from(), s.to(), s.quantity()}).toList());
            db.update(ADD_STOCK, owner, line.product(), line.quantity());
        }
        return Map.of("code", code);
    }

    Object sell(Staff user, JsonNode body) throws SQLException {
        long owner = user.id();
        if (number(actor(owner, 1, true).row(), "can_sell") != 1) {
            throw new ApiException(409, "Nhân viên đang bị khóa bán.");
        }
        Line line = line(body, 1, owner);
        String customer = field(body, "customer", "Tên khách hàng", 150, false);
        String phone = field(body, "phone", "Số điện thoại", 20, false);
        String address = field(body, "address", "Địa chỉ khách hàng", 300, false);
        if (db.update(SUBTRACT_STOCK, line.quantity(), owner, line.product(), line.quantity()) != 1) {
            throw new ApiException(409, "Số lượng tồn không đủ.");
        }
        String code = code("BH", owner);
        long sale = db.insertId(INSERT_SALE, "SALE_TRANS_ID", code, owner,
                new Jdbc.NationalText(customer.isEmpty() ? "Khách lẻ" : customer), phone,
                address.isEmpty() ? null : new Jdbc.NationalText(address), line.quantity() * line.price());
        long detail = db.insertId(INSERT_SALE_LINE, "SALE_TRANS_DETAIL_ID",
                sale, line.product(), line.quantity(), line.price());
        for (String serial : line.serials().stream().sorted().toList()) {
            if (db.update(SELL_SIM, serial, owner, line.product()) != 1) {
                throw new ApiException(409, "Serial " + serial + " không còn khả dụng trong kho này.");
            }
        }
        db.batch(INSERT_SALE_SERIAL, spans(line.serials()).stream()
                .map(s -> new Object[]{detail, line.product(), s.from(), s.to(), s.quantity()}).toList());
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
        if (startsWith(bytes, "%PDF-".getBytes(StandardCharsets.US_ASCII))) return new Proof(filename, "pdf", bytes);
        if (startsWith(bytes, new byte[]{(byte)0x89, 'P', 'N', 'G', 13, 10, 26, 10})) return new Proof(filename, "png", bytes);
        if (startsWith(bytes, new byte[]{(byte)0xff, (byte)0xd8, (byte)0xff})) return new Proof(filename, "jpg", bytes);
        throw new ApiException("Chỉ nhận chứng từ PDF, PNG hoặc JPEG.");
    }

    private static String mimeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".png")) return "image/png";
        return "image/jpeg";
    }

    /** Tên file lưu trên đĩa: mã yêu cầu + tên gốc đã làm sạch + đuôi theo nội dung thực. */
    private static String storedName(String code, Proof proof) {
        String base = proof.filename().replaceAll("^.*[\\\\/]", "");
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[^A-Za-z0-9_-]", "_");
        if (base.length() > 80) base = base.substring(0, 80);
        if (base.isEmpty()) base = "chungtu";
        return code + "_" + base + "." + proof.ext();
    }

    private static Path proofPath(String name) {
        if (name == null || !SAFE_FILE.matcher(name).matches()) return null;
        Path path = PROOF_DIR.resolve(name).normalize();
        return path.startsWith(PROOF_DIR) ? path : null;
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
        String code = code("TT", owner);
        String stored = storedName(code, proof);
        long request = db.insertId(INSERT_REQUEST, "DEBIT_CLEAR_REQUEST_ID",
                code, owner, owner, total, new Jdbc.NationalText(stored), hash(proof.bytes()), bank);
        db.batch(INSERT_REQUEST_DEBT, debts.stream().map(d -> new Object[]{request, d.debtId(), d.amount()}).toList());
        // Ghi file cuối cùng: nếu lỗi ghi đĩa thì giao dịch DB được rollback.
        try {
            Files.createDirectories(PROOF_DIR);
            Files.write(proofPath(stored), proof.bytes(), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new UncheckedIOException("Không ghi được chứng từ vào " + PROOF_DIR, e);
        }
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
        Path file = proofPath((String) row.get("proof_file_name"));
        row.put("has_file", file != null && Files.isRegularFile(file) ? 1 : 0);
        return row;
    }

    Attachment download(Staff user, long id) throws SQLException {
        var row = requestRow(user, id);
        String name = (String) row.get("proof_file_name");
        Path file = proofPath(name);
        if (file == null || !Files.isRegularFile(file)) {
            throw new ApiException(404, "Không tìm thấy tệp chứng từ trong thư mục " + PROOF_DIR + ".");
        }
        try {
            return new Attachment(name, mimeOf(name), Files.readAllBytes(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
