package main

import (
	"database/sql"
	"log"

	_ "github.com/denisenkom/go-mssqldb"
)

func initDatabase(cfg Config) (*sql.DB, error) {
	db, err := sql.Open("sqlserver", cfg.DSN())
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(20)
	db.SetMaxIdleConns(5)
	if err := db.Ping(); err != nil {
		return nil, err
	}
	if err := autoMigrate(db); err != nil {
		return nil, err
	}
	if err := seedDefaults(db); err != nil {
		return nil, err
	}
	return db, nil
}

func autoMigrate(db *sql.DB) error {
	stmts := []string{
		`IF OBJECT_ID(N'dbo.fai_users', N'U') IS NULL
		BEGIN
			CREATE TABLE dbo.fai_users (
				id INT IDENTITY(1,1) PRIMARY KEY,
				username NVARCHAR(64) NOT NULL UNIQUE,
				display_name NVARCHAR(64) NOT NULL,
				password_hash NVARCHAR(128) NOT NULL,
				role NVARCHAR(20) NOT NULL DEFAULT N'operator',
				is_active BIT NOT NULL DEFAULT 1,
				created_at DATETIME NOT NULL DEFAULT GETDATE()
			);
		END`,
		`IF OBJECT_ID(N'dbo.fai_check_objects', N'U') IS NULL
		BEGIN
			CREATE TABLE dbo.fai_check_objects (
				id INT IDENTITY(1,1) PRIMARY KEY,
				name NVARCHAR(64) NOT NULL UNIQUE,
				sort_order INT NOT NULL DEFAULT 0
			);
		END`,
		`IF OBJECT_ID(N'dbo.fai_templates', N'U') IS NULL
		BEGIN
			CREATE TABLE dbo.fai_templates (
				id INT IDENTITY(1,1) PRIMARY KEY,
				template_name NVARCHAR(128) NOT NULL,
				product_model NVARCHAR(128) NOT NULL DEFAULT N'',
				check_object NVARCHAR(64) NOT NULL DEFAULT N'铭牌',
				description NVARCHAR(256) NOT NULL DEFAULT N'',
				ref_image_path NVARCHAR(260) NOT NULL DEFAULT N'',
				is_active BIT NOT NULL DEFAULT 1,
				updated_by NVARCHAR(64) NOT NULL DEFAULT N'admin',
				updated_at DATETIME NOT NULL DEFAULT GETDATE(),
				CONSTRAINT UQ_fai_tpl_name_model UNIQUE (template_name, product_model, check_object)
			);
		END`,
		`IF OBJECT_ID(N'dbo.fai_template_fields', N'U') IS NULL
		BEGIN
			CREATE TABLE dbo.fai_template_fields (
				id INT IDENTITY(1,1) PRIMARY KEY,
				template_id INT NOT NULL,
				field_code NVARCHAR(32) NOT NULL,
				field_name NVARCHAR(64) NOT NULL,
				field_type NVARCHAR(20) NOT NULL DEFAULT N'fixed',
				roi_x FLOAT NOT NULL DEFAULT 0,
				roi_y FLOAT NOT NULL DEFAULT 0,
				roi_w FLOAT NOT NULL DEFAULT 0,
				roi_h FLOAT NOT NULL DEFAULT 0,
				expected_text NVARCHAR(256) NOT NULL DEFAULT N'',
				total_length INT NOT NULL DEFAULT 0,
				qr_config_json NVARCHAR(MAX) NOT NULL DEFAULT N'{}',
				sort_order INT NOT NULL DEFAULT 0,
				CONSTRAINT FK_fai_fields_tpl FOREIGN KEY (template_id) REFERENCES dbo.fai_templates(id) ON DELETE CASCADE
			);
			CREATE INDEX IX_fai_fields_tpl ON dbo.fai_template_fields(template_id, sort_order);
		END`,
		`IF OBJECT_ID(N'dbo.fai_records_v2', N'U') IS NULL
		BEGIN
			CREATE TABLE dbo.fai_records_v2 (
				id INT IDENTITY(1,1) PRIMARY KEY,
				client_uuid NVARCHAR(64) NOT NULL UNIQUE,
				template_id INT NOT NULL DEFAULT 0,
				template_name NVARCHAR(128) NOT NULL,
				product_model NVARCHAR(128) NOT NULL DEFAULT N'',
				check_object NVARCHAR(64) NOT NULL DEFAULT N'',
				production_line NVARCHAR(64) NOT NULL DEFAULT N'',
				shift NVARCHAR(32) NOT NULL DEFAULT N'',
				operator_name NVARCHAR(64) NOT NULL DEFAULT N'',
				inspect_time DATETIME NOT NULL,
				overall_result NVARCHAR(10) NOT NULL,
				qr_raw_values NVARCHAR(MAX) NOT NULL DEFAULT N'[]',
				details_json NVARCHAR(MAX) NOT NULL DEFAULT N'[]',
				image_path NVARCHAR(260) NOT NULL DEFAULT N'',
				synced_at DATETIME NOT NULL DEFAULT GETDATE()
			);
			CREATE INDEX IX_fai_rec2_time ON dbo.fai_records_v2(inspect_time DESC);
			CREATE INDEX IX_fai_rec2_tpl ON dbo.fai_records_v2(template_name, check_object, production_line, shift);
		END`,
	}
	for _, s := range stmts {
		if _, err := db.Exec(s); err != nil {
			return err
		}
	}
	return nil
}

func seedDefaults(db *sql.DB) error {
	var userCount int
	if err := db.QueryRow(`SELECT COUNT(1) FROM dbo.fai_users`).Scan(&userCount); err != nil {
		return err
	}
	if userCount == 0 {
		users := []struct{ u, d, p, r string }{
			{"admin", "系统管理员", "admin123", "admin"},
			{"engineer", "工艺工程师", "123456", "engineer"},
			{"operator", "产线操作员", "123456", "operator"},
		}
		for _, it := range users {
			_, _ = db.Exec(
				`INSERT INTO dbo.fai_users (username, display_name, password_hash, role, is_active) VALUES (@p1, @p2, @p3, @p4, 1)`,
				it.u, it.d, hashPassword(it.p), it.r,
			)
		}
	}

	var objCount int
	if err := db.QueryRow(`SELECT COUNT(1) FROM dbo.fai_check_objects`).Scan(&objCount); err != nil {
		return err
	}
	if objCount == 0 {
		objs := []string{"铭牌", "条码", "箱贴", "模组标签", "其他标识"}
		for i, name := range objs {
			_, _ = db.Exec(`INSERT INTO dbo.fai_check_objects (name, sort_order) VALUES (@p1, @p2)`, name, i+1)
		}
	}

	var tplCount int
	if err := db.QueryRow(`SELECT COUNT(1) FROM dbo.fai_templates`).Scan(&tplCount); err != nil {
		return err
	}
	if tplCount == 0 {
		log.Println("[Init] 正在预置 v2.0 示例模板 TD122（铭牌 + 条码，含24位国标码关联校验）...")
		var tid int
		err := db.QueryRow(
			`INSERT INTO dbo.fai_templates (template_name, product_model, check_object, description, is_active, updated_by)
			 OUTPUT INSERTED.id VALUES (@p1, @p2, @p3, @p4, 1, @p5)`,
			"TD122动力电池铭牌", "332.8V50Ah", "铭牌", "示例：固定项 + 可变项 + 产品序号与24位国源码关联绑定", "admin",
		).Scan(&tid)
		if err == nil {
			fields := []struct {
				code, name, ftype, text string
				length                  int
				qrCfg                   string
				sort                    int
			}{
				{"F01", "产品型号", "fixed", "332.8V50Ah", 10, "{}", 1},
				{"F02", "产品代码", "fixed", "21010001000", 11, "{}", 2},
				{"F03", "标称电压", "fixed", "332.8V", 6, "{}", 3},
				{"F04", "标称能量", "fixed", "16.64kWh", 8, "{}", 4},
				{"F05", "标称容量", "fixed", "50Ah", 4, "{}", 5},
				{"F06", "电芯类型", "fixed", "LFP", 3, "{}", 6},
				{"F07", "生产日期", "variable", "2026.", 10, "{}", 7},
				{"F08", "产品序号", "variable", "2026", 12, "{}", 8},
				{"F09", "右下角24位国源码", "binding", "0CYPB290050R0A", 24, `{"qr_category":"gb_24","bind_target_code":"F08","serial_date_start":1,"serial_date_len":8,"serial_seq_start":9,"serial_seq_len":4}`, 9},
			}
			for _, f := range fields {
				_, _ = db.Exec(
					`INSERT INTO dbo.fai_template_fields (template_id, field_code, field_name, field_type, expected_text, total_length, qr_config_json, sort_order)
					 VALUES (@p1, @p2, @p3, @p4, @p5, @p6, @p7, @p8)`,
					tid, f.code, f.name, f.ftype, f.text, f.length, f.qrCfg, f.sort,
				)
			}
		}

		var tid2 int
		err2 := db.QueryRow(
			`INSERT INTO dbo.fai_templates (template_name, product_model, check_object, description, is_active, updated_by)
			 OUTPUT INSERTED.id VALUES (@p1, @p2, @p3, @p4, 1, @p5)`,
			"TD122动力电池条码", "332.8V50Ah", "条码", "示例：条码明文 + 24位国标二维码校验", "admin",
		).Scan(&tid2)
		if err2 == nil {
			fields2 := []struct {
				code, name, ftype, text string
				length                  int
				qrCfg                   string
				sort                    int
			}{
				{"F01", "标签名称", "fixed", "动力电池总成", 6, "{}", 1},
				{"F02", "料号编码", "fixed", "A16049*21010001000*", 19, "{}", 2},
				{"F03", "追溯码明文", "variable", "0CYPB290050R0A", 24, "{}", 3},
				{"F04", "标签二维码", "binding", "0CYPB290050R0A", 24, `{"qr_category":"gb_24","bind_target_code":"F03","match_plain_exact":true}`, 4},
			}
			for _, f := range fields2 {
				_, _ = db.Exec(
					`INSERT INTO dbo.fai_template_fields (template_id, field_code, field_name, field_type, expected_text, total_length, qr_config_json, sort_order)
					 VALUES (@p1, @p2, @p3, @p4, @p5, @p6, @p7, @p8)`,
					tid2, f.code, f.name, f.ftype, f.text, f.length, f.qrCfg, f.sort,
				)
			}
		}
	}
	return nil
}
