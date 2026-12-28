package xyz.mulegraph.shield.export

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.PersistableBundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mulegraph.shield.core.CaseFile
import xyz.mulegraph.shield.data.Repo
import xyz.mulegraph.shield.ui.caseInput
import java.io.File

/** Renders the case file as an A4 PDF (no library: android.graphics.pdf) and hands it to the share sheet. */
object CasePdf {
    private const val W = 595
    private const val H = 842
    private const val M = 44f

    fun write(ctx: Context, c: CaseFile.Case): File {
        val dir = File(ctx.cacheDir, "cases").apply { mkdirs(); listFiles()?.forEach { it.delete() } }   // keep only the latest export
        val file = File(dir, "${c.ref}.pdf")
        val doc = PdfDocument()
        fun paint(size: Float, bold: Boolean = false, color: Int = 0xFF0F172A.toInt(), mono: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color
            typeface = Typeface.create(if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val title = paint(17f, true)
        val h2 = paint(11.5f, true, 0xFF0E7490.toInt())
        val body = paint(9.5f)
        val muted = paint(8.5f, color = 0xFF475569.toInt())
        val quote = paint(8.5f, color = 0xFF334155.toInt(), mono = true)
        val banner = paint(9.5f, true, Color.WHITE)
        var n = 0
        lateinit var page: PdfDocument.Page
        lateinit var cv: Canvas
        var y = 0f
        fun footer() {
            cv.drawText("${c.ref} · page $n · prepared by the account holder with MuleHunter Shield; not an official finding", M, H - 24f, muted)
        }
        fun newPage() {
            if (n > 0) { footer(); doc.finishPage(page) }
            n++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create())
            cv = page.canvas
            y = M
        }
        fun text(s: String, p: TextPaint, indent: Float = 0f, after: Float = 3f) {
            val width = (W - 2 * M - indent).toInt()
            val l = StaticLayout.Builder.obtain(s, 0, s.length, p, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(1.5f, 1f).build()
            if (y + l.height > H - M - 20f) newPage()
            cv.save(); cv.translate(M + indent, y); l.draw(cv); cv.restore()
            y += l.height + after
        }
        newPage()
        text("MuleHunter Shield · Case file", title, after = 2f)
        text(c.ref, h2, after = 8f)
        if (c.demo) {
            val r = RectF(M, y, W - M, y + 22f)
            cv.drawRoundRect(r, 4f, 4f, Paint().apply { color = 0xFFDC2626.toInt() })
            cv.drawText("DEMO DATA: invented for a demonstration, not about a real account", M + 8f, y + 15f, banner)
            y += 30f
        }
        for (s in c.sections) {
            y += 6f
            text(s.title, h2, after = 2f)
            s.note?.let { text(it, muted, after = 4f) }
            for (l in s.lines) {
                text("• " + l.text, body, after = 2f)
                l.detail.forEach { d -> text(if (l.quote) "“$d”" else d, if (l.quote) quote else muted, indent = 12f, after = 2f) }
                y += 2f
            }
        }
        footer()
        doc.finishPage(page)
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }
}

/** The case file actions behind the checklist and review buttons: a reference is created on first use. */
object CaseExport {
    private suspend fun build(repo: Repo): CaseFile.Case = withContext(Dispatchers.IO) {
        repo.openCase()
        CaseFile.build(repo.state.value.caseInput())
    }

    suspend fun sharePdf(ctx: Context, repo: Repo) {
        val c = build(repo)
        val f = withContext(Dispatchers.IO) { CasePdf.write(ctx, c) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Request for review: case ${c.ref}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { ctx.startActivity(Intent.createChooser(send, "Share case file ${c.ref}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    suspend fun copyText(ctx: Context, repo: Repo) {
        val c = build(repo)
        val clip = ClipData.newPlainText("Case file ${c.ref}", CaseFile.text(c))
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Case file copied", Toast.LENGTH_SHORT).show()
    }
}
