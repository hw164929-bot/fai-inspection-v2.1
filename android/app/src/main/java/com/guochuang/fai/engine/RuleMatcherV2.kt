package com.guochuang.fai.engine

import com.google.gson.Gson
import com.guochuang.fai.data.local.TemplateFieldEntity
import com.guochuang.fai.data.model.CheckItemResult
import com.guochuang.fai.data.model.MatchSummary
import com.guochuang.fai.data.model.QrRuleConfig

object RuleMatcherV2 {
    private val gson = Gson()
    // GB/T 34014 年份码表 (2011=1 .. 2019=9, 2020=A .. 2039=W, 跳过I/O/Q)
    private val gbYearChars = "123456789ABCDEFGHJKLMNPRSTVWXY"
    private val gbMonthChars = "123456789ABC"
    private val gbDayChars = "123456789ABCDEFGHJKLMNPRSTVWXY0"

    fun decodeGb3Date(code3: String): String? {
        if (code3.length != 3) return null
        val yIdx = gbYearChars.indexOf(code3[0].uppercaseChar())
        val mIdx = gbMonthChars.indexOf(code3[1].uppercaseChar())
        val dIdx = gbDayChars.indexOf(code3[2].uppercaseChar())
        if (yIdx < 0 || mIdx < 0 || dIdx < 0 || dIdx > 30) return null
        val year = 2011 + yIdx
        val month = mIdx + 1
        val day = dIdx + 1
        return String.format("%04d%02d%02d", year, month, day)
    }

    fun isValidGb24Code(code: String): Boolean {
        if (code.length != 24) return false
        if (!code.matches(Regex("^[0-9A-Z]{24}$"))) return false
        return decodeGb3Date(code.substring(14, 17)) != null
    }

    fun evaluate(fields: List<TemplateFieldEntity>, ocrLines: List<String>, qrCodes: List<String>): MatchSummary {
        val normalizedOcr = ocrLines.map { it.trim() }
        val compactOcr = ocrLines.map { it.replace("\\s+".toRegex(), "") }
        val matchedByCode = mutableMapOf<String, String>()
        val results = mutableListOf<CheckItemResult>()

        // Pass 1: fixed & variable fields first so binding fields can reference them
        val nonBinding = fields.filter { it.fieldType != "binding" }
        val binding = fields.filter { it.fieldType == "binding" }

        for (f in nonBinding) {
            val exp = f.expectedText.trim()
            val expCompact = exp.replace("\\s+".toRegex(), "")
            if (f.fieldType == "fixed") {
                val exact = normalizedOcr.firstOrNull { it == exp }
                    ?: compactOcr.firstOrNull { it == expCompact }
                    ?: normalizedOcr.firstOrNull { it.contains(exp) && it.length == exp.length }
                if (exact != null) {
                    matchedByCode[f.fieldCode] = exact
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "固定内容项", exp, exp.length, exact, true, "完全一致"))
                } else {
                    val partial = normalizedOcr.firstOrNull { exp.isNotEmpty() && (it.contains(exp) || exp.contains(it)) } ?: ""
                    val reason = if (partial.isEmpty()) "未识别到标准文本「$exp」" else "文字不完全一致(识别为「$partial」)"
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "固定内容项", exp, exp.length, partial, false, reason))
                }
            } else {
                // variable: 1. 固定前缀完全匹配  2. 整体长度等于设定值
                val hit = normalizedOcr.firstOrNull { it.startsWith(exp) }
                    ?: compactOcr.firstOrNull { it.startsWith(expCompact) }
                if (hit == null) {
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "可变规则项", exp, f.totalLength, "", false, "未找到以固定前缀「$exp」开头的内容"))
                } else {
                    matchedByCode[f.fieldCode] = hit
                    val lenOk = f.totalLength <= 0 || hit.length == f.totalLength
                    val reason = if (lenOk) "前缀与长度校验通过" else "总长度不符(实际${hit.length}位，标准${f.totalLength}位)"
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "可变规则项", exp, f.totalLength, hit, lenOk, reason))
                }
            }
        }

        // Pass 2: binding / QR fields (24位国标码 or 非国标自定义码)
        for (f in binding) {
            val cfg = try {
                gson.fromJson(f.qrConfigJson, QrRuleConfig::class.java) ?: QrRuleConfig()
            } catch (_: Exception) {
                QrRuleConfig()
            }
            val prefix = f.expectedText.trim()
            val qr = if (prefix.isNotEmpty()) {
                qrCodes.firstOrNull { it.startsWith(prefix) } ?: qrCodes.firstOrNull()
            } else {
                qrCodes.firstOrNull()
            }

            if (qr.isNullOrEmpty()) {
                results.add(CheckItemResult(f.fieldCode, f.fieldName, "二维码/关联项", prefix, f.totalLength, "", false, "异常：未识别到二维码"))
                continue
            }

            if (cfg.qrCategory == "gb_24") {
                if (!isValidGb24Code(qr)) {
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "24位国标码", prefix, 24, qr, false, "异常：内容不是合法的24位锂电池国源码(当前${qr.length}位)"))
                    continue
                }
                if (prefix.isNotEmpty() && !qr.startsWith(prefix)) {
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "24位国标码", prefix, 24, qr, false, "国源码前缀不符(期望$prefix)"))
                    continue
                }
                val qrDate = decodeGb3Date(qr.substring(14, 17)) ?: ""
                val qrSeqNum = qr.substring(17, 24).trimStart('0').ifEmpty { "0" }
                val bindCode = cfg.bindTargetCode.trim()
                if (bindCode.isEmpty()) {
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "24位国标码", prefix, 24, qr, true, "合法24位国源码(日期$qrDate，流水$qrSeqNum)"))
                } else {
                    val targetVal = matchedByCode[bindCode] ?: ""
                    if (targetVal.isEmpty()) {
                        results.add(CheckItemResult(f.fieldCode, f.fieldName, "24位国标码关联", prefix, 24, qr, false, "关联字段[$bindCode]未识别到，无法比对一致性"))
                    } else if (cfg.matchPlainExact) {
                        val same = targetVal == qr
                        results.add(CheckItemResult(f.fieldCode, f.fieldName, "24位国标码关联", prefix, 24, qr, same, if (same) "二维码与明文[$bindCode]完全一致" else "二维码与明文[$bindCode]($targetVal)不一致"))
                    } else {
                        val dStart = (cfg.serialDateStart - 1).coerceAtLeast(0)
                        val dEnd = (dStart + cfg.serialDateLen).coerceAtMost(targetVal.length)
                        val sStart = (cfg.serialSeqStart - 1).coerceAtLeast(0)
                        val sEnd = (sStart + cfg.serialSeqLen).coerceAtMost(targetVal.length)
                        val serialDate = if (dEnd > dStart) targetVal.substring(dStart, dEnd).replace(".", "").replace("-", "") else ""
                        val serialSeqNum = if (sEnd > sStart) targetVal.substring(sStart, sEnd).trimStart('0').ifEmpty { "0" } else ""
                        val dateOk = serialDate == qrDate
                        val seqOk = serialSeqNum == qrSeqNum
                        val ok = dateOk && seqOk
                        val reason = when {
                            !dateOk -> "日期不一致：序号[$bindCode]为$serialDate，国源码解码为$qrDate"
                            !seqOk -> "流水号不一致：序号[$bindCode]为$serialSeqNum，国源码为$qrSeqNum"
                            else -> "国源码与[$bindCode]日期($qrDate)及流水号($qrSeqNum)完全一致"
                        }
                        results.add(CheckItemResult(f.fieldCode, f.fieldName, "24位国标码关联", prefix, 24, qr, ok, reason))
                    }
                }
            } else {
                // 非国标自定义二维码
                val prefixOk = prefix.isEmpty() || qr.startsWith(prefix)
                val lenOk = f.totalLength <= 0 || qr.length == f.totalLength
                if (!prefixOk || !lenOk) {
                    val reason = if (!prefixOk) "前缀不符(期望$prefix)" else "长度不符(实际${qr.length}位，标准${f.totalLength}位)"
                    results.add(CheckItemResult(f.fieldCode, f.fieldName, "非国标自定义码", prefix, f.totalLength, qr, false, reason))
                    continue
                }
                // Optional date rule
                var dateOk = true
                var dateNote = ""
                if (cfg.customDateFormat.isNotEmpty() && cfg.customDateStart > 0) {
                    val startIdx = cfg.customDateStart - 1
                    val fmtLen = when (cfg.customDateFormat) {
                        "YYYYMMDD" -> 8
                        "YYMMDD" -> 6
                        "YYYY.MM.DD" -> 10
                        "GB3" -> 3
                        else -> 0
                    }
                    if (fmtLen > 0 && startIdx + fmtLen <= qr.length) {
                        val sub = qr.substring(startIdx, startIdx + fmtLen)
                        val parsed = when (cfg.customDateFormat) {
                            "GB3" -> decodeGb3Date(sub)
                            "YYYYMMDD" -> if (sub.matches(Regex("^\\d{8}$"))) sub else null
                            "YYMMDD" -> if (sub.matches(Regex("^\\d{6}$"))) "20$sub" else null
                            "YYYY.MM.DD" -> if (sub.matches(Regex("^\\d{4}\\.\\d{2}\\.\\d{2}$"))) sub.replace(".", "") else null
                            else -> null
                        }
                        if (parsed == null) {
                            dateOk = false
                            dateNote = "自定义日期段($sub)不符合${cfg.customDateFormat}格式"
                        } else {
                            dateNote = "日期$parsed"
                            val bindCode = cfg.bindTargetCode.trim()
                            val targetVal = matchedByCode[bindCode] ?: ""
                            if (bindCode.isNotEmpty() && targetVal.isNotEmpty()) {
                                val dStart = (cfg.serialDateStart - 1).coerceAtLeast(0)
                                val dEnd = (dStart + cfg.serialDateLen).coerceAtMost(targetVal.length)
                                val serialDate = if (dEnd > dStart) targetVal.substring(dStart, dEnd).replace(".", "").replace("-", "") else ""
                                if (serialDate.isNotEmpty() && serialDate != parsed) {
                                    dateOk = false
                                    dateNote = "日期不一致：关联[$bindCode]为$serialDate，二维码为$parsed"
                                }
                            }
                        }
                    } else {
                        dateOk = false
                        dateNote = "二维码长度不足以截取日期段"
                    }
                }
                results.add(CheckItemResult(f.fieldCode, f.fieldName, "非国标自定义码", prefix, f.totalLength, qr, dateOk, if (dateOk) "校验通过($dateNote)" else dateNote))
            }
        }

        val overall = if (results.isNotEmpty() && results.all { it.passed }) "OK" else "NG"
        return MatchSummary(overall, results)
    }
}
