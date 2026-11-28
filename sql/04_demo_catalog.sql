-- Optional. Run only after creating the base schema on an empty database.
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET SQLBLANKLINES ON

DECLARE
    existing_count NUMBER;
BEGIN
    IF SYS_CONTEXT('USERENV','SESSION_USER') <> 'SALE_MNG' OR
       SYS_CONTEXT('USERENV','CON_NAME') <> 'ORCLPDB' THEN
        RAISE_APPLICATION_ERROR(-20060, 'Connect as SALE_MNG in ORCLPDB.');
    END IF;
    SELECT (SELECT COUNT(*) FROM staff)+(SELECT COUNT(*) FROM product_offerings)
    INTO existing_count FROM dual;
    IF existing_count<>0 THEN
        RAISE_APPLICATION_ERROR(-20066,'Demo catalog expects empty STAFF and PRODUCT_OFFERINGS.');
    END IF;
END;
/

INSERT INTO staff(staff_code,full_name,role_id,can_sell) VALUES('TC01',N'Le Thi Hoa',2,0);
INSERT INTO staff(staff_code,full_name,role_id,can_sell) VALUES('NV01',N'Nguyen Van An',1,1);
INSERT INTO staff(staff_code,full_name,role_id,can_sell) VALUES('NV02',N'Tran Thi Binh',1,1);

INSERT INTO product_offerings(product_code,product_name,product_type,list_price)
VALUES('SIM4G',N'SIM 4G DATA','SIM',120000);
INSERT INTO product_offerings(product_code,product_name,product_type,list_price)
VALUES('CARD50',N'The cao 50.000','CARD',50000);
INSERT INTO product_offerings(product_code,product_name,product_type,list_price)
VALUES('KIT01',N'Bo kit SIM 4G','KIT',90000);
INSERT INTO product_offerings(product_code,product_name,product_type,list_price)
VALUES('MODEM01',N'Modem Wi-Fi','MODEM',600000);

INSERT INTO debit_limit(staff_id,limit_amount)
SELECT staff_id,500000 FROM staff WHERE role_id=1;
COMMIT;
