package com.pureai.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Xml
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal data class AiDocParseResult(
    val label: String = "文件",
    val content: String = "",
    val note: String = "",
    val error: String? = null,
)

internal const val AI_DOC_MAX_BYTES = 25L * 1024L * 1024L

private const val AI_PDF_TEXT_PAGE_LIMIT = 80
private const val AI_PDF_OCR_PAGE_LIMIT = 12
private const val AI_XLSX_MAX_SHEETS = 12
private const val AI_XLSX_MAX_ROWS = 1200
private const val AI_XLSX_MAX_COLS = 40
private const val AI_SHARED_STRINGS_LIMIT = 80_000

internal fun parseAiDocument(
    ctx: Context,
    uri: Uri,
    name: String,
    mime: String,
    size: Long,
    charLimit: Int = 40_000,
): AiDocParseResult {
    if (size > AI_DOC_MAX_BYTES) {
        return AiDocParseResult(error = "文件「$name」超过 25MB，请压缩或拆分后再上传。")
    }
    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
    val m = mime.lowercase(Locale.US)
    val limit = charLimit.coerceAtLeast(4_000)
    return try {
        when {
            ext == "pdf" || m.contains("pdf") -> {
                val tmp = copyUriToTemp(ctx, uri, "pdf")
                    ?: return AiDocParseResult(error = "无法读取文件「$name」")
                try {
                    parsePdf(ctx, tmp, name, limit)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            ext == "xlsx" || ext == "xlsm" ||
                m == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ||
                m == "application/vnd.ms-excel.sheet.macroenabled.12" -> {
                val tmp = copyUriToTemp(ctx, uri, "xlsx")
                    ?: return AiDocParseResult(error = "无法读取文件「$name」")
                try {
                    parseXlsx(tmp, name, limit)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            ext == "docx" ||
                m == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> {
                val tmp = copyUriToTemp(ctx, uri, "docx")
                    ?: return AiDocParseResult(error = "无法读取文件「$name」")
                try {
                    parseDocx(tmp, name, limit)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            ext == "pptx" ||
                m == "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> {
                val tmp = copyUriToTemp(ctx, uri, "pptx")
                    ?: return AiDocParseResult(error = "无法读取文件「$name」")
                try {
                    parsePptx(tmp, name, limit)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            ext in setOf("xls", "xlsb") || m == "application/vnd.ms-excel" -> AiDocParseResult(
                error = "旧版 Excel（.xls / .xlsb）暂不支持直接解析，请用 Excel / WPS 另存为 .xlsx 或 PDF 后重新上传。",
            )
            ext == "doc" || m == "application/msword" -> AiDocParseResult(
                error = "旧版 Word（.doc）暂不支持直接解析，请另存为 .docx 或 PDF 后重新上传。",
            )
            ext == "ppt" || m == "application/vnd.ms-powerpoint" -> AiDocParseResult(
                error = "旧版 PPT（.ppt）暂不支持直接解析，请另存为 .pptx 或 PDF 后重新上传。",
            )
            ext == "epub" || m == "application/epub+zip" -> {
                val tmp = copyUriToTemp(ctx, uri, "epub")
                    ?: return AiDocParseResult(error = "无法读取文件「$name」")
                try {
                    parseEpub(tmp, name, limit)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            ext in setOf("odt", "ods", "odp") || m.startsWith("application/vnd.oasis.opendocument.") -> {
                val tmp = copyUriToTemp(ctx, uri, ext)
                    ?: return AiDocParseResult(error = "无法读取文件「$name」")
                try {
                    parseOdf(tmp, name, ext, limit)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            ext == "rtf" || m == "application/rtf" -> AiDocParseResult(
                error = "暂不支持直接解析 .rtf 富文本，请另存为 PDF / .docx / .txt 后重新上传。",
            )
            else -> AiDocParseResult(
                error = "暂不支持直接解析「$name」。支持 PDF、Excel(.xlsx)、Word(.docx)、PPT(.pptx)、EPUB/ODT/ODS/ODP、音频与 TXT/CSV/代码等文本文件；也可以截图后作为图片发送。",
            )
        }
    } catch (e: IllegalArgumentException) {
        AiDocParseResult(error = e.message ?: "无法读取文件「$name」")
    } catch (e: Exception) {
        AiDocParseResult(error = "解析「$name」失败：${e.message?.take(120) ?: "文件可能已损坏或格式不标准"}")
    }
}

private fun parsePdf(ctx: Context, file: File, name: String, limit: Int): AiDocParseResult {
    var totalPages = 0
    val extract = runCatching {
        PDDocument.load(file).use { doc ->
            totalPages = doc.numberOfPages
            val sb = StringBuilder()
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            val pageCount = minOf(totalPages, AI_PDF_TEXT_PAGE_LIMIT)
            var truncated = totalPages > pageCount
            for (p in 1..pageCount) {
                if (sb.length >= limit) {
                    truncated = true
                    break
                }
                stripper.startPage = p
                stripper.endPage = p
                val pageText = runCatching { stripper.getText(doc) }.getOrNull().orEmpty().trim()
                if (pageText.isNotEmpty()) {
                    sb.append("—— 第 ").append(p).append(" 页 ——\n").append(pageText).append("\n\n")
                }
            }
            if (sb.length > limit) truncated = true
            Triple(sb.toString().trim(), truncated, pageCount)
        }
    }
    if (extract.isFailure) {
        val e = extract.exceptionOrNull()
        if (e is InvalidPasswordException) {
            return AiDocParseResult(error = "PDF「$name」已设置密码，无法读取；请先解除密码后再上传。")
        }
    }
    val rawText = extract.getOrNull()?.first.orEmpty()
    val totalTruncated = extract.getOrNull()?.second ?: false
    val readPages = extract.getOrNull()?.third ?: 0

    if (rawText.length >= 24) {
        val text = rawText.take(limit).trim()
        val notes = ArrayList<String>()
        if (totalPages > readPages) notes.add("共 $totalPages 页，仅解析前 $readPages 页")
        if (totalTruncated || rawText.length > limit) notes.add("内容较长，已截取前 ${text.length} 个字符")
        return AiDocParseResult(label = "PDF 文本", content = text, note = notes.joinToString("；"))
    }

    val ocr = renderPdfOcr(file, limit)
    val ocrText = ocr.first.trim()
    if (ocrText.isNotBlank()) {
        val text = ocrText.take(limit).trim()
        val notes = ArrayList<String>()
        notes.add("扫描件通过本机 OCR 识别，排版/表格/公式可能不精确")
        if (ocr.second) notes.add("仅识别部分页或内容较长，已截取前 ${text.length} 个字符")
        return AiDocParseResult(label = "PDF 扫描 OCR 文字", content = text, note = notes.joinToString("；"))
    }
    return AiDocParseResult(
        error = "未能从 PDF「$name」提取到文字（可能是纯图片扫描件且本地 OCR 未识别出内容）。" +
            "可以改用支持识图的模型重新上传，或先转成清晰图片/可复制文字的 PDF 后再试。",
    )
}

private fun renderPdfOcr(file: File, charLimit: Int): Pair<String, Boolean> {
    val recognizer = runCatching {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }.getOrNull() ?: return "" to false
    try {
        val sb = StringBuilder()
        var truncated = false
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                if (total > AI_PDF_OCR_PAGE_LIMIT) truncated = true
                val pageCount = minOf(total, AI_PDF_OCR_PAGE_LIMIT)
                for (i in 0 until pageCount) {
                    if (sb.length >= charLimit) {
                        truncated = true
                        break
                    }
                    val bmp: Bitmap = synchronized(renderer) {
                        renderer.openPage(i).use { page ->
                            val w = 1400
                            val h = (w.toLong() * page.height / page.width).toInt().coerceAtLeast(1)
                            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            b.eraseColor(Color.WHITE)
                            val matrix = Matrix()
                            matrix.setScale(w.toFloat() / page.width, h.toFloat() / page.height)
                            page.render(b, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            b
                        }
                    }
                    try {
                        val result = Tasks.await(
                            recognizer.process(InputImage.fromBitmap(bmp, 0)),
                        )
                        val pageText = result.textBlocks.joinToString("\n") { block ->
                            block.lines.joinToString("\n") { it.text }
                        }.trim()
                        if (pageText.isNotEmpty()) {
                            appendPdfPage(sb, i + 1, pageText)
                        }
                    } finally {
                        runCatching { bmp.recycle() }
                    }
                }
            }
        }
        return sb.toString() to truncated
    } catch (_: Exception) {
        return "" to false
    } finally {
        runCatching { recognizer.close() }
    }
}

private data class XlsxSheet(val name: String, val path: String)
private data class SheetText(val text: String, val truncated: Boolean)

private fun parseXlsx(file: File, name: String, limit: Int): AiDocParseResult {
    val zip = try {
        ZipFile(file)
    } catch (_: Exception) {
        return AiDocParseResult(
            error = "无法解析 Excel「$name」：文件可能已损坏或不是标准 .xlsx（旧版 .xls 请另存为 .xlsx 或 PDF）。",
        )
    }
    zip.use { z ->
        val shared = readSharedStrings(z)
        val sheets = readXlsxSheets(z)
        if (sheets.isEmpty()) {
            return AiDocParseResult(error = "Excel「$name」里没有找到工作表。")
        }
        val sb = StringBuilder()
        var usedSheets = 0
        var truncated = false
        for ((index, sheet) in sheets.withIndex()) {
            if (index >= AI_XLSX_MAX_SHEETS) {
                truncated = true
                break
            }
            if (sb.length >= limit) {
                truncated = true
                break
            }
            val entry = z.getEntry(sheet.path) ?: continue
            val header = "【工作表：${sheet.name}】"
            val budget = (limit - sb.length - header.length - 2).coerceAtLeast(200)
            val parsed = parseWorksheet(z, entry, shared, budget)
            if (parsed.text.isBlank()) {
                if (parsed.truncated) truncated = true
                continue
            }
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append(header).append('\n').append(parsed.text)
            usedSheets++
            if (parsed.truncated) truncated = true
        }
        if (sb.isBlank()) {
            return AiDocParseResult(error = "Excel「$name」中没有读取到可显示的单元格内容（可能为空表或全部为图片/图表）。")
        }
        var content = sb.toString().trim()
        if (content.length > limit) {
            content = content.take(limit).trimEnd()
            truncated = true
        }
        val notes = ArrayList<String>()
        notes.add("已将表格按工作表转为文本；公式显示的是缓存结果，日期/百分比可能为原始数值")
        if (sheets.size > AI_XLSX_MAX_SHEETS) notes.add("工作簿共 ${sheets.size} 个工作表，仅解析前 $AI_XLSX_MAX_SHEETS 个")
        if (truncated) notes.add("内容较长，仅解析前 ${content.length} 个字符")
        val label = if (usedSheets == sheets.size) {
            "Excel 表格（${sheets.size} 个工作表）"
        } else {
            "Excel 表格（已读取 $usedSheets / ${sheets.size} 个工作表）"
        }
        return AiDocParseResult(
            label = label,
            content = content,
            note = notes.joinToString("；"),
        )
    }
}

private fun readSharedStrings(zip: ZipFile): List<String> {
    val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
    val out = ArrayList<String>()
    try {
        zip.getInputStream(entry).use { input ->
            val parser = openXml(input)
            var event = parser.eventType
            val sb = StringBuilder()
            var inSi = false
            var inT = false
            while (event != XmlPullParser.END_DOCUMENT && out.size < AI_SHARED_STRINGS_LIMIT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "si" -> {
                            sb.setLength(0)
                            inSi = true
                        }
                        "t" -> if (inSi) inT = true
                    }
                    XmlPullParser.TEXT -> if (inSi && inT) sb.append(parser.text ?: "")
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "t" -> inT = false
                        "si" -> if (inSi) {
                            out.add(sb.toString())
                            inSi = false
                        }
                    }
                }
                event = parser.next()
            }
        }
    } catch (_: Exception) {
        return emptyList()
    }
    return out
}

private fun readXlsxSheets(zip: ZipFile): List<XlsxSheet> {
    val ordered = ArrayList<Pair<String, String>>()
    runCatching {
        zip.getEntry("xl/workbook.xml")?.let { entry ->
            zip.getInputStream(entry).use { input ->
                val parser = openXml(input)
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                        var nm = ""
                        var rid = ""
                        for (i in 0 until parser.attributeCount) {
                            val an = parser.getAttributeName(i).lowercase(Locale.US)
                            val av = parser.getAttributeValue(i).orEmpty()
                            if (an == "name") nm = av
                            else if (an == "id" || an.endsWith(":id")) rid = av
                        }
                        if (nm.isNotBlank() || rid.isNotBlank()) ordered.add(nm to rid)
                    }
                    event = parser.next()
                }
            }
        }
    }
    val rels = HashMap<String, String>()
    runCatching {
        zip.getEntry("xl/_rels/workbook.xml.rels")?.let { entry ->
            zip.getInputStream(entry).use { input ->
                val parser = openXml(input)
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                        var id = ""
                        var target = ""
                        for (i in 0 until parser.attributeCount) {
                            when (parser.getAttributeName(i).lowercase(Locale.US)) {
                                "id" -> id = parser.getAttributeValue(i).orEmpty()
                                "target" -> target = parser.getAttributeValue(i).orEmpty()
                            }
                        }
                        if (id.isNotBlank() && target.isNotBlank()) rels[id] = target
                    }
                    event = parser.next()
                }
            }
        }
    }
    val out = ArrayList<XlsxSheet>()
    ordered.forEachIndexed { idx, pair ->
        val nm = pair.first
        val rid = pair.second
        val target = rels[rid] ?: return@forEachIndexed
        val path = resolveZipPath("xl/", target)
        if (zip.getEntry(path) != null) {
            out.add(XlsxSheet(nm.ifBlank { "Sheet${idx + 1}" }, path))
        }
    }
    if (out.isNotEmpty()) return out

    val discovered = ArrayList<String>()
    val en = zip.entries()
    while (en.hasMoreElements()) {
        val n = en.nextElement().name
        if (n.matches(Regex("""xl/worksheets/sheet\d+\.xml"""))) discovered.add(n)
    }
    discovered.sortBy { path ->
        Regex("""sheet(\d+)\.xml$""").find(path)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }
    discovered.forEachIndexed { i, path -> out.add(XlsxSheet("Sheet${i + 1}", path)) }
    return out
}

private fun parseWorksheet(
    zip: ZipFile,
    entry: ZipEntry,
    shared: List<String>,
    budget: Int,
): SheetText {
    if (budget <= 0) return SheetText("", true)
    val sb = StringBuilder()
    var truncated = false
    try {
        zip.getInputStream(entry).use { input ->
            val parser = openXml(input)
            var event = parser.eventType
            var cells = HashMap<Int, String>()
            var maxCol = -1
            var colCursor = 0
            var rowCount = 0
            var cellType = ""
            var cellCol = -1
            var cellValue: StringBuilder? = null
            var cellInline: StringBuilder? = null
            var inV = false
            var inT = false
            var inIs = false
            var rowHasContent = false

            fun flushCell() {
                val v = cellValue?.toString()?.trim().orEmpty()
                val inline = cellInline?.toString().orEmpty()
                val value = when (cellType) {
                    "s" -> v.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "inlineStr" -> inline
                    "str" -> v
                    "b" -> if (v == "1") "TRUE" else if (v == "0") "FALSE" else v
                    else -> if (v.isNotEmpty()) v else inline
                }
                val c = if (cellCol >= 0) cellCol else colCursor
                if (value.isNotBlank()) {
                    if (c in 0 until AI_XLSX_MAX_COLS) {
                        cells[c] = value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                        if (c > maxCol) maxCol = c
                        rowHasContent = true
                    } else {
                        truncated = true
                    }
                }
                colCursor = if (cellCol >= 0) cellCol + 1 else colCursor + 1
                cellType = ""
                cellCol = -1
                cellValue = null
                cellInline = null
                inV = false
                inT = false
                inIs = false
            }

            var stop = false
            while (!stop && event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "row" -> {
                            rowCount++
                            if (rowCount > AI_XLSX_MAX_ROWS) {
                                truncated = true
                                stop = true
                            } else {
                                cells = HashMap()
                                maxCol = -1
                                colCursor = 0
                                rowHasContent = false
                            }
                        }
                        "c" -> {
                            cellType = ""
                            cellCol = -1
                            cellValue = StringBuilder()
                            cellInline = null
                            inV = false
                            inT = false
                            inIs = false
                            for (i in 0 until parser.attributeCount) {
                                when (parser.getAttributeName(i)) {
                                    "r" -> cellCol = xlsxColIndex(parser.getAttributeValue(i).orEmpty())
                                    "t" -> cellType = parser.getAttributeValue(i).orEmpty()
                                }
                            }
                        }
                        "v" -> if (cellValue != null) inV = true
                        "is" -> {
                            inIs = true
                            if (cellInline == null) cellInline = StringBuilder()
                        }
                        "t" -> if (inIs && cellInline != null) inT = true
                    }
                    XmlPullParser.TEXT -> {
                        val txt = parser.text ?: ""
                        if (inV) cellValue?.append(txt)
                        if (inT) cellInline?.append(txt)
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "is" -> inIs = false
                        "c" -> flushCell()
                        "row" -> {
                            if (rowHasContent && maxCol >= 0) {
                                if (sb.isNotEmpty()) sb.append('\n')
                                for (c in 0..maxCol) {
                                    if (c > 0) sb.append('\t')
                                    sb.append(cells[c].orEmpty())
                                }
                                if (sb.length >= budget) {
                                    truncated = true
                                    stop = true
                                }
                            }
                        }
                    }
                }
                if (!stop) event = parser.next()
            }
        }
    } catch (_: Exception) {
        truncated = true
    }
    val text = if (sb.length > budget) sb.substring(0, budget).trimEnd() else sb.toString().trimEnd()
    return SheetText(text, truncated || sb.length >= budget)
}

private fun xlsxColIndex(ref: String): Int {
    var col = 0
    var any = false
    for (ch in ref) {
        if (ch in 'A'..'Z' || ch in 'a'..'z') {
            col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
            any = true
        } else {
            break
        }
    }
    return if (any) col - 1 else -1
}

private fun resolveZipPath(baseDir: String, target: String): String {
    val t = target.trim().replace('\\', '/')
    val raw = when {
        t.startsWith("/") -> t.trimStart('/')
        t.startsWith("xl/") -> t
        else -> baseDir + t
    }
    val parts = ArrayList<String>()
    raw.split('/').forEach { part ->
        when (part) {
            "", "." -> {}
            ".." -> {
                if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            }
            else -> parts.add(part)
        }
    }
    return parts.joinToString("/")
}

private fun parseDocx(file: File, name: String, limit: Int): AiDocParseResult {
    val zip = try {
        ZipFile(file)
    } catch (_: Exception) {
        return AiDocParseResult(
            error = "无法解析 Word「$name」：文件可能已损坏或不是标准 .docx（旧版 .doc 请另存为 .docx 或 PDF）。",
        )
    }
    zip.use { z ->
        val entry = z.getEntry("word/document.xml")
            ?: return AiDocParseResult(
                error = "Word「$name」结构不完整（缺少正文），请确认是有效的 .docx 文件。",
            )
        val sb = StringBuilder()
        var truncated = false
        try {
            z.getInputStream(entry).use { input ->
                val parser = openXml(input)
                var event = parser.eventType
                var inT = false
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> when (parser.name) {
                            "t" -> inT = true
                            "tab" -> sb.append('\t')
                            "br", "cr" -> sb.append('\n')
                        }
                        XmlPullParser.TEXT -> if (inT) {
                            sb.append(parser.text ?: "")
                            if (sb.length >= limit) {
                                truncated = true
                                break
                            }
                        }
                        XmlPullParser.END_TAG -> when (parser.name) {
                            "t" -> inT = false
                            "p" -> if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                            "tc" -> if (!sb.endsWith("\t") && !sb.endsWith("\n")) sb.append('\t')
                            "tr" -> if (!sb.endsWith("\n")) sb.append('\n')
                        }
                    }
                    event = parser.next()
                }
            }
        } catch (_: Exception) {
            return AiDocParseResult(error = "解析 Word「$name」失败：正文 XML 无法读取。")
        }
        var content = sb.toString().trim()
        if (content.isBlank()) {
            return AiDocParseResult(error = "Word「$name」中没有可读文字（可能全是图片，请使用支持识图的模型或 PDF）。")
        }
        if (content.length > limit) {
            content = content.take(limit).trimEnd()
            truncated = true
        }
        val note = if (truncated) "内容较长，仅解析前 ${content.length} 个字符" else ""
        return AiDocParseResult(label = "Word 文档", content = content, note = note)
    }
}

private fun parsePptx(file: File, name: String, limit: Int): AiDocParseResult {
    val zip = try {
        ZipFile(file)
    } catch (_: Exception) {
        return AiDocParseResult(
            error = "无法解析 PPT「$name」：文件可能已损坏或不是标准 .pptx（旧版 .ppt 请另存为 .pptx 或 PDF）。",
        )
    }
    zip.use { z ->
        val slides = ArrayList<Pair<Int, String>>()
        val en = z.entries()
        while (en.hasMoreElements()) {
            val n = en.nextElement().name
            val m = Regex("""ppt/slides/slide(\d+)\.xml""").matchEntire(n)
            if (m != null) slides.add((m.groupValues[1].toIntOrNull() ?: 0) to n)
        }
        slides.sortBy { it.first }
        if (slides.isEmpty()) {
            return AiDocParseResult(error = "PPT「$name」里没有找到幻灯片内容。")
        }
        val sb = StringBuilder()
        var truncated = false
        for ((num, path) in slides) {
            if (sb.length >= limit) {
                truncated = true
                break
            }
            val entry = z.getEntry(path) ?: continue
            val slideText = StringBuilder()
            try {
                z.getInputStream(entry).use { input ->
                    val parser = openXml(input)
                    var event = parser.eventType
                    var inT = false
                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> if (parser.name == "t") inT = true
                            XmlPullParser.TEXT -> if (inT) slideText.append(parser.text ?: "")
                            XmlPullParser.END_TAG -> when (parser.name) {
                                "t" -> inT = false
                                "p" -> if (slideText.isNotEmpty() && !slideText.endsWith("\n")) slideText.append('\n')
                            }
                        }
                        event = parser.next()
                    }
                }
            } catch (_: Exception) {
                continue
            }
            val text = slideText.toString().trim()
            if (text.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append("—— 第 $num 页幻灯片 ——\n").append(text)
            }
        }
        var content = sb.toString().trim()
        if (content.isBlank()) {
            return AiDocParseResult(error = "PPT「$name」中没有可读文字（可能全是图片）。")
        }
        if (content.length > limit) {
            content = content.take(limit).trimEnd()
            truncated = true
        }
        val note = if (truncated) "内容较长，仅解析前 ${content.length} 个字符" else ""
        return AiDocParseResult(label = "PPT 演示文稿", content = content, note = note)
    }
}

private fun parseEpub(file: File, name: String, limit: Int): AiDocParseResult {
    val zip = try {
        ZipFile(file)
    } catch (_: Exception) {
        return AiDocParseResult(error = "无法解析 EPUB「$name」：文件可能已损坏或不是标准 .epub。")
    }
    zip.use { z ->
        val htmls = ArrayList<String>()
        val en = z.entries()
        while (en.hasMoreElements()) {
            val path = en.nextElement().name
            val low = path.lowercase(Locale.US)
            if (!(low.endsWith(".xhtml") || low.endsWith(".html") || low.endsWith(".htm"))) continue
            if (low.contains("nav.") || low.contains("toc.") || low.contains("cover.")) continue
            htmls.add(path)
        }
        htmls.sort()
        if (htmls.isEmpty()) {
            return AiDocParseResult(error = "EPUB「$name」里没有找到可读章节。")
        }
        val sb = StringBuilder()
        var truncated = false
        for (path in htmls.take(800)) {
            if (sb.length >= limit) {
                truncated = true
                break
            }
            val entry = z.getEntry(path) ?: continue
            val chapter = StringBuilder()
            try {
                z.getInputStream(entry).use { input ->
                    extractMarkupText(input, limit, chapter)
                }
            } catch (_: Exception) {
                continue
            }
            val text = chapter.toString().trim()
            if (text.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(text)
            }
        }
        var content = sb.toString().trim()
        if (content.isBlank()) {
            return AiDocParseResult(error = "EPUB「$name」中没有可读文字（可能全是图片）。")
        }
        if (content.length > limit) {
            content = content.take(limit).trimEnd()
            truncated = true
        }
        val note = if (truncated) "内容较长，仅解析前 ${content.length} 个字符" else ""
        return AiDocParseResult(label = "EPUB 电子书", content = content, note = note)
    }
}

private fun parseOdf(file: File, name: String, ext: String, limit: Int): AiDocParseResult {
    val zip = try {
        ZipFile(file)
    } catch (_: Exception) {
        return AiDocParseResult(error = "无法解析「$name」：文件可能已损坏或不是标准 .$ext。")
    }
    zip.use { z ->
        val entry = z.getEntry("content.xml")
            ?: return AiDocParseResult(error = "「$name」结构不完整（缺少 content.xml）。")
        val sb = StringBuilder()
        try {
            z.getInputStream(entry).use { input ->
                val parser = openXml(input)
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> Unit
                        XmlPullParser.TEXT -> {
                            val t = parser.text ?: ""
                            if (t.isNotBlank()) sb.append(t)
                        }
                        XmlPullParser.END_TAG -> when (parser.name.substringAfter(':').lowercase(Locale.US)) {
                            "p", "h", "line-break" -> if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                            "table-cell" -> if (sb.isNotEmpty() && !sb.endsWith("\n") && !sb.endsWith("\t")) sb.append('\t')
                            "table-row" -> if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                        }
                    }
                    if (sb.length >= limit) break
                    event = parser.next()
                }
            }
        } catch (_: Exception) {
            return AiDocParseResult(error = "解析「$name」失败：content.xml 无法读取。")
        }
        var content = sb.toString().replace(Regex("""[ \t]+\n"""), "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
        if (content.isBlank()) {
            return AiDocParseResult(error = "「$name」中没有可读文字（可能全是图片）。")
        }
        val truncated = content.length > limit
        if (truncated) content = content.take(limit).trimEnd()
        val label = when (ext) {
            "ods" -> "ODS 表格"
            "odp" -> "ODP 演示文稿"
            else -> "ODT 文档"
        }
        val note = if (truncated) "内容较长，仅解析前 ${content.length} 个字符" else ""
        return AiDocParseResult(label = label, content = content, note = note)
    }
}

private fun extractMarkupText(input: InputStream, limit: Int, out: StringBuilder) {
    val parser = openXml(input)
    var event = parser.eventType
    var skipDepth = 0
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> {
                val tag = parser.name.substringAfter(':').lowercase(Locale.US)
                if (tag == "script" || tag == "style" || tag == "head") {
                    skipDepth += 1
                } else if (skipDepth == 0) {
                    when (tag) {
                        "br" -> out.append('\n')
                        "p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        }
                    }
                }
            }
            XmlPullParser.END_TAG -> {
                val tag = parser.name.substringAfter(':').lowercase(Locale.US)
                if (tag == "script" || tag == "style" || tag == "head") {
                    if (skipDepth > 0) skipDepth -= 1
                } else if (skipDepth == 0) {
                    when (tag) {
                        "p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        }
                        "td", "th" -> out.append('\t')
                    }
                }
            }
            XmlPullParser.TEXT -> if (skipDepth == 0) {
                val t = parser.text ?: ""
                if (t.isNotBlank()) out.append(t)
            }
        }
        if (out.length >= limit) break
        event = parser.next()
    }
}

private fun openXml(input: InputStream): XmlPullParser =
    Xml.newPullParser().apply { setInput(input, "UTF-8") }

private fun copyUriToTemp(ctx: Context, uri: Uri, suffix: String): File? {
    val dir = File(ctx.cacheDir, "ai_docs").apply { runCatching { mkdirs() } }
    val out = File.createTempFile("doc_", ".$suffix", dir)
    return try {
        val input = ctx.contentResolver.openInputStream(uri) ?: run {
            runCatching { out.delete() }
            return null
        }
        input.use { ins ->
            out.outputStream().use { os ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > AI_DOC_MAX_BYTES) {
                        throw IllegalArgumentException("文件超过 25MB，请压缩或拆分后再上传")
                    }
                    os.write(buf, 0, n)
                }
            }
        }
        out
    } catch (e: Exception) {
        runCatching { out.delete() }
        throw e
    }
}

internal fun ocrAiImage(ctx: Context, uri: Uri, maxChars: Int = 20_000): String {
    val recognizer = runCatching {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }.getOrNull() ?: return ""
    return try {
        val image = InputImage.fromFilePath(ctx, uri)
        val result = Tasks.await(recognizer.process(image))
        val text = result.textBlocks.joinToString("\n") { block ->
            block.lines.joinToString("\n") { it.text }
        }.trim()
        if (text.length > maxChars) text.take(maxChars).trim() else text
    } catch (_: Exception) {
        ""
    } finally {
        runCatching { recognizer.close() }
    }
}

internal fun decodeAiTextBytes(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    decodeStrict(bytes, Charsets.UTF_8)?.let { return it }
    decodeStrict(bytes, Charset.forName("GB18030"))?.let { return it }
    return String(bytes, Charsets.UTF_8)
}

private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
    val decoder = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    decoder.decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: Exception) {
    null
}

private fun appendPdfPage(sb: StringBuilder, pageNo: Int, pageText: String) {
    if (sb.isNotEmpty()) sb.append("\n\n")
    sb.append("—— 第 ").append(pageNo).append(" 页 ——\n").append(pageText)
}
