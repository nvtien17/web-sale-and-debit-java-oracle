-- SQL*Plus/SQLcl: @sql/03_scheduler.sql
-- Create only missing jobs. Existing job schedules and enabled flags are preserved.
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET SQLBLANKLINES ON

DECLARE
    valid_count NUMBER;

    PROCEDURE add_job(name VARCHAR2, action_sql VARCHAR2, schedule_sql VARCHAR2) IS
        existing_count NUMBER;
    BEGIN
        SELECT COUNT(*) INTO existing_count FROM user_scheduler_jobs WHERE job_name=name;
        IF existing_count=0 THEN
            DBMS_SCHEDULER.CREATE_JOB(
                job_name => name,
                job_type => 'PLSQL_BLOCK',
                job_action => action_sql,
                start_date => SYSTIMESTAMP AT TIME ZONE 'Asia/Bangkok',
                repeat_interval => schedule_sql,
                enabled => TRUE,
                auto_drop => FALSE
            );
        END IF;
    END;
BEGIN
    IF SYS_CONTEXT('USERENV','SESSION_USER') <> 'SALE_MNG' OR
       SYS_CONTEXT('USERENV','CON_NAME') <> 'ORCLPDB' THEN
        RAISE_APPLICATION_ERROR(-20060, 'Connect as SALE_MNG in ORCLPDB.');
    END IF;

    SELECT COUNT(*) INTO valid_count FROM user_objects
    WHERE object_type='PROCEDURE' AND status='VALID' AND
          object_name IN ('PR_SYNC_DEBIT_TRANSACTION','PR_PROCESS_DEBIT_CLEAR',
                          'PR_CLOSE_DEBIT_REMAIN','PR_LOCK_STAFF_BY_DEBT');
    IF valid_count<>4 THEN
        RAISE_APPLICATION_ERROR(-20065,'Missing or invalid business procedures. Check USER_ERRORS.');
    END IF;

    add_job('JOB_SYNC_DEBIT','BEGIN pr_sync_debit_transaction(SYSDATE); COMMIT; END;',
            'FREQ=MINUTELY;INTERVAL=1');
    add_job('JOB_PROCESS_DEBIT_CLEAR','BEGIN pr_process_debit_clear; END;',
            'FREQ=MINUTELY;INTERVAL=1');
    add_job('JOB_CLOSE_DEBIT_DAILY',
            'BEGIN pr_sync_debit_transaction(TRUNC(SYSDATE)-1/86400); pr_close_debit_remain(TRUNC(SYSDATE)-1); COMMIT; END;',
            'FREQ=DAILY;BYHOUR=1;BYMINUTE=45;BYSECOND=0');
    add_job('JOB_LOCK_STAFF_BY_DEBT','BEGIN pr_lock_staff_by_debt; COMMIT; END;',
            'FREQ=DAILY;BYHOUR=2;BYMINUTE=0;BYSECOND=0');
END;
/
SELECT job_name, enabled, state, last_start_date, next_run_date, failure_count
FROM user_scheduler_jobs ORDER BY job_name;
