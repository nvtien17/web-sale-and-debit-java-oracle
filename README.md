# Quản lý bán hàng và công nợ · chạy trên máy cá nhân

Giao diện HTML/CSS/JavaScript giữ bố cục tổng quan của bản Sites. Backend Java JDBC phục vụ giao diện và API tại cùng địa chỉ. Phiếu nhập, giao dịch bán, công nợ và chứng từ được lưu vào Oracle. Oracle Scheduler chạy tác vụ công nợ độc lập với trình duyệt và backend.

| Thiết lập mặc định | Giá trị |
|---|---|
| Ứng dụng | http://127.0.0.1:8080 |
| Oracle JDBC URL | jdbc:oracle:thin:@//localhost:1521/ORCLPDB |
| Schema | SALE_MNG |
| Biến môi trường | DB_PASSWORD (bắt buộc), DB_URL, DB_USER, APP_PORT (tùy chọn) |
| JDK | 17 hoặc 21 |
| IDE | IntelliJ IDEA, mở dưới dạng dự án Maven |

Ứng dụng chỉ nghe trên địa chỉ loopback 127.0.0.1. Trình chọn vai trò dùng danh sách nhân viên thực trong Oracle để chạy demo. Nó cho phép người dùng máy đó chuyển vai trò. Nếu triển khai nhiều người dùng, cần thay cơ chế chọn vai trò bằng đăng nhập và phiên xác thực trước khi mở truy cập từ mạng.

## 1. Chuẩn bị Oracle

**Nếu bạn đã cài SQL cho bản web trước**, dùng lại schema và các job hiện có. Bạn có thể chuyển thẳng đến bước cấu hình IntelliJ IDEA.

**Nếu SALE_MNG đang có dữ liệu từ Script-36.sql và chưa cài SQL cho bản web**, chạy **02_web_patch.sql**. Script thêm bảng BLOB để lưu nội dung chứng từ, thêm cột PROCESSED_AT nếu thiếu và thay procedure xử lý hồ sơ đã duyệt. Nó không xóa bản ghi hiện có. Sau đó chạy **03_scheduler.sql** để tạo các job còn thiếu. Script giữ cấu hình các job đã tồn tại. Nếu đã có job bị tắt, kiểm tra nguyên nhân rồi bật job tương ứng bằng DBMS_SCHEDULER.ENABLE.

**Nếu SALE_MNG đã được cấp quyền nhưng còn trống**, chạy theo thứ tự 01_base_schema.sql → 02_web_patch.sql → 03_scheduler.sql → 04_demo_catalog.sql. Script 04 tạo TC01, NV01, NV02 và danh mục mẫu để bạn có thể lập phiếu nhập đầu tiên từ giao diện. Không chạy script 01 hoặc 04 trên schema đã có dữ liệu.

Nếu chưa có schema, tạo tài khoản SALE_MNG trong **ORCLPDB** bằng phiên quản trị Oracle. Schema cần CREATE SESSION, CREATE TABLE, CREATE PROCEDURE, CREATE TRIGGER, CREATE JOB và quota tablespace. Mật khẩu tự đặt trên máy của bạn.

**Chạy script bằng SQL*Plus hoặc SQLcl.** Mở cửa sổ terminal ở thư mục vừa giải nén, kết nối bằng lệnh sau và nhập mật khẩu khi được hỏi.

```powershell
sqlplus SALE_MNG@//localhost:1521/ORCLPDB
```

Ví dụ với schema đã có dữ liệu:

```sql
@sql/02_web_patch.sql
@sql/03_scheduler.sql
```

Các dấu / cuối khối PL/SQL dành cho trình chạy script. Nếu dùng DBeaver để chạy từng lệnh, bỏ dòng WHENEVER SQLERROR, dòng SET SQLBLANKLINES, dòng SHOW ERRORS và dấu / khi thực thi một khối DECLARE/BEGIN hoặc CREATE PROCEDURE. Xem USER_ERRORS để kiểm tra lỗi biên dịch.

## 2. Mở và chạy trong IntelliJ IDEA

1. Giải nén ZIP. Trong IntelliJ IDEA chọn **File → Open**, chọn thư mục chứa `pom.xml` và mở dưới dạng dự án Maven. Chờ IDE tải thư viện `ojdbc11` và Jackson. Nếu Maven chưa nhận dự án, mở tab **Maven** và chọn **Reload All Maven Projects**.
2. Vào **File → Project Structure → Project**. Chọn **SDK 17** hoặc **21**. Nếu chưa có JDK, chọn **Download JDK**. Kiểm tra **Modules → Dependencies → Module SDK** dùng **Project SDK**.
3. Vào **Run → Edit Configurations → + → Application**. Điền các trường sau:

   | Trường | Giá trị |
   |---|---|
   | Name | Oracle Sale Web |
   | Main class | `vn.demo.salemng.Main` |
   | Use classpath of module | `oracle-sale-web` |
   | JRE | Project SDK (JDK 17 hoặc 21) |
   | Environment variables | Thêm biến `DB_PASSWORD` với giá trị là mật khẩu Oracle của `SALE_MNG` |

   Nếu không thấy **Environment variables**, tìm trường này trong **Modify options**. Dùng hộp thoại chỉnh biến theo từng dòng để nhập mật khẩu có ký tự đặc biệt. Để tùy chọn **Store as project file** tắt để giữ cấu hình có mật khẩu ở cấu hình local của IDE.

4. Chọn **Apply → Run**. Khi cửa sổ Run hiện thông tin đã kết nối kèm `pdb=ORCLPDB` và địa chỉ web, mở [http://127.0.0.1:8080](http://127.0.0.1:8080). Endpoint [http://127.0.0.1:8080/api/health](http://127.0.0.1:8080/api/health) trả về tên PDB và user Oracle mà backend thực sự đang dùng.
5. Dừng backend bằng nút **Stop** trong IntelliJ. Các job Oracle vẫn chạy nếu đã được bật trong Oracle Scheduler.

Chỉ thêm các biến sau khi cần đổi thông số mặc định:

| Biến | Ví dụ |
|---|---|
| `DB_URL` | `jdbc:oracle:thin:@//localhost:1521/ORCLPDB` |
| `DB_USER` | `SALE_MNG` |
| `APP_PORT` | `8081` nếu cổng 8080 đang được dùng |

Giao diện được Java phục vụ từ classpath. Mở qua địa chỉ web in trong cửa sổ Run.

## 3. Chạy thử nghiệp vụ

1. Chọn **Tài chính** → **Nhập kho** → chọn kho NV01 hoặc NV02. Thêm một hay nhiều dòng rồi lưu. Nếu nhập SIM, nhập đủ serial, mỗi serial một dòng. Số 0 đầu được giữ nguyên.
2. Chọn **Nhân viên** đúng kho → **Bán hàng**. Chọn hàng, số lượng, giá và serial nếu có. Sau khi lưu, tồn kho giảm ngay. Khoản nợ xuất hiện sau khi JOB_SYNC_DEBIT chạy. Bấm **Làm mới** để xem kết quả.
3. Mở **Yêu cầu thanh toán**, chọn các khoản đã nộp đủ, nhập mã chuyển khoản, tải lên PDF/PNG/JPEG tối đa 1 MB và gửi. Tệp lưu trong thư mục trên máy (mặc định `%USERPROFILE%\oracle-sale-proofs`, đổi bằng biến môi trường `PROOF_DIR`); DB chỉ lưu tên file ở `DEBIT_CLEAR_REQUEST.PROOF_FILE_NAME`. Bảng WEB_CLEAR_PROOF đã bị bỏ (chạy lại `sql/02_web_patch.sql` để xóa). Hồ sơ cũ không có file trong thư mục sẽ chỉ hiện tên chứng từ.
4. Chuyển sang **Tài chính** → **Duyệt thanh toán** → mở hồ sơ. Kiểm tra chứng từ và nhập tiền thực nhận để duyệt, hoặc điền lý do nếu từ chối.
5. JOB_PROCESS_DEBIT_CLEAR xử lý giảm nợ sau khi duyệt. Mở lại màn hình hoặc bấm **Làm mới** sau lượt chạy tiếp theo. Job chốt nợ lúc 01:45 và xét khóa bán lúc 02:00. Quyền bán được mở sau clear nếu nợ còn lại không vượt hạn mức có hiệu lực.

## 4. Kiểm tra khi có lỗi

- **Không kết nối được Oracle hoặc ORA-12514 hoặc ORA-17002:** chạy `lsnrctl status`, kiểm tra service ORCLPDB đã đăng ký và PDB đang mở. Dùng service name ORCLPDB trong cấu hình ứng dụng.
- **UnsupportedClassVersionError:** cấu hình JRE của mục Application đang dùng JDK cũ. Chọn JDK 17 hoặc 21 trong cả Project SDK và Run Configuration. Với dự án này, class file 61 là Java 17 và Java 11 tối đa đọc class file 55.
- **ORA-01017:** kiểm tra mật khẩu SALE_MNG và service của PDB.
- **ORA-00942 hoặc ORA-00904:** kiểm tra PDB/schema và các bước SQL ở mục 1.
- **Đã duyệt nhưng chưa giảm nợ:** xem tab **Lịch sử & tác vụ** và kiểm tra trạng thái, lần chạy, số lỗi. Truy vấn chi tiết trong Oracle:

```sql
SELECT job_name, status, error#, additional_info, log_date
FROM user_scheduler_job_run_details
WHERE job_name IN ('JOB_SYNC_DEBIT', 'JOB_PROCESS_DEBIT_CLEAR',
                   'JOB_CLOSE_DEBIT_DAILY', 'JOB_LOCK_STAFF_BY_DEBT')
ORDER BY log_date DESC FETCH FIRST 20 ROWS ONLY;
```

Nếu job clear báo -20061 hoặc -20062, dùng mã hồ sơ trong thông báo để kiểm tra số tiền hoặc các dòng nợ đã được xử lý từ dữ liệu test cũ. Job rollback khi hồ sơ đã duyệt chứa chi tiết không hợp lệ.

## Cấu trúc mã nguồn

| Đường dẫn | Nội dung |
|---|---|
| `pom.xml` | Dự án Maven, JDK 17, Oracle JDBC và Jackson |
| `src/main/resources/web/` | Giao diện và các lệnh gọi HTTP API |
| `src/main/java/vn/demo/salemng/Main.java` | Cấu hình Oracle, khởi chạy HTTP và điều phối API |
| `src/main/java/vn/demo/salemng/Jdbc.java` | Bind tham số, đọc kết quả JDBC và khóa sinh tự động |
| `src/main/java/vn/demo/salemng/SaleService.java` | Kiểm tra vai trò, xử lý nhập kho, bán hàng và công nợ |
| `src/main/java/vn/demo/salemng/Queries.java` | SQL dùng với schema SALE_MNG |
| `sql/` | Schema mới, bản vá, job và danh mục mẫu |

[Hướng dẫn cấu hình JDK trong IntelliJ IDEA](https://support.jetbrains.com/hc/en-us/articles/40252201177618-Which-JDK-is-IntelliJ-IDEA-using-for-your-project) · [Hướng dẫn đặt biến môi trường cho Run Configuration](https://www.jetbrains.com/help/idea/program-arguments-and-environment-variables.html)
