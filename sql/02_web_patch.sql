-- SQL*Plus/SQLcl: @sql/02_web_patch.sql
-- Run as SALE_MNG in ORCLPDB, after 01_base_schema.sql or on existing Script-36 schema.
-- Adds storage and replaces the clear procedure. Keeps existing business data.
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET SQLBLANKLINES ON

BEGIN
    IF SYS_CONTEXT('USERENV','SESSION_USER') <> 'SALE_MNG' OR
       SYS_CONTEXT('USERENV','CON_NAME') <> 'ORCLPDB' THEN
        RAISE_APPLICATION_ERROR(-20060, 'Connect as SALE_MNG in ORCLPDB.');
    END IF;
END;
/

DECLARE
    object_count NUMBER;
BEGIN
    SELECT COUNT(*) INTO object_count FROM user_tab_columns
    WHERE table_name='DEBIT_CLEAR_REQUEST' AND column_name='PROCESSED_AT';
    IF object_count=0 THEN
        EXECUTE IMMEDIATE 'ALTER TABLE debit_clear_request ADD processed_at TIMESTAMP';
    END IF;

    SELECT COUNT(*) INTO object_count FROM user_tables WHERE table_name='WEB_CLEAR_PROOF';
    IF object_count=0 THEN
        EXECUTE IMMEDIATE '
            CREATE TABLE web_clear_proof (
                request_id NUMBER(12) PRIMARY KEY,
                mime_type VARCHAR2(50) NOT NULL,
                content_blob BLOB NOT NULL,
                CONSTRAINT fk_web_clear_proof_req FOREIGN KEY(request_id)
                REFERENCES debit_clear_request(debit_clear_request_id) ON DELETE CASCADE
            )';
    END IF;
END;
/

-- All changes for each clear batch belong to the job transaction.
-- Claim pending requests before touching debts so a concurrent run skips the same request.
CREATE OR REPLACE PROCEDURE pr_process_debit_clear
AS
    current_staff NUMBER;
    expected_total NUMBER;
    item_total NUMBER;
    updated_rows NUMBER;
BEGIN
    FOR r IN (
        SELECT debit_clear_request_id,staff_id,transfer_amount,received_amount
        FROM debit_clear_request
        WHERE status=2 AND processed_at IS NULL
        ORDER BY debit_clear_request_id
        FOR UPDATE SKIP LOCKED
    ) LOOP
        SELECT staff_id INTO current_staff FROM staff WHERE staff_id=r.staff_id FOR UPDATE;

        SELECT COUNT(*), NVL(SUM(clear_amount),0) INTO item_total,expected_total
        FROM debit_clear_detail
        WHERE debit_clear_request_id=r.debit_clear_request_id;

        IF item_total=0 OR expected_total<>r.transfer_amount OR
           NVL(r.received_amount,0)<r.transfer_amount THEN
            RAISE_APPLICATION_ERROR(-20061,'Invalid approved clear: ' || r.debit_clear_request_id);
        END IF;

        UPDATE debit_transaction d
           SET cleared_amount=debit_amount,remain_amount=0,status=1
         WHERE d.staff_id=r.staff_id AND d.status=0
           AND d.cleared_amount=0 AND d.remain_amount=d.debit_amount
           AND EXISTS (
               SELECT 1 FROM debit_clear_detail cd
               WHERE cd.debit_clear_request_id=r.debit_clear_request_id
                 AND cd.debit_transaction_id=d.debit_transaction_id
                 AND cd.clear_amount=d.remain_amount
           );
        updated_rows := SQL%ROWCOUNT;
        IF updated_rows<>item_total THEN
            RAISE_APPLICATION_ERROR(-20062,'Invalid debt lines: ' || r.debit_clear_request_id);
        END IF;

        UPDATE debit_clear_request SET processed_at=SYSTIMESTAMP
         WHERE debit_clear_request_id=r.debit_clear_request_id;

        UPDATE staff s SET can_sell=1
         WHERE s.staff_id=r.staff_id AND s.role_id=1 AND s.active_flag=1 AND s.can_sell=0
           AND EXISTS (
               SELECT 1 FROM debit_limit dl
               WHERE dl.staff_id=s.staff_id AND dl.status=1 AND dl.effective_date<=SYSDATE
                 AND dl.limit_amount >= (
                     SELECT NVL(SUM(d.remain_amount),0)
                     FROM debit_transaction d WHERE d.staff_id=s.staff_id
                 )
           );
    END LOOP;
    COMMIT;
EXCEPTION
    WHEN OTHERS THEN
        ROLLBACK;
        RAISE;
END;
/
SHOW ERRORS PROCEDURE pr_process_debit_clear

DECLARE
    compiled NUMBER;
BEGIN
    SELECT COUNT(*) INTO compiled FROM user_objects
    WHERE object_name='PR_PROCESS_DEBIT_CLEAR' AND object_type='PROCEDURE' AND status='VALID';
    IF compiled<>1 THEN
        RAISE_APPLICATION_ERROR(-20063,'PR_PROCESS_DEBIT_CLEAR failed compilation.');
    END IF;
END;
/

SELECT job_name, enabled, state, failure_count
FROM user_scheduler_jobs
WHERE job_name IN ('JOB_SYNC_DEBIT','JOB_PROCESS_DEBIT_CLEAR',
                   'JOB_CLOSE_DEBIT_DAILY','JOB_LOCK_STAFF_BY_DEBT')
ORDER BY job_name;
