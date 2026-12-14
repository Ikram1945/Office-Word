package com.ikram.office

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Satu potongan teks dengan formatnya, sama seperti w:r di docx. */
data class Run(
    var text: String,
    var bold: Boolean = false,
    var italic: Boolean = false,
    var underline: Boolean = false,
    var sizePt: Float = 12f,
    var font: String? = null
)

/** Isi dokumen: paragraf teks atau gambar ilustrasi. */
sealed class Block {
    data class Paragraph(
        var style: String? = null,
        var align: String? = null, // left, center, right, both
        val runs: MutableList<Run> = mutableListOf()
    ) : Block()

    data class Image(
        val relId: String,
        val bytes: ByteArray,
        var widthPt: Float = 400f,
        var heightPt: Float = 300f
    ) : Block()

    object PageBreak : Block()
}

/**
 * Mesin docx ringan: docx adalah ZIP berisi XML (OOXML).
 * Dibaca langsung tanpa library besar, dan disimpan dengan mengganti
 * word/document.xml saja, jadi gambar, style, header/footer, dan margin
 * dari file asli tetap utuh.
 */
class Docx private constructor(
    private val entries: LinkedHashMap<String, ByteArray>,
    val blocks: MutableList<Block>,
    private var pageWidthTwips: Int,
    private var pageHeightTwips: Int,
    private var marginTwips: IntArray // top, right, bottom, left, header, footer
) {
    val pageWidthPt: Float get() = pageWidthTwips / 20f
    val pageHeightPt: Float get() = pageHeightTwips / 20f
    /** Margin dalam pt: top, right, bottom, left. */
    val marginsPt: FloatArray get() = floatArrayOf(
        marginTwips[0] / 20f, marginTwips[1] / 20f,
        marginTwips[2] / 20f, marginTwips[3] / 20f
    )

    var headerText: String = ""
        private set
    var footerText: String = ""
        private set

    /** Tambah gambar baru ke paket docx, kembalikan bloknya untuk ditampilkan. */
    fun addImage(bytes: ByteArray, extension: String): Block.Image {
        val ext = extension.lowercase().ifBlank { "png" }
        var n = 1
        while (entries.containsKey("word/media/image$n.$ext")) n++
        val mediaName = "word/media/image$n.$ext"
        entries[mediaName] = bytes

        var r = 100
        val relsName = "word/_rels/document.xml.rels"
        var relsXml = entries[relsName]?.toString(Charsets.UTF_8)
            ?: ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"></Relationships>")
        while (relsXml.contains("Id=\"rId$r\"")) r++
        val relId = "rId$r"
        val rel = "<Relationship Id=\"$relId\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" " +
            "Target=\"media/image$n.$ext\"/>"
        relsXml = relsXml.replace("</Relationships>", rel + "</Relationships>")
        entries[relsName] = relsXml.toByteArray(Charsets.UTF_8)

        val typesName = "[Content_Types].xml"
        var typesXml = entries[typesName]?.toString(Charsets.UTF_8) ?: ""
        if (!typesXml.contains("Extension=\"$ext\"")) {
            val mime = if (ext == "jpg" || ext == "jpeg") "image/jpeg" else "image/$ext"
            typesXml = typesXml.replace(
                "</Types>",
                "<Default Extension=\"$ext\" ContentType=\"$mime\"/></Types>"
            )
            entries[typesName] = typesXml.toByteArray(Charsets.UTF_8)
        }
        return Block.Image(relId, bytes, 400f, 300f)
    }

    fun save(out: OutputStream) {
        val documentXml = buildDocumentXml().toByteArray(Charsets.UTF_8)
        ZipOutputStream(out).use { zip ->
            var wroteDocument = false
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (name == "word/document.xml") {
                    zip.write(documentXml)
                    wroteDocument = true
                } else {
                    zip.write(bytes)
                }
                zip.closeEntry()
            }
            if (!wroteDocument) {
                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(documentXml)
                zip.closeEntry()
            }
        }
    }

    private fun buildDocumentXml(): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append(
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"" +
                " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"" +
                " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"" +
                " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"" +
                " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
                "<w:body>"
        )
        for (block in blocks) {
            when (block) {
                is Block.Paragraph -> appendParagraph(sb, block)
                is Block.Image -> appendImage(sb, block)
                is Block.PageBreak -> sb.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            }
        }
        val m = marginTwips
        sb.append("<w:sectPr><w:pgSz w:w=\"$pageWidthTwips\" w:h=\"$pageHeightTwips\"/>")
        sb.append(
            "<w:pgMar w:top=\"${m[0]}\" w:right=\"${m[1]}\" w:bottom=\"${m[2]}\"" +
                " w:left=\"${m[3]}\" w:header=\"${m[4]}\" w:footer=\"${m[5]}\" w:gutter=\"0\"/>"
        )
        sb.append("</w:sectPr></w:body></w:document>")
        return sb.toString()
    }

    private fun appendParagraph(sb: StringBuilder, p: Block.Paragraph) {
        sb.append("<w:p>")
        if (p.style != null || p.align != null) {
            sb.append("<w:pPr>")
            if (p.style != null) sb.append("<w:pStyle w:val=\"${esc(p.style!!)}\"/>")
            if (p.align != null) sb.append("<w:jc w:val=\"${esc(p.align!!)}\"/>")
            sb.append("</w:pPr>")
        }
        for (run in p.runs) {
            if (run.text.isEmpty()) continue
            sb.append("<w:r><w:rPr>")
            if (run.font != null) {
                sb.append("<w:rFonts w:ascii=\"${esc(run.font!!)}\" w:hAnsi=\"${esc(run.font!!)}\"/>")
            }
            if (run.bold) sb.append("<w:b/>")
            if (run.italic) sb.append("<w:i/>")
            if (run.underline) sb.append("<w:u w:val=\"single\"/>")
            val halfPoints = (run.sizePt * 2).toInt().coerceAtLeast(2)
            sb.append("<w:sz w:val=\"$halfPoints\"/><w:szCs w:val=\"$halfPoints\"/>")
            sb.append("</w:rPr>")
            val parts = run.text.split("\n")
            parts.forEachIndexed { i, part ->
                if (i > 0) sb.append("<w:br/>")
                if (part.isNotEmpty()) {
                    sb.append("<w:t xml:space=\"preserve\">").append(esc(part)).append("</w:t>")
                }
            }
            sb.append("</w:r>")
        }
        sb.append("</w:p>")
    }

    private fun appendImage(sb: StringBuilder, img: Block.Image) {
        val cx = (img.widthPt * 12700).toLong().coerceAtLeast(12700)
        val cy = (img.heightPt * 12700).toLong().coerceAtLeast(12700)
        sb.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing>")
        sb.append("<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
        sb.append("<wp:extent cx=\"$cx\" cy=\"$cy\"/>")
        sb.append("<wp:docPr id=\"1\" name=\"Picture\"/>")
        sb.append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
        sb.append("<pic:pic><pic:nvPicPr><pic:cNvPr id=\"0\" name=\"image\"/><pic:cNvPicPr/></pic:nvPicPr>")
        sb.append("<pic:blipFill><a:blip r:embed=\"${esc(img.relId)}\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
        sb.append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>")
        sb.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
        sb.append("</pic:pic></a:graphicData></a:graphic>")
        sb.append("</wp:inline></w:drawing></w:r></w:p>")
    }

    companion object {
        private fun esc(s: String): String = s
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;")

        fun open(input: InputStream): Docx {
            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) entries[entry.name] = zip.readBytes()
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            val rels = parseRels(entries["word/_rels/document.xml.rels"])
            val doc = Docx(
                entries, mutableListOf(), 11906, 16838,
                intArrayOf(1440, 720, 1440, 720, 720, 720)
            )
            val xml = entries["word/document.xml"]
                ?: throw IllegalArgumentException("Bukan file docx: word/document.xml tidak ada")
            doc.parseDocument(xml, rels)
            doc.resolveStyles(entries["word/styles.xml"])
            doc.headerText = extractPartText(entries, "word/header")
            doc.footerText = extractPartText(entries, "word/footer")
            return doc
        }

        /** Dokumen kosong baru dengan paket docx minimal. */
        fun createBlank(): Docx {
            val entries = LinkedHashMap<String, ByteArray>()
            entries["[Content_Types].xml"] = (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                    "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                    "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                    "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
                    "</Types>"
                ).toByteArray(Charsets.UTF_8)
            entries["_rels/.rels"] = (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
                    "</Relationships>"
                ).toByteArray(Charsets.UTF_8)
            entries["word/_rels/document.xml.rels"] = (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
                    "</Relationships>"
                ).toByteArray(Charsets.UTF_8)
            entries["word/styles.xml"] = (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                    "<w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val=\"24\"/></w:rPr></w:rPrDefault></w:docDefaults>" +
                    "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
                    "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/>" +
                    "<w:pPr><w:jc w:val=\"center\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"50\"/></w:rPr></w:style>" +
                    "</w:styles>"
                ).toByteArray(Charsets.UTF_8)
            entries["word/document.xml"] = ByteArray(0)
            val doc = Docx(
                entries, mutableListOf(), 11906, 16838,
                intArrayOf(1440, 720, 1440, 720, 720, 720)
            )
            doc.blocks.add(Block.Paragraph(runs = mutableListOf(Run(""))))
            return doc
        }

        private fun extractPartText(entries: Map<String, ByteArray>, prefix: String): String {
            val texts = mutableListOf<String>()
            for ((name, bytes) in entries) {
                if (!name.startsWith(prefix) || !name.endsWith(".xml")) continue
                val parser = newParser(bytes)
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "t") {
                        texts.add(parser.nextText())
                        event = parser.eventType
                        continue
                    }
                    event = parser.next()
                }
            }
            return texts.joinToString(" ").trim()
        }

        private fun parseRels(xml: ByteArray?): Map<String, String> {
            if (xml == null) return emptyMap()
            val map = HashMap<String, String>()
            val parser = newParser(xml)
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id")
                    val target = parser.getAttributeValue(null, "Target")
                    if (id != null && target != null) {
                        map[id] = if (target.startsWith("/")) target.drop(1) else "word/$target"
                    }
                }
                event = parser.next()
            }
            return map
        }

        private fun newParser(xml: ByteArray): XmlPullParser {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = true
            val parser = factory.newPullParser()
            parser.setInput(ByteArrayInputStream(xml), "UTF-8")
            return parser
        }
    }


    private data class StyleInfo(
        var sizePt: Float? = null,
        var bold: Boolean = false,
        var italic: Boolean = false,
        var font: String? = null,
        var align: String? = null,
        var basedOn: String? = null
    )

    /** Hitung format akhir dari styles.xml: docDefaults, style paragraf, warisan basedOn. */
    private fun resolveStyles(xml: ByteArray?) {
        if (xml == null) return
        val styles = HashMap<String, StyleInfo>()
        val defaults = StyleInfo()
        val parser = newParser(xml)
        var current: StyleInfo? = null
        var currentId: String? = null
        var inDocDefaults = false
        var inRunProps = false
        var inParagraphProps = false

        fun attr(name: String): String? =
            parser.getAttributeValue("http://schemas.openxmlformats.org/wordprocessingml/2006/main", name)
                ?: parser.getAttributeValue(null, name)

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "docDefaults" -> inDocDefaults = true
                    "style" -> {
                        current = StyleInfo()
                        currentId = attr("styleId")
                    }
                    "basedOn" -> current?.basedOn = attr("val")
                    "rPr" -> inRunProps = true
                    "pPr" -> inParagraphProps = true
                    "jc" -> if (inParagraphProps) current?.align = attr("val")
                    "b" -> if (inRunProps && attr("val") != "false" && attr("val") != "0") {
                        (if (inDocDefaults) defaults else current)?.bold = true
                    }
                    "i" -> if (inRunProps && attr("val") != "false" && attr("val") != "0") {
                        (if (inDocDefaults) defaults else current)?.italic = true
                    }
                    "sz" -> if (inRunProps) {
                        val size = attr("val")?.toFloatOrNull()?.div(2f)
                        (if (inDocDefaults) defaults else current)?.sizePt = size
                    }
                    "rFonts" -> if (inRunProps) {
                        (if (inDocDefaults) defaults else current)?.font =
                            attr("ascii") ?: attr("hAnsi")
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "docDefaults" -> inDocDefaults = false
                    "rPr" -> inRunProps = false
                    "pPr" -> inParagraphProps = false
                    "style" -> {
                        if (current != null && currentId != null) styles[currentId!!] = current!!
                        current = null
                        currentId = null
                    }
                }
            }
            event = parser.next()
        }

        fun chain(styleId: String?): List<StyleInfo> {
            val result = mutableListOf<StyleInfo>()
            var id = styleId
            var guard = 0
            while (id != null && guard < 10) {
                val info = styles[id] ?: break
                result.add(0, info)
                id = info.basedOn
                guard++
            }
            return result
        }

        for (block in blocks) {
            if (block !is Block.Paragraph) continue
            val infos = chain(block.style)
            if (block.align == null) {
                block.align = infos.lastOrNull { it.align != null }?.align
            }
            for (run in block.runs) {
                if (run.sizePt == 12f) {
                    run.sizePt = infos.lastOrNull { it.sizePt != null }?.sizePt
                        ?: defaults.sizePt ?: run.sizePt
                }
                if (!run.bold) run.bold = infos.any { it.bold } || defaults.bold
                if (!run.italic) run.italic = infos.any { it.italic } || defaults.italic
                if (run.font == null) {
                    run.font = infos.lastOrNull { it.font != null }?.font ?: defaults.font
                }
            }
        }
    }

    private fun parseDocument(xml: ByteArray, rels: Map<String, String>) {
        val parser = newParser(xml)
        var paragraph: Block.Paragraph? = null
        var run: Run? = null
        var inParagraphProps = false
        var inRunProps = false
        var inSectPr = false
        var pendingImage: Block.Image? = null
        var pendingPageBreak = false
        var extentCx = 0L
        var extentCy = 0L

        fun attr(name: String): String? =
            parser.getAttributeValue("http://schemas.openxmlformats.org/wordprocessingml/2006/main", name)
                ?: parser.getAttributeValue(null, name)

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "p" -> paragraph = Block.Paragraph()
                    "pPr" -> inParagraphProps = true
                    "rPr" -> inRunProps = true
                    "sectPr" -> inSectPr = true
                    "pStyle" -> if (inParagraphProps) paragraph?.style = attr("val")
                    "jc" -> if (inParagraphProps) paragraph?.align = attr("val")
                    "r" -> run = Run("")
                    "b" -> if (inRunProps && attr("val") != "false" && attr("val") != "0") run?.bold = true
                    "i" -> if (inRunProps && attr("val") != "false" && attr("val") != "0") run?.italic = true
                    "u" -> if (inRunProps && attr("val") != "none") run?.underline = true
                    "rFonts" -> if (inRunProps) {
                        run?.font = attr("ascii") ?: attr("hAnsi") ?: run?.font
                    }
                    "sz" -> if (inRunProps) {
                        attr("val")?.toFloatOrNull()?.let { run?.sizePt = it / 2f }
                    }
                    "t" -> {
                        val text = parser.nextText()
                        if (run != null) run!!.text += text
                        event = parser.eventType
                        continue
                    }
                    "tab" -> run?.text += "\t"
                    "br" -> if (attr("type") == "page") pendingPageBreak = true else run?.text += "\n"
                    "extent" -> {
                        extentCx = parser.getAttributeValue(null, "cx")?.toLongOrNull() ?: 0L
                        extentCy = parser.getAttributeValue(null, "cy")?.toLongOrNull() ?: 0L
                    }
                    "blip" -> {
                        val relId = parser.getAttributeValue(
                            "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "embed"
                        ) ?: parser.getAttributeValue(null, "embed")
                        val path = relId?.let { rels[it] }
                        val bytes = path?.let { entries[it] }
                        if (relId != null && bytes != null) {
                            pendingImage = Block.Image(
                                relId, bytes,
                                if (extentCx > 0) extentCx / 12700f else 400f,
                                if (extentCy > 0) extentCy / 12700f else 300f
                            )
                        }
                    }
                    "pgSz" -> if (inSectPr) {
                        attr("w")?.toIntOrNull()?.let { pageWidthTwips = it }
                        attr("h")?.toIntOrNull()?.let { pageHeightTwips = it }
                    }
                    "pgMar" -> if (inSectPr) {
                        marginTwips = intArrayOf(
                            attr("top")?.toIntOrNull() ?: 1440,
                            attr("right")?.toIntOrNull() ?: 720,
                            attr("bottom")?.toIntOrNull() ?: 1440,
                            attr("left")?.toIntOrNull() ?: 720,
                            attr("header")?.toIntOrNull() ?: 720,
                            attr("footer")?.toIntOrNull() ?: 720
                        )
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "pPr" -> inParagraphProps = false
                    "rPr" -> inRunProps = false
                    "sectPr" -> inSectPr = false
                    "r" -> {
                        val r = run
                        if (r != null && r.text.isNotEmpty()) paragraph?.runs?.add(r)
                        run = null
                    }
                    "p" -> {
                        val img = pendingImage
                        val p = paragraph
                        if (img != null && (p == null || p.runs.all { it.text.isBlank() })) {
                            blocks.add(img)
                        } else {
                            if (p != null) blocks.add(p)
                            if (img != null) blocks.add(img)
                        }
                        if (pendingPageBreak) blocks.add(Block.PageBreak)
                        pendingPageBreak = false
                        paragraph = null
                        pendingImage = null
                        extentCx = 0L
                        extentCy = 0L
                    }
                }
            }
            event = parser.next()
        }
        if (blocks.isEmpty()) blocks.add(Block.Paragraph(runs = mutableListOf(Run(""))))
    }
}
