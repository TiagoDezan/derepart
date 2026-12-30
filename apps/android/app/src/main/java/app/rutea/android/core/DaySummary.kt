package app.rutea.android.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A day's work, to show and to hand over as PDF or spreadsheet (same as iOS DaySummary). */
class DaySummary(val day: LocalDate, routes: List<RouteDto>, proofs: Map<String, DeliveryProof>) {
    class Row(val delivery: DeliveryDto, val proof: DeliveryProof?) {
        val time: String get() = delivery.deliveredAt?.let { Fmt.time(it) } ?: "—"
        val reason: String? get() = delivery.failureReason?.label?.takeIf { delivery.status == DeliveryStatus.FAILED }
        val address: String get() = listOf(delivery.line1, delivery.line2).filter { it.isNotEmpty() }.joinToString(", ")
    }

    val rows = routes.flatMap { r -> r.ordered.map { Row(it, proofs[it.id] ?: it.sharedProof) } }
    val distanceM = routes.sumOf { it.actualDistanceM ?: it.plannedDistanceM ?: 0.0 }
    val durationS: Double? = routes.mapNotNull { r ->
        val done = r.deliveries.mapNotNull { Fmt.parse(it.deliveredAt) }
        val from: Instant? = Fmt.parse(r.startedAt) ?: done.minOrNull()
        val to: Instant? = Fmt.parse(r.completedAt) ?: done.maxOrNull()
        if (from != null && to != null && to > from) Duration.between(from, to).seconds.toDouble() else null
    }.takeIf { it.isNotEmpty() }?.sum()

    val title: String = day.format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy", Fmt.es)).replaceFirstChar { it.uppercase(Fmt.es) }
    fun count(s: DeliveryStatus) = rows.count { it.delivery.status == s }

    val totals: List<Pair<String, String>> = listOf(
        "Entregadas" to "${count(DeliveryStatus.DELIVERED)}", "No entregadas" to "${count(DeliveryStatus.FAILED)}", "Saltadas" to "${count(DeliveryStatus.SKIPPED)}",
        "Distancia" to Fmt.distance(distanceM), "Tiempo" to Fmt.duration(durationS),
    )

    /** Semicolons and a byte order mark: that is how Excel opens it right in Europe. */
    fun csvText(): String {
        val head = listOf("Hora", "Estado", "Destinatario", "Dirección", "Motivo", "Recibido por", "Comprobante")
        val lines = rows.map { r ->
            listOf(r.time.takeIf { it != "—" }.orEmpty(), r.delivery.status.label, r.delivery.recipientName.orEmpty(), r.address, r.reason.orEmpty(), r.proof?.receivedBy.orEmpty(), if (r.proof == null) "" else "Sí")
        }
        return "﻿" + (listOf(head) + lines).joinToString("") { l -> l.joinToString(";", transform = ::cell) + "\r\n" }
    }

    fun csv(folder: File): File = file(folder, "csv").apply { writeText(csvText()) }

    private fun file(folder: File, ext: String) = File(folder.apply { mkdirs() }, "Rutea $day.$ext")

    fun pdf(folder: File): File {
        val w = 595; val h = 842; val margin = 40f  // A4
        val width = w - margin * 2
        val ink = Color.rgb(26, 26, 26); val gray = Color.rgb(107, 107, 107)
        val doc = PdfDocument()
        var number = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, number).create())
        var canvas: Canvas = page.canvas
        fun layout(s: String, width: Float, size: Float, bold: Boolean, color: Int): StaticLayout {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
            return StaticLayout.Builder.obtain(s, 0, s.length, paint, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        }
        fun draw(l: StaticLayout, x: Float, y: Float): Float { canvas.save(); canvas.translate(x, y); l.draw(canvas); canvas.restore(); return l.height.toFloat() }

        var y = margin
        y += draw(layout("Resumen del día", width, 22f, true, ink), margin, y) + 2
        y += draw(layout(title, width, 12f, false, gray), margin, y) + 18
        val column = width / totals.size
        totals.forEachIndexed { i, (label, value) ->
            draw(layout(value, column - 6, 17f, true, ink), margin + i * column, y)
            draw(layout(label, column - 6, 9f, false, gray), margin + i * column, y + 22)
        }
        y += 54
        val statusW = 130f; val timeW = 50f; val textW = width - statusW - timeW - 10
        val rule = Paint().apply { color = Color.rgb(224, 224, 224); strokeWidth = 0.5f }
        for (r in rows) {
            val d = r.delivery
            val first = layout(d.recipientName ?: r.address, textW, 11f, true, ink)
            val second = listOfNotNull(r.address.takeIf { d.recipientName != null }, r.proof?.receivedBy?.let { "Recibido por $it" }).joinToString(" · ")
                .takeIf { it.isNotEmpty() }?.let { layout(it, textW, 9.5f, false, gray) }
            val side = layout(listOfNotNull(d.status.label, r.reason, if (r.proof == null) null else "Con comprobante").joinToString("\n"), statusW, 9.5f, false,
                if (d.status == DeliveryStatus.FAILED) Color.rgb(179, 38, 26) else ink)
            val rowH = maxOf(first.height + (second?.let { it.height + 2 } ?: 0), side.height) + 14f
            if (y + rowH > h - margin) {
                doc.finishPage(page)
                page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++number).create())
                canvas = page.canvas
                y = margin
            }
            canvas.drawLine(margin, y, margin + width, y, rule)
            draw(layout(r.time, timeW, 11f, false, gray), margin, y + 7)
            draw(first, margin + timeW, y + 7)
            second?.let { draw(it, margin + timeW, y + 9 + first.height) }
            draw(side, w - margin - statusW, y + 7)
            y += rowH
        }
        doc.finishPage(page)
        return file(folder, "pdf").apply { outputStream().use(doc::writeTo); doc.close() }
    }

    companion object {
        /** Quoted, and never read as a formula: names and notes come from labels. */
        fun cell(s: String): String {
            val safe = if (s.firstOrNull()?.let { it in "=+-@\t" } == true) "'$s" else s
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }

        fun dayOf(iso: String?): LocalDate? = Fmt.parse(iso)?.atZone(ZoneId.systemDefault())?.toLocalDate()
    }
}

/** The proof as an image, to look at and to send. */
object ProofSheet {
    fun render(p: DeliveryProof, photo: Bitmap?, signature: Bitmap?): Bitmap {
        val w = 1080; val margin = 54f; val width = w - margin * 2
        fun text(s: String, size: Float, bold: Boolean = false) = StaticLayout.Builder.obtain(
            s, 0, s.length, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.BLACK; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }, width.toInt(),
        ).build()
        val texts = listOfNotNull(
            text("Entrega realizada", 58f, true), text("${Fmt.day(p.at)}, ${Fmt.time(p.at)}", 42f, true),
            p.addedAt?.let { text("Comprobante añadido: ${Fmt.day(it)}, ${Fmt.time(it)}", 36f) }, p.recipient?.let { text(it, 42f) }, text(p.address, 42f),
            p.receivedBy?.let { text("Recibido por $it", 42f, true) },
        )
        val photoH = photo?.let { width * it.height / it.width } ?: 0f
        val signH = if (signature == null) 0f else 340f
        val h = margin * 2 + texts.sumOf { it.height + 14 } + (if (photo == null) 0f else photoH + 30) + (if (signature == null) 0f else signH + 30)
        val out = Bitmap.createBitmap(w, h.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        var y = margin
        for (t in texts) { c.save(); c.translate(margin, y); t.draw(c); c.restore(); y += t.height + 14 }
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (photo != null) { y += 15; c.drawBitmap(photo, null, RectF(margin, y, margin + width, y + photoH), smooth); y += photoH + 15 }
        if (signature != null) {
            y += 15
            c.drawRoundRect(RectF(margin, y, margin + width, y + signH), 30f, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.LTGRAY })
            val k = minOf((width - 60) / signature.width, (signH - 60) / signature.height)
            val sw = signature.width * k; val sh = signature.height * k
            val x = margin + (width - sw) / 2; val sy = y + (signH - sh) / 2
            c.drawBitmap(signature, null, RectF(x, sy, x + sw, sy + sh), smooth)
        }
        return out
    }

    fun file(folder: File, p: DeliveryProof, sheet: Bitmap): File =
        File(folder.apply { mkdirs() }, "Rutea ${DaySummary.dayOf(p.at)}.jpg").apply { outputStream().use { sheet.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
}
