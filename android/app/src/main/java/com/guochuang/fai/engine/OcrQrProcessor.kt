package com.guochuang.fai.engine

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.tasks.await

data class OcrBoxItem(
    val text: String,
    val isQr: Boolean,
    val roiX: Double,
    val roiY: Double,
    val roiW: Double,
    val roiH: Double
)

data class OcrQrOutput(
    val ocrLines: List<String>,
    val qrCodes: List<String>,
    val boxes: List<OcrBoxItem> = emptyList()
)

object OcrQrProcessor {
    private val textRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val barcodeScanner by lazy {
        BarcodeScanning.getClient()
    }

    suspend fun process(bitmap: Bitmap): OcrQrOutput {
        val bw = bitmap.width.coerceAtLeast(1).toDouble()
        val bh = bitmap.height.coerceAtLeast(1).toDouble()
        val input = InputImage.fromBitmap(bitmap, 0)
        val textResult = textRecognizer.process(input).await()
        val lines = mutableListOf<String>()
        val boxes = mutableListOf<OcrBoxItem>()
        for (block in textResult.textBlocks) {
            for (line in block.lines) {
                val cleaned = line.text.trim()
                if (cleaned.isNotEmpty()) {
                    lines.add(cleaned)
                    val r = line.boundingBox
                    if (r != null) {
                        boxes.add(
                            OcrBoxItem(
                                text = cleaned,
                                isQr = false,
                                roiX = (r.left / bw).coerceIn(0.0, 1.0),
                                roiY = (r.top / bh).coerceIn(0.0, 1.0),
                                roiW = (r.width() / bw).coerceIn(0.0, 1.0),
                                roiH = (r.height() / bh).coerceIn(0.0, 1.0)
                            )
                        )
                    } else {
                        boxes.add(OcrBoxItem(cleaned, false, 0.0, 0.0, 0.0, 0.0))
                    }
                }
            }
        }
        val barcodes = barcodeScanner.process(input).await()
        val qrList = mutableListOf<String>()
        for (bc in barcodes) {
            val raw = bc.rawValue?.trim() ?: continue
            if (raw.isNotEmpty() && !qrList.contains(raw)) {
                qrList.add(raw)
                val r = bc.boundingBox
                if (r != null) {
                    boxes.add(
                        OcrBoxItem(
                            text = raw,
                            isQr = true,
                            roiX = (r.left / bw).coerceIn(0.0, 1.0),
                            roiY = (r.top / bh).coerceIn(0.0, 1.0),
                            roiW = (r.width() / bw).coerceIn(0.0, 1.0),
                            roiH = (r.height() / bh).coerceIn(0.0, 1.0)
                        )
                    )
                } else {
                    boxes.add(OcrBoxItem(raw, true, 0.0, 0.0, 0.0, 0.0))
                }
            }
        }
        return OcrQrOutput(ocrLines = lines, qrCodes = qrList, boxes = boxes)
    }
}
