-- ============================================================
-- 条码与铭牌首件检验系统 v2.0 - SQL Server 2008 R2 初始化脚本
-- 说明：fai-server.exe 首次启动时会自动建表并预置 TD122 完整示例模板
-- ============================================================
USE [FAI_Inspection];
GO

IF OBJECT_ID(N'dbo.fai_users', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fai_users (
        id            INT IDENTITY(1,1) PRIMARY KEY,
        username      NVARCHAR(64)  NOT NULL UNIQUE,
        display_name  NVARCHAR(64)  NOT NULL,
        password_hash NVARCHAR(128) NOT NULL,
        role          NVARCHAR(20)  NOT NULL DEFAULT N'operator',
        is_active     BIT           NOT NULL DEFAULT 1,
        created_at    DATETIME      NOT NULL DEFAULT GETDATE()
    );
END
GO

IF OBJECT_ID(N'dbo.fai_check_objects', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fai_check_objects (
        id         INT IDENTITY(1,1) PRIMARY KEY,
        name       NVARCHAR(64) NOT NULL UNIQUE,
        sort_order INT          NOT NULL DEFAULT 0
    );
END
GO

IF OBJECT_ID(N'dbo.fai_templates', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fai_templates (
        id             INT IDENTITY(1,1) PRIMARY KEY,
        template_name  NVARCHAR(128) NOT NULL,
        product_model  NVARCHAR(128) NOT NULL DEFAULT N'',
        check_object   NVARCHAR(64)  NOT NULL DEFAULT N'铭牌',
        description    NVARCHAR(256) NOT NULL DEFAULT N'',
        ref_image_path NVARCHAR(260) NOT NULL DEFAULT N'',
        is_active      BIT           NOT NULL DEFAULT 1,
        updated_by     NVARCHAR(64)  NOT NULL DEFAULT N'admin',
        updated_at     DATETIME      NOT NULL DEFAULT GETDATE(),
        CONSTRAINT UQ_fai_tpl_name_model UNIQUE (template_name, product_model, check_object)
    );
END
GO

IF OBJECT_ID(N'dbo.fai_template_fields', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fai_template_fields (
        id             INT IDENTITY(1,1) PRIMARY KEY,
        template_id    INT           NOT NULL,
        field_code     NVARCHAR(32)  NOT NULL, -- 如 F01, F02
        field_name     NVARCHAR(64)  NOT NULL, -- 如 产品型号、产品序号、右下角二维码
        field_type     NVARCHAR(20)  NOT NULL DEFAULT N'fixed', -- fixed | variable | binding
        roi_x          FLOAT         NOT NULL DEFAULT 0,
        roi_y          FLOAT         NOT NULL DEFAULT 0,
        roi_w          FLOAT         NOT NULL DEFAULT 0,
        roi_h          FLOAT         NOT NULL DEFAULT 0,
        expected_text  NVARCHAR(256) NOT NULL DEFAULT N'', -- 固定内容或固定前缀
        total_length   INT           NOT NULL DEFAULT 0,   -- 0表示不限
        qr_config_json NVARCHAR(MAX) NOT NULL DEFAULT N'{}', -- 二维码与关联规则JSON
        sort_order     INT           NOT NULL DEFAULT 0,
        CONSTRAINT FK_fai_fields_tpl FOREIGN KEY (template_id) REFERENCES dbo.fai_templates(id) ON DELETE CASCADE
    );
    CREATE INDEX IX_fai_fields_tpl ON dbo.fai_template_fields(template_id, sort_order);
END
GO

IF OBJECT_ID(N'dbo.fai_records_v2', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.fai_records_v2 (
        id              INT IDENTITY(1,1) PRIMARY KEY,
        client_uuid     NVARCHAR(64)  NOT NULL UNIQUE,
        template_id     INT           NOT NULL DEFAULT 0,
        template_name   NVARCHAR(128) NOT NULL,
        product_model   NVARCHAR(128) NOT NULL DEFAULT N'',
        check_object    NVARCHAR(64)  NOT NULL DEFAULT N'',
        production_line NVARCHAR(64)  NOT NULL DEFAULT N'',
        shift           NVARCHAR(32)  NOT NULL DEFAULT N'',
        operator_name   NVARCHAR(64)  NOT NULL DEFAULT N'',
        inspect_time    DATETIME      NOT NULL,
        overall_result  NVARCHAR(10)  NOT NULL, -- OK | NG
        qr_raw_values   NVARCHAR(MAX) NOT NULL DEFAULT N'[]',
        details_json    NVARCHAR(MAX) NOT NULL DEFAULT N'[]',
        image_path      NVARCHAR(260) NOT NULL DEFAULT N'',
        synced_at       DATETIME      NOT NULL DEFAULT GETDATE()
    );
    CREATE INDEX IX_fai_rec2_time ON dbo.fai_records_v2(inspect_time DESC);
    CREATE INDEX IX_fai_rec2_tpl ON dbo.fai_records_v2(template_name, check_object, production_line, shift);
END
GO
