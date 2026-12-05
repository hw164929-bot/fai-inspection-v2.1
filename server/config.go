package main

import (
	"bufio"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

type Config struct {
	ListenPort  int
	DBHost      string
	DBPort      int
	DBName      string
	AuthMode    string // "windows" or "sql"
	DBUser      string
	DBPassword  string
	StorageDir  string
	TokenSecret   string
	TesseractPath string
}

func defaultConfig() Config {
	exeDir := "."
	if exe, err := os.Executable(); err == nil {
		exeDir = filepath.Dir(exe)
	}
	return Config{
		ListenPort:  8080,
		DBHost:      "127.0.0.1",
		DBPort:      1433,
		DBName:      "FAI_Inspection",
		AuthMode:    "windows",
		DBUser:      "",
		DBPassword:  "",
		StorageDir:  filepath.Join(exeDir, "uploads"),
		TokenSecret: "FAI-GuoChuang-2026-SecretKey-V2",
	}
}

func loadConfig(path string) (Config, error) {
	cfg := defaultConfig()
	f, err := os.Open(path)
	if err != nil {
		if os.IsNotExist(err) {
			return cfg, nil
		}
		return cfg, err
	}
	defer f.Close()

	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") || strings.HasPrefix(line, "[") {
			continue
		}
		parts := strings.SplitN(line, "=", 2)
		if len(parts) != 2 {
			continue
		}
		k := strings.ToLower(strings.TrimSpace(parts[0]))
		v := strings.TrimSpace(parts[1])
		switch k {
		case "listen_port":
			if n, err := strconv.Atoi(v); err == nil && n > 0 {
				cfg.ListenPort = n
			}
		case "db_host":
			if v != "" {
				cfg.DBHost = v
			}
		case "db_port":
			if n, err := strconv.Atoi(v); err == nil && n > 0 {
				cfg.DBPort = n
			}
		case "db_name":
			if v != "" {
				cfg.DBName = v
			}
		case "auth_mode":
			if v != "" {
				cfg.AuthMode = strings.ToLower(v)
			}
		case "db_user":
			cfg.DBUser = v
		case "db_password":
			cfg.DBPassword = v
		case "storage_dir":
			if v != "" {
				cfg.StorageDir = v
			}
		case "token_secret":
			if v != "" {
				cfg.TokenSecret = v
			}
		case "tesseract_path":
			cfg.TesseractPath = v
		}
	}
	return cfg, scanner.Err()
}

func (c Config) DSN() string {
	if c.AuthMode == "sql" {
		return fmt.Sprintf("server=%s;port=%d;database=%s;user id=%s;password=%s;encrypt=disable",
			c.DBHost, c.DBPort, c.DBName, c.DBUser, c.DBPassword)
	}
	return fmt.Sprintf("server=%s;port=%d;database=%s;encrypt=disable",
		c.DBHost, c.DBPort, c.DBName)
}
