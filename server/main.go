package main

import (
	_ "embed"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
)

//go:embed web/index.html
var webIndexHTML []byte

func main() {
	exeDir := "."
	if exe, err := os.Executable(); err == nil {
		exeDir = filepath.Dir(exe)
	}
	cfgPath := filepath.Join(exeDir, "config.ini")
	if _, err := os.Stat(cfgPath); os.IsNotExist(err) {
		cfgPath = "config.ini"
	}

	cfg, err := loadConfig(cfgPath)
	if err != nil {
		log.Fatalf("读取配置文件失败: %v", err)
	}
	if err := os.MkdirAll(cfg.StorageDir, 0755); err != nil {
		log.Fatalf("创建图片存储目录失败: %v", err)
	}

	log.Printf("正在连接 SQL Server 2008 R2 (%s:%d / %s, 模式=%s)...", cfg.DBHost, cfg.DBPort, cfg.DBName, cfg.AuthMode)
	db, err := initDatabase(cfg)
	if err != nil {
		log.Fatalf("连接或初始化数据库失败: %v", err)
	}
	defer db.Close()
	log.Println("v2.0 数据库连接与自动建表成功!")

	srv := &Server{cfg: cfg, db: db}
	mux := http.NewServeMux()

	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" && r.URL.Path != "/index.html" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write(webIndexHTML)
	})
	mux.HandleFunc("/uploads/", srv.handleServeImage)
	mux.HandleFunc("/download/app.apk", srv.handleDownloadAPK)
	mux.HandleFunc("/api/apk/upload", srv.requireAuth("engineer", srv.handleUploadAPK))
	mux.HandleFunc("/api/health", srv.handleHealth)
	mux.HandleFunc("/api/login", srv.handleLogin)
	mux.HandleFunc("/api/check-objects", srv.requireAuth("operator", srv.handleCheckObjects))
	mux.HandleFunc("/api/templates", srv.requireAuth("operator", srv.handleTemplates))
	mux.HandleFunc("/api/templates/upload-ref", srv.requireAuth("engineer", srv.handleUploadRefImage))
	mux.HandleFunc("/api/templates/auto-ocr", srv.requireAuth("engineer", srv.handleAutoOcr))
	mux.HandleFunc("/api/records", srv.requireAuth("operator", srv.handleRecords))
	mux.HandleFunc("/api/records/export", srv.requireAuth("engineer", srv.handleExportCSV))
	mux.HandleFunc("/api/users", srv.requireAuth("admin", srv.handleUsers))

	addr := fmt.Sprintf("0.0.0.0:%d", cfg.ListenPort)
	log.Printf("首件检验服务端 v2.0 已启动: http://172.17.14.254:%d", cfg.ListenPort)
	log.Fatal(http.ListenAndServe(addr, mux))
}
