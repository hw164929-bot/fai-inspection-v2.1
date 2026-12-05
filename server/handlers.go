package main

import (
	"database/sql"
	"encoding/csv"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

type Server struct {
	cfg Config
	db  *sql.DB
}

type CheckObjectDTO struct {
	ID        int    `json:"id"`
	Name      string `json:"name"`
	SortOrder int    `json:"sort_order"`
}

type TemplateFieldDTO struct {
	ID           int     `json:"id"`
	FieldCode    string  `json:"field_code"`
	FieldName    string  `json:"field_name"`
	FieldType    string  `json:"field_type"` // fixed | variable | binding
	RoiX         float64 `json:"roi_x"`
	RoiY         float64 `json:"roi_y"`
	RoiW         float64 `json:"roi_w"`
	RoiH         float64 `json:"roi_h"`
	ExpectedText string  `json:"expected_text"`
	TotalLength  int     `json:"total_length"`
	QrConfigJSON string  `json:"qr_config_json"`
	SortOrder    int     `json:"sort_order"`
}

type TemplateDTO struct {
	ID           int                `json:"id"`
	TemplateName string             `json:"template_name"`
	ProductModel string             `json:"product_model"`
	CheckObject  string             `json:"check_object"`
	Description  string             `json:"description"`
	RefImagePath string             `json:"ref_image_path"`
	IsActive     bool               `json:"is_active"`
	UpdatedBy    string             `json:"updated_by"`
	UpdatedAt    string             `json:"updated_at"`
	Fields       []TemplateFieldDTO `json:"fields"`
}

type UserDTO struct {
	ID          int    `json:"id"`
	Username    string `json:"username"`
	DisplayName string `json:"display_name"`
	Role        string `json:"role"`
	IsActive    bool   `json:"is_active"`
	CreatedAt   string `json:"created_at"`
}

type RecordDTO struct {
	ID             int    `json:"id"`
	ClientUUID     string `json:"client_uuid"`
	TemplateID     int    `json:"template_id"`
	TemplateName   string `json:"template_name"`
	ProductModel   string `json:"product_model"`
	CheckObject    string `json:"check_object"`
	ProductionLine string `json:"production_line"`
	Shift          string `json:"shift"`
	OperatorName   string `json:"operator_name"`
	InspectTime    string `json:"inspect_time"`
	OverallResult  string `json:"overall_result"`
	QrRawValues    string `json:"qr_raw_values"`
	DetailsJSON    string `json:"details_json"`
	ImagePath      string `json:"image_path"`
	SyncedAt       string `json:"synced_at"`
}

func writeJSON(w http.ResponseWriter, code int, data interface{}) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(data)
}

func writeErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]interface{}{"error": msg})
}

func (s *Server) requireAuth(minRole string, next func(http.ResponseWriter, *http.Request, *TokenClaims)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Headers", "Content-Type, Authorization")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		tok := extractToken(r)
		if tok == "" {
			writeErr(w, http.StatusUnauthorized, "未登录或令牌缺失")
			return
		}
		claims, err := verifyToken(tok, s.cfg.TokenSecret)
		if err != nil {
			writeErr(w, http.StatusUnauthorized, "登录已过期，请重新登录")
			return
		}
		if roleLevel(claims.Role) < roleLevel(minRole) {
			writeErr(w, http.StatusForbidden, "当前账号权限不足")
			return
		}
		next(w, r, claims)
	}
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	if err := s.db.Ping(); err != nil {
		writeErr(w, http.StatusInternalServerError, "数据库连接失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"status": "ok", "version": "2.0", "time": time.Now().Format("2006-01-02 15:04:05")})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Access-Control-Allow-Origin", "*")
	w.Header().Set("Access-Control-Allow-Headers", "Content-Type, Authorization")
	if r.Method == http.MethodOptions {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "仅支持 POST")
		return
	}
	var req struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	var uid int
	var displayName, pwdHash, role string
	var active bool
	err := s.db.QueryRow(
		`SELECT id, display_name, password_hash, role, is_active FROM dbo.fai_users WHERE username = @p1`,
		strings.TrimSpace(req.Username),
	).Scan(&uid, &displayName, &pwdHash, &role, &active)
	if err != nil || pwdHash != hashPassword(req.Password) {
		writeErr(w, http.StatusUnauthorized, "用户名或密码错误")
		return
	}
	if !active {
		writeErr(w, http.StatusForbidden, "该账号已被停用")
		return
	}
	claims := TokenClaims{
		UserID:      uid,
		Username:    strings.TrimSpace(req.Username),
		DisplayName: displayName,
		Role:        role,
		Exp:         time.Now().Add(30 * 24 * time.Hour).Unix(),
	}
	tok, err := signToken(claims, s.cfg.TokenSecret)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "签发令牌失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{
		"token": tok, "user_id": uid, "username": claims.Username, "display_name": displayName, "role": role,
	})
}

func (s *Server) handleUsers(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	switch r.Method {
	case http.MethodGet:
		rows, err := s.db.Query(`SELECT id, username, display_name, role, is_active, created_at FROM dbo.fai_users ORDER BY id ASC`)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		defer rows.Close()
		list := make([]UserDTO, 0)
		for rows.Next() {
			var u UserDTO
			var ct time.Time
			if err := rows.Scan(&u.ID, &u.Username, &u.DisplayName, &u.Role, &u.IsActive, &ct); err == nil {
				u.CreatedAt = ct.Format("2006-01-02 15:04:05")
				list = append(list, u)
			}
		}
		writeJSON(w, http.StatusOK, list)

	case http.MethodPost:
		var req struct {
			Username    string `json:"username"`
			DisplayName string `json:"display_name"`
			Password    string `json:"password"`
			Role        string `json:"role"`
		}
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeErr(w, http.StatusBadRequest, "参数错误")
			return
		}
		req.Username = strings.TrimSpace(req.Username)
		if req.Username == "" || req.Password == "" {
			writeErr(w, http.StatusBadRequest, "用户名和密码不能为空")
			return
		}
		if req.DisplayName == "" {
			req.DisplayName = req.Username
		}
		if roleLevel(req.Role) == 0 {
			req.Role = "operator"
		}
		_, err := s.db.Exec(
			`INSERT INTO dbo.fai_users (username, display_name, password_hash, role, is_active) VALUES (@p1, @p2, @p3, @p4, 1)`,
			req.Username, req.DisplayName, hashPassword(req.Password), req.Role,
		)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "创建失败(用户名可能重复): "+err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})

	case http.MethodPut:
		var req struct {
			ID          int    `json:"id"`
			DisplayName string `json:"display_name"`
			Password    string `json:"password"`
			Role        string `json:"role"`
			IsActive    bool   `json:"is_active"`
		}
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil || req.ID <= 0 {
			writeErr(w, http.StatusBadRequest, "参数错误")
			return
		}
		if strings.TrimSpace(req.Password) != "" {
			_, err := s.db.Exec(
				`UPDATE dbo.fai_users SET display_name=@p1, role=@p2, is_active=@p3, password_hash=@p4 WHERE id=@p5`,
				req.DisplayName, req.Role, req.IsActive, hashPassword(req.Password), req.ID,
			)
			if err != nil {
				writeErr(w, http.StatusInternalServerError, err.Error())
				return
			}
		} else {
			_, err := s.db.Exec(
				`UPDATE dbo.fai_users SET display_name=@p1, role=@p2, is_active=@p3 WHERE id=@p4`,
				req.DisplayName, req.Role, req.IsActive, req.ID,
			)
			if err != nil {
				writeErr(w, http.StatusInternalServerError, err.Error())
				return
			}
		}
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	}
}

func (s *Server) handleCheckObjects(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	switch r.Method {
	case http.MethodGet:
		rows, err := s.db.Query(`SELECT id, name, sort_order FROM dbo.fai_check_objects ORDER BY sort_order ASC, id ASC`)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		defer rows.Close()
		list := make([]CheckObjectDTO, 0)
		for rows.Next() {
			var o CheckObjectDTO
			if err := rows.Scan(&o.ID, &o.Name, &o.SortOrder); err == nil {
				list = append(list, o)
			}
		}
		writeJSON(w, http.StatusOK, list)

	case http.MethodPost:
		if roleLevel(claims.Role) < roleLevel("engineer") {
			writeErr(w, http.StatusForbidden, "权限不足")
			return
		}
		var req struct {
			Name string `json:"name"`
		}
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil || strings.TrimSpace(req.Name) == "" {
			writeErr(w, http.StatusBadRequest, "检查对象名称不能为空")
			return
		}
		_, err := s.db.Exec(`INSERT INTO dbo.fai_check_objects (name, sort_order) VALUES (@p1, 99)`, strings.TrimSpace(req.Name))
		if err != nil {
			writeErr(w, http.StatusBadRequest, "新增失败(可能已存在): "+err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})

	case http.MethodDelete:
		if roleLevel(claims.Role) < roleLevel("engineer") {
			writeErr(w, http.StatusForbidden, "权限不足")
			return
		}
		id, _ := strconv.Atoi(r.URL.Query().Get("id"))
		if id <= 0 {
			writeErr(w, http.StatusBadRequest, "无效ID")
			return
		}
		_, _ = s.db.Exec(`DELETE FROM dbo.fai_check_objects WHERE id=@p1`, id)
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	}
}

func (s *Server) handleUploadRefImage(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	if roleLevel(claims.Role) < roleLevel("engineer") {
		writeErr(w, http.StatusForbidden, "仅工艺工程师或管理员可上传参考图")
		return
	}
	if err := r.ParseMultipartForm(16 << 20); err != nil {
		writeErr(w, http.StatusBadRequest, "解析图片失败: "+err.Error())
		return
	}
	file, header, err := r.FormFile("image")
	if err != nil || file == nil {
		writeErr(w, http.StatusBadRequest, "未选择图片文件")
		return
	}
	defer file.Close()
	dir := filepath.Join(s.cfg.StorageDir, "templates")
	_ = os.MkdirAll(dir, 0755)
	ext := filepath.Ext(header.Filename)
	if ext == "" {
		ext = ".jpg"
	}
	fname := fmt.Sprintf("ref_%d%s", time.Now().UnixNano(), ext)
	fullPath := filepath.Join(dir, fname)
	out, err := os.Create(fullPath)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "保存图片失败")
		return
	}
	defer out.Close()
	_, _ = io.Copy(out, file)
	rel := filepath.ToSlash(filepath.Join("templates", fname))
	writeJSON(w, http.StatusOK, map[string]string{"ref_image_path": rel})
}

func (s *Server) listTemplates(onlyActive bool) ([]TemplateDTO, error) {
	q := `SELECT id, template_name, product_model, check_object, description, ref_image_path, is_active, updated_by, updated_at FROM dbo.fai_templates`
	if onlyActive {
		q += ` WHERE is_active = 1`
	}
	q += ` ORDER BY id DESC`
	rows, err := s.db.Query(q)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := make([]TemplateDTO, 0)
	idxMap := make(map[int]int)
	for rows.Next() {
		var t TemplateDTO
		var ut time.Time
		if err := rows.Scan(&t.ID, &t.TemplateName, &t.ProductModel, &t.CheckObject, &t.Description, &t.RefImagePath, &t.IsActive, &t.UpdatedBy, &ut); err == nil {
			t.UpdatedAt = ut.Format("2006-01-02 15:04:05")
			t.Fields = make([]TemplateFieldDTO, 0)
			idxMap[t.ID] = len(list)
			list = append(list, t)
		}
	}
	fRows, err := s.db.Query(`SELECT id, template_id, field_code, field_name, field_type, roi_x, roi_y, roi_w, roi_h, expected_text, total_length, qr_config_json, sort_order FROM dbo.fai_template_fields ORDER BY template_id, sort_order, id`)
	if err != nil {
		return nil, err
	}
	defer fRows.Close()
	for fRows.Next() {
		var f TemplateFieldDTO
		var tid int
		if err := fRows.Scan(&f.ID, &tid, &f.FieldCode, &f.FieldName, &f.FieldType, &f.RoiX, &f.RoiY, &f.RoiW, &f.RoiH, &f.ExpectedText, &f.TotalLength, &f.QrConfigJSON, &f.SortOrder); err == nil {
			if idx, ok := idxMap[tid]; ok {
				list[idx].Fields = append(list[idx].Fields, f)
			}
		}
	}
	return list, nil
}

func (s *Server) handleTemplates(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	switch r.Method {
	case http.MethodGet:
		onlyActive := r.URL.Query().Get("active_only") == "1"
		list, err := s.listTemplates(onlyActive)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, list)

	case http.MethodPost:
		if roleLevel(claims.Role) < roleLevel("engineer") {
			writeErr(w, http.StatusForbidden, "仅工艺工程师或管理员可配置模板")
			return
		}
		var req TemplateDTO
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeErr(w, http.StatusBadRequest, "参数错误")
			return
		}
		req.TemplateName = strings.TrimSpace(req.TemplateName)
		req.ProductModel = strings.TrimSpace(req.ProductModel)
		req.CheckObject = strings.TrimSpace(req.CheckObject)
		if req.TemplateName == "" || req.CheckObject == "" {
			writeErr(w, http.StatusBadRequest, "模板名称和检查对象不能为空")
			return
		}
		// Ensure check object exists in master table
		_, _ = s.db.Exec(`IF NOT EXISTS (SELECT 1 FROM dbo.fai_check_objects WHERE name=@p1) INSERT INTO dbo.fai_check_objects (name, sort_order) VALUES (@p1, 99)`, req.CheckObject)

		tx, err := s.db.Begin()
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		defer tx.Rollback()

		var tid int
		if req.ID > 0 {
			tid = req.ID
			_, err = tx.Exec(
				`UPDATE dbo.fai_templates SET template_name=@p1, product_model=@p2, check_object=@p3, description=@p4, ref_image_path=@p5, is_active=@p6, updated_by=@p7, updated_at=GETDATE() WHERE id=@p8`,
				req.TemplateName, req.ProductModel, req.CheckObject, req.Description, req.RefImagePath, req.IsActive, claims.DisplayName, tid,
			)
			if err != nil {
				writeErr(w, http.StatusBadRequest, "更新模板失败(模板名+型号+对象可能重复): "+err.Error())
				return
			}
			if _, err = tx.Exec(`DELETE FROM dbo.fai_template_fields WHERE template_id=@p1`, tid); err != nil {
				writeErr(w, http.StatusInternalServerError, err.Error())
				return
			}
		} else {
			err = tx.QueryRow(
				`INSERT INTO dbo.fai_templates (template_name, product_model, check_object, description, ref_image_path, is_active, updated_by, updated_at)
				 OUTPUT INSERTED.id VALUES (@p1, @p2, @p3, @p4, @p5, @p6, @p7, GETDATE())`,
				req.TemplateName, req.ProductModel, req.CheckObject, req.Description, req.RefImagePath, req.IsActive, claims.DisplayName,
			).Scan(&tid)
			if err != nil {
				writeErr(w, http.StatusBadRequest, "新建模板失败(模板名+型号+对象可能重复): "+err.Error())
				return
			}
		}

		for i, f := range req.Fields {
			code := strings.TrimSpace(f.FieldCode)
			if code == "" {
				code = fmt.Sprintf("F%02d", i+1)
			}
			fname := strings.TrimSpace(f.FieldName)
			if fname == "" {
				fname = code
			}
			ftype := f.FieldType
			if ftype == "" {
				ftype = "fixed"
			}
			qrCfg := strings.TrimSpace(f.QrConfigJSON)
			if qrCfg == "" {
				qrCfg = "{}"
			}
			_, err = tx.Exec(
				`INSERT INTO dbo.fai_template_fields (template_id, field_code, field_name, field_type, roi_x, roi_y, roi_w, roi_h, expected_text, total_length, qr_config_json, sort_order)
				 VALUES (@p1, @p2, @p3, @p4, @p5, @p6, @p7, @p8, @p9, @p10, @p11, @p12)`,
				tid, code, fname, ftype, f.RoiX, f.RoiY, f.RoiW, f.RoiH, strings.TrimSpace(f.ExpectedText), f.TotalLength, qrCfg, i+1,
			)
			if err != nil {
				writeErr(w, http.StatusInternalServerError, "保存字段失败: "+err.Error())
				return
			}
		}
		if err := tx.Commit(); err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"status": "ok", "id": tid})

	case http.MethodPut:
		// Quick toggle active status
		if roleLevel(claims.Role) < roleLevel("engineer") {
			writeErr(w, http.StatusForbidden, "权限不足")
			return
		}
		var req struct {
			ID       int  `json:"id"`
			IsActive bool `json:"is_active"`
		}
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil || req.ID <= 0 {
			writeErr(w, http.StatusBadRequest, "参数错误")
			return
		}
		_, err := s.db.Exec(`UPDATE dbo.fai_templates SET is_active=@p1, updated_by=@p2, updated_at=GETDATE() WHERE id=@p3`, req.IsActive, claims.DisplayName, req.ID)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})

	case http.MethodDelete:
		if roleLevel(claims.Role) < roleLevel("engineer") {
			writeErr(w, http.StatusForbidden, "权限不足")
			return
		}
		id, _ := strconv.Atoi(r.URL.Query().Get("id"))
		if id <= 0 {
			writeErr(w, http.StatusBadRequest, "无效模板ID")
			return
		}
		_, err := s.db.Exec(`DELETE FROM dbo.fai_templates WHERE id=@p1`, id)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	}
}

func (s *Server) handleRecords(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	switch r.Method {
	case http.MethodPost:
		if err := r.ParseMultipartForm(16 << 20); err != nil {
			writeErr(w, http.StatusBadRequest, "解析表单失败: "+err.Error())
			return
		}
		clientUUID := strings.TrimSpace(r.FormValue("client_uuid"))
		tplName := strings.TrimSpace(r.FormValue("template_name"))
		if clientUUID == "" || tplName == "" {
			writeErr(w, http.StatusBadRequest, "缺少 client_uuid 或 template_name")
			return
		}
		var existingID int
		if err := s.db.QueryRow(`SELECT id FROM dbo.fai_records_v2 WHERE client_uuid=@p1`, clientUUID).Scan(&existingID); err == nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"status": "ok", "id": existingID, "duplicate": true})
			return
		}

		tplID, _ := strconv.Atoi(r.FormValue("template_id"))
		productModel := strings.TrimSpace(r.FormValue("product_model"))
		checkObject := strings.TrimSpace(r.FormValue("check_object"))
		productionLine := strings.TrimSpace(r.FormValue("production_line"))
		shift := strings.TrimSpace(r.FormValue("shift"))
		operatorName := strings.TrimSpace(r.FormValue("operator_name"))
		if operatorName == "" {
			operatorName = claims.DisplayName
		}
		overallResult := strings.TrimSpace(r.FormValue("overall_result"))
		qrRawValues := r.FormValue("qr_raw_values")
		detailsJSON := r.FormValue("details_json")
		if detailsJSON == "" {
			detailsJSON = "[]"
		}

		inspectTime := time.Now()
		if ts := strings.TrimSpace(r.FormValue("inspect_time")); ts != "" {
			if parsed, err := time.ParseInLocation("2006-01-02 15:04:05", ts, time.Local); err == nil {
				inspectTime = parsed
			}
		}

		relImagePath := ""
		file, header, err := r.FormFile("image")
		if err == nil && file != nil {
			defer file.Close()
			dateDir := inspectTime.Format("2006-01")
			saveDir := filepath.Join(s.cfg.StorageDir, dateDir)
			if err := os.MkdirAll(saveDir, 0755); err == nil {
				ext := filepath.Ext(header.Filename)
				if ext == "" {
					ext = ".jpg"
				}
				fname := fmt.Sprintf("%s_%s%s", inspectTime.Format("20060102_150405"), clientUUID[:minInt(8, len(clientUUID))], ext)
				fullPath := filepath.Join(saveDir, fname)
				if out, err := os.Create(fullPath); err == nil {
					_, _ = io.Copy(out, file)
					out.Close()
					relImagePath = filepath.ToSlash(filepath.Join(dateDir, fname))
				}
			}
		}

		var newID int
		err = s.db.QueryRow(
			`INSERT INTO dbo.fai_records_v2
			(client_uuid, template_id, template_name, product_model, check_object, production_line, shift, operator_name, inspect_time, overall_result, qr_raw_values, details_json, image_path, synced_at)
			OUTPUT INSERTED.id
			VALUES (@p1, @p2, @p3, @p4, @p5, @p6, @p7, @p8, @p9, @p10, @p11, @p12, @p13, GETDATE())`,
			clientUUID, tplID, tplName, productModel, checkObject, productionLine, shift, operatorName, inspectTime, overallResult, qrRawValues, detailsJSON, relImagePath,
		).Scan(&newID)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "写入检验记录失败: "+err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"status": "ok", "id": newID, "image_path": relImagePath})

	case http.MethodGet:
		q := r.URL.Query()
		page, _ := strconv.Atoi(q.Get("page"))
		if page < 1 {
			page = 1
		}
		pageSize, _ := strconv.Atoi(q.Get("page_size"))
		if pageSize < 1 || pageSize > 200 {
			pageSize = 30
		}
		where, args := buildRecordFilter(q, claims)
		var total int
		if err := s.db.QueryRow("SELECT COUNT(1) FROM dbo.fai_records_v2 WHERE "+where, args...).Scan(&total); err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		startRow := (page-1)*pageSize + 1
		endRow := page * pageSize
		dataSQL := fmt.Sprintf(`
			WITH CTE AS (
				SELECT id, client_uuid, template_id, template_name, product_model, check_object,
				       production_line, shift, operator_name, inspect_time, overall_result,
				       qr_raw_values, details_json, image_path, synced_at,
				       ROW_NUMBER() OVER (ORDER BY inspect_time DESC, id DESC) AS rn
				FROM dbo.fai_records_v2 WHERE %s
			)
			SELECT id, client_uuid, template_id, template_name, product_model, check_object,
			       production_line, shift, operator_name, inspect_time, overall_result,
			       qr_raw_values, details_json, image_path, synced_at
			FROM CTE WHERE rn BETWEEN %d AND %d ORDER BY rn`, where, startRow, endRow)

		rows, err := s.db.Query(dataSQL, args...)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, err.Error())
			return
		}
		defer rows.Close()
		items := make([]RecordDTO, 0)
		for rows.Next() {
			var rec RecordDTO
			var it, st time.Time
			if err := rows.Scan(
				&rec.ID, &rec.ClientUUID, &rec.TemplateID, &rec.TemplateName, &rec.ProductModel, &rec.CheckObject,
				&rec.ProductionLine, &rec.Shift, &rec.OperatorName, &it, &rec.OverallResult,
				&rec.QrRawValues, &rec.DetailsJSON, &rec.ImagePath, &st,
			); err == nil {
				rec.InspectTime = it.Format("2006-01-02 15:04:05")
				rec.SyncedAt = st.Format("2006-01-02 15:04:05")
				items = append(items, rec)
			}
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"total": total, "page": page, "items": items})
	}
}

func buildRecordFilter(q map[string][]string, claims *TokenClaims) (string, []interface{}) {
	conds := []string{"1=1"}
	args := make([]interface{}, 0)
	addParam := func(val interface{}) string {
		args = append(args, val)
		return fmt.Sprintf("@p%d", len(args))
	}
	get := func(k string) string {
		if v, ok := q[k]; ok && len(v) > 0 {
			return strings.TrimSpace(v[0])
		}
		return ""
	}
	if v := get("template_name"); v != "" {
		conds = append(conds, "template_name = "+addParam(v))
	}
	if v := get("check_object"); v != "" {
		conds = append(conds, "check_object = "+addParam(v))
	}
	if v := get("production_line"); v != "" {
		conds = append(conds, "production_line LIKE "+addParam("%"+v+"%"))
	}
	if v := get("shift"); v != "" {
		conds = append(conds, "shift = "+addParam(v))
	}
	if v := get("overall_result"); v != "" {
		conds = append(conds, "overall_result = "+addParam(v))
	}
	if v := get("start_date"); v != "" {
		conds = append(conds, "inspect_time >= "+addParam(v+" 00:00:00"))
	}
	if v := get("end_date"); v != "" {
		conds = append(conds, "inspect_time <= "+addParam(v+" 23:59:59"))
	}
	if claims != nil && claims.Role == "operator" {
		conds = append(conds, "operator_name = "+addParam(claims.DisplayName))
	}
	return strings.Join(conds, " AND "), args
}

func (s *Server) handleExportCSV(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	where, args := buildRecordFilter(r.URL.Query(), claims)
	query := "SELECT id, inspect_time, template_name, product_model, check_object, production_line, shift, operator_name, overall_result, qr_raw_values, image_path FROM dbo.fai_records_v2 WHERE " + where + " ORDER BY inspect_time DESC"
	rows, err := s.db.Query(query, args...)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	defer rows.Close()

	w.Header().Set("Content-Type", "text/csv; charset=utf-8")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="FAI_Records_%s.csv"`, time.Now().Format("20060102_150405")))
	_, _ = w.Write([]byte{0xEF, 0xBB, 0xBF})
	cw := csv.NewWriter(w)
	_ = cw.Write([]string{"记录ID", "检验时间", "模板/产品", "型号", "检查对象", "产线", "班次", "检验员", "综合判定", "二维码内容", "照片路径"})
	for rows.Next() {
		var id int
		var it time.Time
		var tn, pm, co, pl, sh, op, ov, qrv, ip string
		if err := rows.Scan(&id, &it, &tn, &pm, &co, &pl, &sh, &op, &ov, &qrv, &ip); err == nil {
			_ = cw.Write([]string{strconv.Itoa(id), it.Format("2006-01-02 15:04:05"), tn, pm, co, pl, sh, op, ov, qrv, ip})
		}
	}
	cw.Flush()
}

func (s *Server) handleServeImage(w http.ResponseWriter, r *http.Request) {
	rel := strings.TrimPrefix(r.URL.Path, "/uploads/")
	clean := filepath.Clean(filepath.FromSlash(rel))
	if strings.Contains(clean, "..") {
		http.NotFound(w, r)
		return
	}
	http.ServeFile(w, r, filepath.Join(s.cfg.StorageDir, clean))
}

func minInt(a, b int) int {
	if a < b {
		return a
	}
	return b
}

func (s *Server) apkFilePath() string {
	return filepath.Join(s.cfg.StorageDir, "apk", "fai-app.apk")
}

func (s *Server) handleDownloadAPK(w http.ResponseWriter, r *http.Request) {
	p := s.apkFilePath()
	if _, err := os.Stat(p); os.IsNotExist(err) {
		http.Error(w, "服务器尚未上传手机端 APK 安装包，请管理员在后台上传或将 fai-app.apk 放入 uploads/apk/ 目录", http.StatusNotFound)
		return
	}
	w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	w.Header().Set("Content-Disposition", `attachment; filename="FAI_Inspection_v2.apk"`)
	http.ServeFile(w, r, p)
}

func (s *Server) handleUploadAPK(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	if roleLevel(claims.Role) < roleLevel("engineer") {
		writeErr(w, http.StatusForbidden, "仅工程师或管理员可上传安装包")
		return
	}
	if err := r.ParseMultipartForm(128 << 20); err != nil {
		writeErr(w, http.StatusBadRequest, "解析安装包失败: "+err.Error())
		return
	}
	file, _, err := r.FormFile("apk")
	if err != nil || file == nil {
		writeErr(w, http.StatusBadRequest, "未选择 APK 文件")
		return
	}
	defer file.Close()
	dir := filepath.Join(s.cfg.StorageDir, "apk")
	_ = os.MkdirAll(dir, 0755)
	out, err := os.Create(s.apkFilePath())
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "保存 APK 失败")
		return
	}
	defer out.Close()
	_, _ = io.Copy(out, file)
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok", "download_url": "/download/app.apk"})
}
