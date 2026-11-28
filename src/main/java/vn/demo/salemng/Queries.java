package vn.demo.salemng;

/** SQL statements against the existing SALE_MNG schema. */
final class Queries {
    private Queries() {}

    static final String STAFF = """
        SELECT staff_id, staff_code, full_name, role_id, can_sell
        FROM staff WHERE staff_id=? AND active_flag=1
        """;

    static final String ACCOUNTS = """
        SELECT staff_id, staff_code, full_name, role_id FROM staff
        WHERE active_flag=1 ORDER BY role_id DESC, staff_code
        """;

    static final String JOBS = """
        SELECT job_name, enabled, state,
               TO_CHAR(last_start_date AT TIME ZONE 'Asia/Bangkok','YYYY-MM-DD HH24:MI:SS') last_run,
               TO_CHAR(next_run_date AT TIME ZONE 'Asia/Bangkok','YYYY-MM-DD HH24:MI:SS') next_run,
               failure_count
        FROM user_scheduler_jobs
        WHERE job_name IN ('JOB_SYNC_DEBIT','JOB_PROCESS_DEBIT_CLEAR',
                           'JOB_CLOSE_DEBIT_DAILY','JOB_LOCK_STAFF_BY_DEBT')
        ORDER BY job_name
        """;

    static final String BALANCES = """
        SELECT s.staff_id, s.staff_code, s.full_name, s.can_sell,
               dl.limit_amount,
               (SELECT NVL(SUM(d.remain_amount),0) FROM debit_transaction d
                WHERE d.staff_id=s.staff_id) balance
        FROM staff s LEFT JOIN debit_limit dl
          ON dl.staff_id=s.staff_id AND dl.status=1 AND dl.effective_date<=SYSDATE
        WHERE s.role_id=1 AND (?=1 OR s.staff_id=?)
        ORDER BY s.staff_code
        """;

    static final String PRODUCTS = """
        SELECT product_offerings_id product_id, product_code, product_name, product_type, list_price,
               is_active FROM product_offerings ORDER BY product_code
        """;

    static final String STOCK = """
        SELECT t.owner_id, t.product_offerings_id product_id, t.quantity
        FROM stock_total t WHERE (?=1 OR t.owner_id=?)
        ORDER BY t.owner_id,t.product_offerings_id
        """;

    static final String SALES = """
        SELECT st.sale_trans_code code, st.staff_id owner_id, st.sale_date created_at,
               st.amount, st.customer_name, st.status,
               (SELECT LISTAGG(p.product_name, ', ' ON OVERFLOW TRUNCATE)
                         WITHIN GROUP (ORDER BY sd.sale_trans_detail_id)
                FROM sale_trans_detail sd JOIN product_offerings p
                  ON p.product_offerings_id=sd.product_offerings_id
                WHERE sd.sale_trans_id=st.sale_trans_id) products
        FROM sale_trans st WHERE (?=1 OR st.staff_id=?)
        ORDER BY st.sale_date DESC,st.sale_trans_id DESC FETCH FIRST 200 ROWS ONLY
        """;

    static final String SALES_TOTAL = """
        SELECT NVL(SUM(amount),0) total FROM sale_trans
        WHERE status=1 AND (?=1 OR staff_id=?)
        """;

    static final String DEBTS = """
        SELECT d.debit_transaction_id debt_id, st.sale_trans_code code,
               d.staff_id owner_id, d.debit_amount, d.cleared_amount, d.remain_amount,
               CASE WHEN st.status=1 AND d.status=0
                  AND d.cleared_amount=0 AND d.remain_amount=d.debit_amount
                  AND d.debit_amount=st.amount AND NOT EXISTS (
                    SELECT 1 FROM debit_clear_detail cd JOIN debit_clear_request cr
                      ON cr.debit_clear_request_id=cd.debit_clear_request_id
                    WHERE cd.debit_transaction_id=d.debit_transaction_id
                      AND (cr.status=1 OR (cr.status=2 AND cr.processed_at IS NULL))
               ) THEN 1 ELSE 0 END eligible
        FROM debit_transaction d JOIN sale_trans st ON st.sale_trans_id=d.sale_trans_id
        WHERE (?=1 OR d.staff_id=?)
        ORDER BY d.debit_date DESC,d.debit_transaction_id DESC FETCH FIRST 500 ROWS ONLY
        """;

    static final String SNAPSHOTS = """
        SELECT staff_id owner_id, TO_CHAR(debit_date,'YYYY-MM-DD') day,
               opening_amount, debit_in_day, clear_in_day, adjustment_amount,
               closing_amount, limit_amount FROM debit_remain
        WHERE (?=1 OR staff_id=?) ORDER BY debit_date DESC,staff_id
        FETCH FIRST 200 ROWS ONLY
        """;

    static final String REQUESTS = """
        SELECT debit_clear_request_id request_id, request_code code, staff_id owner_id,
               transfer_amount, status, processed_at FROM debit_clear_request
        WHERE (?=1 OR staff_id=?)
        ORDER BY CASE WHEN status=1 THEN 0 ELSE 1 END, requested_at DESC
        FETCH FIRST 200 ROWS ONLY
        """;

    static final String PENDING_COUNT = """
        SELECT COUNT(*) total FROM debit_clear_request
        WHERE status=1 AND (?=1 OR staff_id=?)
        """;

    static final String RECEIPTS = """
        SELECT t.stock_trans_id receipt_id, t.stock_trans_code code, t.owner_id,
               t.trans_date created_at, t.status,
               (SELECT NVL(SUM(d.total_amount),0) FROM stock_trans_detail d
                WHERE d.stock_trans_id=t.stock_trans_id) amount
        FROM stock_trans t ORDER BY t.trans_date DESC,t.stock_trans_id DESC
        FETCH FIRST 200 ROWS ONLY
        """;

    static final String LOCK_HISTORY = """
        SELECT h.staff_id owner_id,h.action_type,h.changed_at,h.changed_by
        FROM lock_unlock_staff_history h
        WHERE (?=1 OR h.staff_id=?)
        ORDER BY h.changed_at DESC FETCH FIRST 200 ROWS ONLY
        """;

    static final String STOCK_HISTORY = """
        SELECT h.owner_id,h.product_offerings_id product_id,h.old_quantity,
               h.new_quantity,h.action_type,h.changed_at
        FROM stock_total_history h WHERE (?=1 OR h.owner_id=?)
        ORDER BY h.changed_at DESC FETCH FIRST 200 ROWS ONLY
        """;

    static final String SERIALS = """
        SELECT serial_no,status FROM stock_sim
        WHERE owner_id=? AND product_offerings_id=? ORDER BY serial_no
        """;

    static final String PRODUCT = """
        SELECT product_type FROM product_offerings
        WHERE product_offerings_id=? AND is_active=1
        """;

    static final String INSERT_RECEIPT = """
        INSERT INTO stock_trans(stock_trans_code,owner_id,created_by,status,note)
        VALUES(?,?,?,1,?)
        """;

    static final String INSERT_RECEIPT_LINE = """
        INSERT INTO stock_trans_detail(stock_trans_id,product_offerings_id,quantity,unit_price)
        VALUES(?,?,?,?)
        """;

    static final String INSERT_SIM = """
        INSERT INTO stock_sim(product_offerings_id,owner_id,serial_no,status,stock_trans_detail_id)
        VALUES(?,?,?,1,?)
        """;

    static final String INSERT_RECEIPT_SERIAL = """
        INSERT INTO stock_trans_serial(stock_trans_detail_id,from_serial,to_serial,quantity)
        VALUES(?,?,?,1)
        """;

    static final String ADD_STOCK = """
        MERGE INTO stock_total t
        USING (SELECT ? owner_id,? product_id,? qty FROM dual) x
        ON (t.owner_id=x.owner_id AND t.product_offerings_id=x.product_id)
        WHEN MATCHED THEN UPDATE SET t.quantity=t.quantity+x.qty,t.updated_at=SYSTIMESTAMP
        WHEN NOT MATCHED THEN INSERT(owner_id,product_offerings_id,quantity)
        VALUES(x.owner_id,x.product_id,x.qty)
        """;

    static final String RECEIPT = """
        SELECT stock_trans_code code,owner_id,trans_date,note
        FROM stock_trans WHERE stock_trans_id=?
        """;

    static final String RECEIPT_LINES = """
        SELECT stock_trans_detail_id detail_id,product_offerings_id product_id,quantity,unit_price
        FROM stock_trans_detail WHERE stock_trans_id=? ORDER BY stock_trans_detail_id
        """;

    static final String RECEIPT_SERIALS = """
        SELECT s.stock_trans_detail_id detail_id,s.from_serial,s.to_serial
        FROM stock_trans_serial s JOIN stock_trans_detail d
          ON d.stock_trans_detail_id=s.stock_trans_detail_id
        WHERE d.stock_trans_id=? ORDER BY s.from_serial
        """;

    static final String SUBTRACT_STOCK = """
        UPDATE stock_total SET quantity=quantity-?,updated_at=SYSTIMESTAMP
        WHERE owner_id=? AND product_offerings_id=? AND quantity>=?
        """;

    static final String INSERT_SALE = """
        INSERT INTO sale_trans(sale_trans_code,staff_id,sale_type,customer_name,customer_phone,amount,status)
        VALUES(?,?,'RETAIL',?,?,?,1)
        """;

    static final String INSERT_SALE_LINE = """
        INSERT INTO sale_trans_detail(sale_trans_id,product_offerings_id,quantity,unit_price)
        VALUES(?,?,?,?)
        """;

    static final String SELL_SIM = """
        UPDATE stock_sim SET status=0 WHERE serial_no=? AND owner_id=?
        AND product_offerings_id=? AND status=1
        """;

    static final String INSERT_SALE_SERIAL = """
        INSERT INTO sale_trans_serial(sale_trans_detail_id,product_offerings_id,from_serial,to_serial,quantity)
        VALUES(?,?,?,?,1)
        """;

    static final String USED_BANK_REFERENCE = """
        SELECT 1 used FROM debit_clear_request
        WHERE staff_id=? AND UPPER(bank_reference)=UPPER(?)
          AND status IN (1,2) FETCH FIRST 1 ROW ONLY
        """;

    static final String LOCK_DEBT = """
        SELECT d.debit_amount,d.remain_amount,d.cleared_amount,d.status,
               st.amount sale_amount,st.status sale_status
        FROM debit_transaction d JOIN sale_trans st ON st.sale_trans_id=d.sale_trans_id
        WHERE d.debit_transaction_id=? AND d.staff_id=? FOR UPDATE OF d.status
        """;

    static final String RESERVED_DEBT = """
        SELECT 1 reserved FROM debit_clear_detail cd JOIN debit_clear_request cr
            ON cr.debit_clear_request_id=cd.debit_clear_request_id
        WHERE cd.debit_transaction_id=?
            AND (cr.status=1 OR (cr.status=2 AND cr.processed_at IS NULL))
        FETCH FIRST 1 ROW ONLY
        """;

    static final String INSERT_REQUEST = """
        INSERT INTO debit_clear_request(request_code,staff_id,requested_by,transfer_amount,
            proof_file_name,proof_file_hash,bank_reference,status)
        VALUES(?,?,?,?,?,?,?,1)
        """;

    static final String INSERT_REQUEST_DEBT = """
        INSERT INTO debit_clear_detail(debit_clear_request_id,debit_transaction_id,clear_amount)
        VALUES(?,?,?)
        """;

    static final String INSERT_PROOF = """
        INSERT INTO web_clear_proof(request_id,mime_type,content_blob)
        VALUES(?,?,?)
        """;

    static final String REQUEST = """
        SELECT r.debit_clear_request_id request_id,r.request_code code,r.staff_id owner_id,
               r.requested_at,r.transfer_amount,r.proof_file_name,r.bank_reference,r.status,
               r.approved_at,r.processed_at,r.received_amount,r.reject_reason,
               CASE WHEN p.request_id IS NULL THEN 0 ELSE 1 END has_file
        FROM debit_clear_request r LEFT JOIN web_clear_proof p ON p.request_id=r.debit_clear_request_id
        WHERE r.debit_clear_request_id=? AND (?=1 OR r.staff_id=?)
        """;

    static final String REQUEST_LINES = """
        SELECT st.sale_trans_code code,cd.clear_amount
        FROM debit_clear_detail cd JOIN debit_transaction d ON d.debit_transaction_id=cd.debit_transaction_id
        JOIN sale_trans st ON st.sale_trans_id=d.sale_trans_id
        WHERE cd.debit_clear_request_id=? ORDER BY st.sale_trans_code
        """;

    static final String PROOF = """
        SELECT mime_type,content_blob FROM web_clear_proof WHERE request_id=?
        """;

    static final String LOCK_REQUEST = """
        SELECT transfer_amount,status FROM debit_clear_request
        WHERE debit_clear_request_id=? FOR UPDATE
        """;

    static final String REQUEST_TOTAL = """
        SELECT COUNT(*) detail_count, NVL(SUM(clear_amount),0) total
        FROM debit_clear_detail WHERE debit_clear_request_id=?
        """;

    static final String APPROVE = """
        UPDATE debit_clear_request SET status=2,received_amount=?,
            approved_by=?,approved_at=SYSTIMESTAMP
        WHERE debit_clear_request_id=?
        """;

    static final String REJECT = """
        UPDATE debit_clear_request SET status=3,reject_reason=?,
            approved_by=?,approved_at=SYSTIMESTAMP
        WHERE debit_clear_request_id=?
        """;

    static final String SET_LIMIT = """
        MERGE INTO debit_limit d USING (SELECT ? staff_id,? amount FROM dual) x
        ON (d.staff_id=x.staff_id)
        WHEN MATCHED THEN UPDATE SET d.limit_amount=x.amount,d.effective_date=SYSDATE,d.status=1
        WHEN NOT MATCHED THEN INSERT(staff_id,limit_amount,effective_date,status)
            VALUES(x.staff_id,x.amount,SYSDATE,1)
        """;
}
