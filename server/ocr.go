package main

import (
	"bufio"
	"encoding/json"
	"image"
	_ "image/jpeg"
	_ "image/png"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
)

type AutoOcrItem struct {
	Text string  `json:"text"`
	RoiX float64 `json:"roi_x"`
	RoiY float64 `json:"roi_y"`
	RoiW float64 `json:"roi_w"`
	RoiH float64 `json:"roi_h"`
}

func (s *Server) handleAutoOcr(w http.ResponseWriter, r *http.Request, claims *TokenClaims) {
	if roleLevel(claims.Role) < roleLevel("engineer") {
		writeErr(w, http.StatusForbidden, "仅工艺工程师或管理员可使用自动识别")
		return
	}
	var req struct {
		RefImagePath string `json:"ref_image_path"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil || strings.TrimSpace(req.RefImagePath) == "" {
		writeErr(w, http.StatusBadRequest, "请先上传参考图")
		return
	}
	clean := filepath.Clean(filepath.FromSlash(req.RefImagePath))
	if strings.Contains(clean, "..") {
		writeErr(w, http.StatusBadRequest, "无效图片路径")
		return
	}
	fullPath := filepath.Join(s.cfg.StorageDir, clean)
	if _, err := os.Stat(fullPath); os.IsNotExist(err) {
		writeErr(w, http.StatusNotFound, "参考图文件不存在")
		return
	}

	tessBin := strings.TrimSpace(s.cfg.TesseractPath)
	if tessBin == "" {
		// Check common local locations
		candidates := []string{
			filepath.Join(filepath.Dir(s.cfg.StorageDir), "tesseract", "tesseract.exe"),
			`C:\Program Files\Tesseract-OCR\tesseract.exe`,
			`C:\Program Files (x86)\Tesseract-OCR\tesseract.exe`,
		}
		for _, c := range candidates {
			if _, err := os.Stat(c); err == nil {
				tessBin = c
				break
			}
		}
	}
	if tessBin == "" {
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"available": false,
			"message":   "服务器未安装本机 Tesseract OCR：你可以直接在手机端点击“样图OCR自动标框建模板”一键推送带编号的参考图和全部识别结果到电脑端，或在图上直接鼠标画框。",
			"items":     []AutoOcrItem{},
		})
		return
	}

	// Read image dimensions for normalization
	imgFile, err := os.Open(fullPath)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "无法读取图片")
		return
	}
	imgCfg, _, err := image.DecodeConfig(imgFile)
	imgFile.Close()
	if err != nil || imgCfg.Width <= 0 || imgCfg.Height <= 0 {
		writeErr(w, http.StatusInternalServerError, "无法解析图片尺寸")
		return
	}

	cmd := exec.Command(tessBin, fullPath, "stdout", "-l", "chi_sim+eng", "--psm", "6", "tsv")
	out, err := cmd.Output()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"available": false,
			"message":   "本机 OCR 调用失败: " + err.Error(),
			"items":     []AutoOcrItem{},
		})
		return
	}

	// Group TSV words into lines by (block_num, par_num, line_num)
	type lineAcc struct {
		texts                  []string
		minX, minY, maxX, maxY int
	}
	lineOrder := make([]string, 0)
	lineMap := make(map[string]*lineAcc)

	sc := bufio.NewScanner(strings.NewReader(string(out)))
	first := true
	for sc.Scan() {
		if first {
			first = false
			continue
		}
		cols := strings.Split(sc.Text(), "\t")
		if len(cols) < 12 {
			continue
		}
		txt := strings.TrimSpace(cols[11])
		if txt == "" {
			continue
		}
		key := cols[2] + "_" + cols[3] + "_" + cols[4]
		left, _ := strconv.Atoi(cols[6])
		top, _ := strconv.Atoi(cols[7])
		width, _ := strconv.Atoi(cols[8])
		height, _ := strconv.Atoi(cols[9])
		acc, ok := lineMap[key]
		if !ok {
			acc = &lineAcc{minX: left, minY: top, maxX: left + width, maxY: top + height}
			lineMap[key] = acc
			lineOrder = append(lineOrder, key)
		} else {
			if left < acc.minX {
				acc.minX = left
			}
			if top < acc.minY {
				acc.minY = top
			}
			if left+width > acc.maxX {
				acc.maxX = left + width
			}
			if top+height > acc.maxY {
				acc.maxY = top + height
			}
		}
		acc.texts = append(acc.texts, txt)
	}

	items := make([]AutoOcrItem, 0, len(lineOrder))
	iw := float64(imgCfg.Width)
	ih := float64(imgCfg.Height)
	for _, k := range lineOrder {
		acc := lineMap[k]
		joined := strings.TrimSpace(strings.Join(acc.texts, ""))
		if joined == "" {
			continue
		}
		items = append(items, AutoOcrItem{
			Text: joined,
			RoiX: float64(acc.minX) / iw,
			RoiY: float64(acc.minY) / ih,
			RoiW: float64(acc.maxX-acc.minX) / iw,
			RoiH: float64(acc.maxY-acc.minY) / ih,
		})
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{
		"available": true,
		"message":   "识别成功",
		"items":     items,
	})
}
